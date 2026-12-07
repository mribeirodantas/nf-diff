/*
 * Copyright 2026, Seqera Labs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.seqera.nf.diff

import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Function

import java.util.function.Predicate

import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j
import io.seqera.nf.diff.DiffResult.FieldDiff
import io.seqera.nf.diff.DiffResult.Kind
import io.seqera.nf.diff.DiffResult.ProcessDiff
import io.seqera.nf.diff.DiffResult.TaskDiff

/**
 * Computes a {@link DiffResult} between two {@link RunSnapshot} instances across
 * these layers: run metadata, parameters, resolved configuration, process
 * topology, and per-task detail.
 */
@Slf4j
@CompileStatic
class RunComparator {

    /**
     * Per-task trace fields compared for the "tiniest details" view, in the
     * order they should appear in the report. All are pulled from the task's
     * formatted display map.
     */
    static final List<String> TASK_FIELDS = [
            'hash', 'status', 'exit', 'container', 'script',
            'cpus', 'memory', 'time', 'disk',
            'realtime', '%cpu', 'peak_rss', 'peak_vmem',
            'rchar', 'wchar', 'read_bytes', 'write_bytes',
            'syscr', 'syscw', 'vol_ctxt', 'inv_ctxt',
            'attempt', 'queue', 'workdir', 'tag',
            'cpu_model', 'hostname', 'native_id'
    ]

    /**
     * Numeric task metrics compared for performance regressions, as
     * {@code [rawField, label]}. All are "larger is worse" (longer runtime,
     * more memory), so a positive delta from A to B is a regression.
     */
    static final List<List<String>> PERF_METRICS = [
            ['realtime',  'Realtime'],
            ['peak_rss',  'Peak RSS'],
            ['peak_vmem', 'Peak VMEM'],
    ]

    /** Default percentage change beyond which a metric is flagged as a regression. */
    static final double DEFAULT_PERF_THRESHOLD = 25.0d

    /**
     * Smallest absolute {@code realtime} change, in milliseconds, that can be
     * flagged as a regression. Nextflow times tasks with {@code date} inside the
     * task container; when that {@code date} cannot print sub-second digits
     * (e.g. BusyBox in many biocontainers) it falls back to whole seconds, so a
     * sub-second task records {@code 0} or {@code 1000}. A smaller delta is
     * below the timing resolution and would otherwise show up as a huge
     * (or {@code +∞%}) change against a {@code 0 ms} baseline.
     */
    static final long MIN_REALTIME_DELTA_MILLIS = 1_000L

    /**
     * Task fields that vary between essentially any two runs even when the work
     * is identical: the unique work dir, timing, measured resource usage, the
     * measured I/O counters, and the execution environment (which host/CPU a
     * task landed on, its OS process id). These are shown for context —
     * crucially, the hardware fields explain a performance regression the perf
     * layer flags (e.g. run B's task ran on a slower {@code cpu_model}) — but
     * they are {@code obvious}, so they never flip the "identical" verdict or
     * count for {@code --fail-on-change} unless the verbose view is enabled.
     *
     * <p>The task cache {@code hash} is obvious for the same reason: Nextflow
     * folds the per-run session UUID into every task's hash (it is the first
     * hash component, which is why {@code -resume} reuses the prior session id
     * to match), so two <em>independent</em> runs always compute a different
     * hash for every task even when the script, inputs and container are
     * byte-identical. A bare hash change is therefore the "these tasks were
     * recomputed rather than resumed" signal — already surfaced separately via
     * {@link DiffResult#tasksRecomputed} — and must not by itself flip the
     * "identical" verdict. Under {@code --verbose} it is flagged like any other
     * obvious field.
     */
    static final Set<String> OBVIOUS_TASK_FIELDS = [
            'hash',
            'realtime', '%cpu', 'peak_rss', 'peak_vmem', 'rchar', 'wchar', 'workdir',
            'read_bytes', 'write_bytes', 'syscr', 'syscw', 'vol_ctxt', 'inv_ctxt',
            'cpu_model', 'hostname', 'native_id'
    ] as Set

    /**
     * Run-metadata labels shown for context rather than treated as meaningful
     * changes. Besides the fields that always differ between two distinct runs
     * (run name, session id, timing), this includes the raw {@code Command}
     * string: the structured Parameters layer is now the authoritative view of
     * what changed on the command line, so the opaque command string is context.
     */
    static final Set<String> OBVIOUS_METADATA = [
            'Run name', 'Session ID', 'Launched', 'Wall duration', 'Total task realtime', 'Command',
            'Nextflow build',
            // How many tasks were served from cache is an execution detail of
            // -resume (itself an obvious option), not a change in what ran or
            // produced, so a run compared with its own resume stays identical (#20).
            'Cached tasks'
    ] as Set

    /**
     * Nextflow options that commonly differ between two runs without reflecting
     * a meaningful change in what was executed (run naming, resume, monitoring).
     * Flagged {@code obvious} so they are context rather than changes unless the
     * verbose view is enabled.
     */
    static final Set<String> OBVIOUS_PARAM_KEYS = [
            '-name', '-resume', '-ansi-log', '-with-tower', '-with-weblog', '-bg'
    ] as Set

    /** When true, always-changing fields are treated as meaningful changes. */
    private final boolean showObvious

    /** Restricts which processes/tasks are compared (defaults to all). */
    private final ProcessFilter filter

    /**
     * Project directory used to resolve each run's {@code -params-file} and
     * {@code nextflow.config}. When null, the parameters layer sees only literal
     * command-line flags and the configuration layer is skipped.
     *
     * <p>{@link #baseDirA} / {@link #baseDirB} are the effective per-run
     * directories: they default to this shared {@code baseDir}, but may point at
     * two different checkouts when comparing runs across projects
     * ({@code --dir-a} / {@code --dir-b}).
     */
    private final Path baseDir

    /** Effective project directory for run A (falls back to {@link #baseDir}). */
    private final Path baseDirA

    /** Effective project directory for run B (falls back to {@link #baseDir}). */
    private final Path baseDirB

    /** Per-run replacement for {@code nextflow.config}, or null. */
    private final Path configFileA
    private final Path configFileB

    /** True when run A and run B resolve config/params from different directories. */
    private final boolean crossProject

    /** Percentage change beyond which a task metric is flagged as a regression. */
    private final double perfThreshold

    /** When true, compare the output files each matched task wrote to its work dir. */
    private final boolean diffOutputs

    /** When true, compare the input files staged into each matched task's work dir. */
    private final boolean diffInputs

    /**
     * Maximum file size (bytes) to hash when comparing same-size outputs; 0
     * means no limit. Only meaningful when {@link #diffOutputs} is set.
     */
    private final long outputsMaxBytes

    /**
     * Maximum leading lines kept per side when line-diffing a changed text
     * output file. Only meaningful when {@link #diffOutputs} is set.
     */
    private final int outputsMaxLines

    /** Output/published paths left out of the comparison ({@code --outputs-ignore}). */
    private final OutputIgnore outputsIgnore

    /** Tolerance for numbers in text files ({@code --numeric-tolerance}); 0 = exact. */
    private final double numericTolerance

    /** When true, compare the standard log files each matched task wrote. */
    private final boolean diffLogs

    /**
     * Maximum tail lines kept per log file when {@link #diffLogs} is set.
     * Zero falls back to {@link LogComparator#DEFAULT_MAX_LINES}.
     */
    private final int logsMaxLines

    /** When true, reconstruct and diff each run's process&#8594;process wiring. */
    private final boolean diffDag

    /** When true, pair processes renamed between the runs (see {@link ProcessRenameDetector}). */
    private final boolean detectRenames

    /** When true, compare the two runs' published output directories. */
    private final boolean diffPublished

    /** Published output directory for run A / run B (only when {@link #diffPublished}). */
    private final Path publishedDirA
    private final Path publishedDirB

    RunComparator(CompareOptions opts = new CompareOptions()) {
        this.showObvious = opts.showObvious
        this.filter = opts.filter ?: ProcessFilter.of([], [])
        this.baseDir = opts.baseDir
        this.baseDirA = opts.baseDirA ?: opts.baseDir
        this.baseDirB = opts.baseDirB ?: opts.baseDir
        this.configFileA = opts.configFileA
        this.configFileB = opts.configFileB
        this.crossProject = norm(this.baseDirA) != norm(this.baseDirB)
        this.perfThreshold = opts.perfThreshold
        this.diffOutputs = opts.diffOutputs
        this.diffInputs = opts.diffInputs
        this.outputsMaxBytes = opts.outputsMaxBytes
        this.diffLogs = opts.diffLogs
        this.logsMaxLines = opts.logsMaxLines
        this.outputsMaxLines = opts.outputsMaxLines
        this.outputsIgnore = OutputIgnore.of(opts.outputsIgnore)
        this.numericTolerance = opts.numericTolerance
        this.diffDag = opts.diffDag
        this.detectRenames = opts.detectRenames
        this.diffPublished = opts.diffPublished
        this.publishedDirA = opts.publishedDirA
        this.publishedDirB = opts.publishedDirB
    }

    /** Absolute, normalised form of a directory for equality comparison; null-safe. */
    private static Path norm(Path p) {
        return p?.toAbsolutePath()?.normalize()
    }

    /**
     * Daemon threads for the shared work-dir I/O pool, so a stuck read never
     * keeps the JVM alive and threads are clearly named in a stack dump.
     */
    private static final ThreadFactory IO_THREAD_FACTORY = new ThreadFactory() {
        private final AtomicInteger seq = new AtomicInteger(1)
        @Override
        Thread newThread(Runnable r) {
            final t = new Thread(r, "nf-diff-io-${seq.getAndIncrement()}")
            t.setDaemon(true)
            return t
        }
    }

    /**
     * Map every matched task pair ({@code a != null && b != null}) through
     * {@code fn}, running the calls concurrently on the shared {@code pool} but
     * returning results in the original {@code tasks} order. Task pairs are
     * independent, read-only I/O, so this is a safe throughput win over a
     * strictly sequential pass. Falls back to a plain sequential pass (never
     * touching the pool) when there is at most one pair to process.
     */
    private static <T> List<T> mapMatchedInParallel(ExecutorService pool, List<TaskDiff> tasks, Function<TaskDiff, T> fn) {
        final matched = new ArrayList<TaskDiff>()
        tasks.each { TaskDiff td ->
            if( td.a != null && td.b != null )
                matched.add(td)
        }
        if( matched.size() <= 1 )
            return matched.collect { TaskDiff td -> fn.apply(td) }

        final futures = new ArrayList<Future<T>>(matched.size())
        matched.each { TaskDiff td ->
            futures.add(pool.submit({ -> fn.apply(td) } as Callable<T>))
        }
        final out = new ArrayList<T>(matched.size())
        futures.each { Future<T> f -> out.add(await(f)) }
        return out
    }

    /**
     * Run two independent suppliers concurrently on the shared {@code pool} and
     * return their results as {@code [first, second]}, preserving order. Used
     * for the two per-run DAG reconstructions, which never share state.
     */
    private static <T> List<T> runInParallel(ExecutorService pool, Callable<T> first, Callable<T> second) {
        final f1 = pool.submit(first)
        final f2 = pool.submit(second)
        return [await(f1), await(f2)]
    }

    /**
     * Block on a future, unwrapping {@link ExecutionException} so the original
     * failure propagates as it would have from the old sequential loop rather
     * than being wrapped in a concurrency-specific exception.
     */
    private static <T> T await(Future<T> f) {
        try {
            return f.get()
        }
        catch( ExecutionException e ) {
            final cause = e.cause
            if( cause instanceof RuntimeException )
                throw (RuntimeException) cause
            if( cause instanceof Error )
                throw (Error) cause
            throw new RuntimeException(cause ?: e)
        }
        catch( InterruptedException e ) {
            Thread.currentThread().interrupt()
            throw new RuntimeException('nf-diff: interrupted while comparing task work directories', e)
        }
    }

    DiffResult compare(RunSnapshot a, RunSnapshot b) {
        final result = new DiffResult(runA: a, runB: b, showObvious: showObvious, perfThreshold: perfThreshold)
        result.metadata = compareMetadata(a, b)
        result.params = compareParams(a, b)
        computeConfig(result, a, b)

        // A process renamed between the runs (EXAMPLEFOO -> EXAMPLE_FOO) would
        // otherwise show as one removed and one added process, with all its
        // tasks unmatched. Compare the task-level layers against a view of run
        // A that uses run B's names for those processes.
        final renames = detectRenames ? new ProcessRenameDetector().detect(a, b) : new ArrayList<ProcessRenameDetector.Rename>()
        final renameMap = new LinkedHashMap<String,String>()
        renames.each { ProcessRenameDetector.Rename r ->
            renameMap.put(r.from, r.to)
            log.info "nf-diff: process ${r.from} looks renamed to ${r.to} (${r.evidence.join('; ')})"
        }
        final viewA = renameMap ? a.withRenamedProcesses(renameMap) : a

        result.processes = compareProcesses(viewA, b, renames).findAll { ProcessDiff pd -> filter.accepts(pd.process) }
        result.software = compareSoftware(viewA, b).findAll { DiffResult.SoftwareDiff sd -> filter.accepts(sd.process) }
        result.efficiency = computeEfficiency(viewA, b).findAll { DiffResult.ProcessEfficiency pe -> filter.accepts(pe.process) }
        result.tasks = compareTasks(viewA, b).findAll { TaskDiff td -> filter.accepts(td.process()) }
        computeTaskWarnings(result, viewA, b)

        result.tasks.each { TaskDiff td ->
            switch( td.kind ) {
                case Kind.ADDED:     result.tasksAdded++;     break
                case Kind.REMOVED:   result.tasksRemoved++;   break
                case Kind.CHANGED:   result.tasksChanged++;   break
                case Kind.UNCHANGED: result.tasksUnchanged++; break
            }
        }

        result.tasksRecomputed = countRecomputed(result.tasks)
        result.regressions = computeRegressions(result.tasks)
        computeFailures(result, viewA, b)

        // The opt-in work-dir layers each fan independent, read-only I/O
        // out across threads. Share a single bounded pool for the whole
        // comparison rather than creating (and tearing down) one per layer, so
        // --diff-all no longer pays for three create/shutdown cycles. The pool
        // is only built when at least one of those layers is enabled.
        final pool = (diffOutputs || diffInputs || diffLogs || diffDag)
                ? Executors.newFixedThreadPool(
                    Math.max(1, Runtime.runtime.availableProcessors()), IO_THREAD_FACTORY)
                : null
        try {
            computeOutputs(result, pool)
            computeInputs(result, pool)
            computeLogs(result, pool)
            computeDag(result, a, b, pool, renameMap)
        }
        finally {
            pool?.shutdownNow()
        }
        computePublished(result)
        return result
    }

    /**
     * Populate the published-outputs layer: compare the two runs' published
     * result directories ({@code --published-a} / {@code --published-b}).
     * Skipped unless both directories were supplied. Unlike the work-dir output
     * layer, this reads the durable published tree, so it works even after the
     * work directories have been cleaned up or lived on remote storage. A
     * published-file change counts toward {@link DiffResult#isIdentical()} and
     * {@code --fail-on-change}, exactly like a work-dir output change.
     */
    private void computePublished(DiffResult result) {
        if( !diffPublished )
            return
        result.diffPublished = true

        final comparator = new PublishedComparator(outputsMaxBytes, outputsMaxLines, outputsIgnore, numericTolerance)
        final pd = comparator.compare(publishedDirA, publishedDirB)
        result.published = pd

        if( !pd.availableA || !pd.availableB )
            result.publishedNote = pd.note
        else if( pd.sameDir )
            result.publishedNote = ('Both `--published-a` and `--published-b` point at the same directory, so there ' +
                    'is nothing to compare.').toString()
        else {
            final capped = outputsMaxBytes > 0
                    ? " Same-size files larger than ${outputsMaxBytes} bytes are left content-unverified." : ''
            result.publishedNote = ("Published output files compared by size, then SHA-256 for same-size files, " +
                    "from `${publishedDirA}` (run A) and `${publishedDirB}` (run B). Changed text files are additionally " +
                    "diffed line by line (first ${outputsMaxLines} lines per file; binary files show a size/hash " +
                    "change only). Symlinks are followed, so this works whether `publishDir` used copy or symlink " +
                    "mode.${capped}${ignoredNote(pd.ignoredFiles.size())}${toleranceNote(pd.files)}").toString()
        }
    }

    /**
     * Populate the wiring layer: reconstruct each run's process&#8594;process
     * edges from its task work-dir input symlinks (via {@link DagComparator})
     * and diff the two edge sets. Skipped unless {@code --diff-dag} was
     * requested. Edges are kept when the {@link #filter} accepts either
     * endpoint. This layer is informational only — the wiring is a best-effort
     * reconstruction bounded by which work directories still exist locally, so
     * it never affects {@link DiffResult#isIdentical()} or {@code --fail-on-change}.
     */
    private void computeDag(DiffResult result, RunSnapshot a, RunSnapshot b, ExecutorService pool, Map<String,String> renames) {
        if( !diffDag )
            return
        result.diffDag = true

        // graphOf has no mutable instance state, so one comparator can build
        // both runs' graphs concurrently. The two reconstructions are fully
        // independent (they may hit different lineage stores / work dirs).
        final comparator = new DagComparator()
        final graphs = runInParallel(pool,
                { -> comparator.graphOf(a, baseDirA) } as Callable<DagComparator.RunGraph>,
                { -> comparator.graphOf(b, baseDirB) } as Callable<DagComparator.RunGraph>)
        final graphA = graphs[0]
        final graphB = graphs[1]
        // Run A's graph is built from its own (lineage / work-dir) records, so
        // map renamed processes to run B's names before comparing edges.
        final Set<DiffResult.DagEdge> edgesA = renames
                ? (graphA.edges.collect { DiffResult.DagEdge e ->
                        new DiffResult.DagEdge(from: renames.get(e.from) ?: e.from, to: renames.get(e.to) ?: e.to) } as Set<DiffResult.DagEdge>)
                : (graphA.edges as Set<DiffResult.DagEdge>)

        final all = new TreeSet<DiffResult.DagEdge>({ DiffResult.DagEdge x, DiffResult.DagEdge y ->
            final byTo = (x.to ?: '') <=> (y.to ?: '')
            byTo != 0 ? byTo : ((x.from ?: '') <=> (y.from ?: ''))
        } as Comparator<DiffResult.DagEdge>)
        all.addAll(edgesA)
        all.addAll(graphB.edges)

        final diffs = new ArrayList<DiffResult.DagEdgeDiff>()
        all.each { DiffResult.DagEdge e ->
            if( !filter.accepts(e.from) && !filter.accepts(e.to) )
                return
            final inA = edgesA.contains(e)
            final inB = graphB.edges.contains(e)
            final kind = inA && inB ? Kind.UNCHANGED : (inB ? Kind.ADDED : Kind.REMOVED)
            diffs << new DiffResult.DagEdgeDiff(edge: e, kind: kind)
        }
        // Changed edges first (added, then removed), unchanged last.
        diffs.sort { DiffResult.DagEdgeDiff d -> dagRank(d.kind) }
        result.dag = diffs

        result.dagNote = dagNote(graphA, graphB)
    }

    /** Sort rank so added edges lead, then removed, then unchanged. */
    private static int dagRank(Kind kind) {
        switch( kind ) {
            case Kind.ADDED:   return 0
            case Kind.REMOVED: return 1
            default:           return 2
        }
    }

    /**
     * Build the human-readable note for the wiring layer, tailored to how each
     * run's graph was obtained: authoritative when read from the lineage store,
     * best-effort when inferred from work-dir symlinks.
     */
    private static String dagNote(DagComparator.RunGraph graphA, DagComparator.RunGraph graphB) {
        return truncationNote(graphA, graphB, unreadableNote(graphA, graphB, baseDagNote(graphA, graphB)))
    }

    /** Add a warning when a lineage store had more records than nf-diff reads. */
    private static String truncationNote(DagComparator.RunGraph graphA, DagComparator.RunGraph graphB, String note) {
        final runs = [['A', graphA], ['B', graphB]]
                .findAll { List it -> ((DagComparator.RunGraph) it[1]).lineageTruncated }
                .collect { List it -> "run ${it[0]}".toString() }
        if( !runs )
            return note
        final cap = String.format(Locale.ROOT, '%,d', LineageStore.maxRecords)
        final whose = runs.size() == 2 ? 'The lineage store of both runs has' : "The lineage store of ${runs[0]} has"
        return (note + " **Incomplete:** ${whose} more than ${cap} records. nf-diff read only the first ${cap}, " +
                'so some wiring may be missing.').toString()
    }

    private static String unreadableNote(DagComparator.RunGraph graphA, DagComparator.RunGraph graphB, String note) {
        final unreadable = [['A', graphA], ['B', graphB]].findResults { List it ->
            final loc = ((DagComparator.RunGraph) it[1]).unreadableLineage
            loc ? "run ${it[0]}'s lineage store `${loc}` (`lineage.store.location`)".toString() : null
        }
        if( !unreadable )
            return note
        return (note + ' Could not read ' + unreadable.join(' or ') +
                ': it is missing, or is a remote store, which nf-diff cannot read.').toString()
    }

    private static String baseDagNote(DagComparator.RunGraph graphA, DagComparator.RunGraph graphB) {
        final bothLineage = graphA.source == DagComparator.Source.LINEAGE &&
                graphB.source == DagComparator.Source.LINEAGE
        if( bothLineage )
            return 'Process wiring read from the Nextflow data-lineage store (each task\'s recorded input ' +
                    'provenance), so it is authoritative and needs no work directories. For information only. ' +
                    'It never affects the **identical** verdict or `--fail-on-change`.'

        final anyLineage = graphA.source == DagComparator.Source.LINEAGE ||
                graphB.source == DagComparator.Source.LINEAGE
        final anyWorkdir = graphA.anyWorkdir || graphB.anyWorkdir
        if( !anyLineage && !anyWorkdir )
            return 'No lineage store and no local work directories were available, so process wiring could not ' +
                    'be reconstructed. DAG diffing reads the `.lineage/` store when present, otherwise it needs the ' +
                    'tasks\' work directories to still exist on this machine.'

        final missing = graphA.missingWorkdirs + graphB.missingWorkdirs
        String base
        if( anyLineage )
            // One side is authoritative (lineage), the other inferred from symlinks.
            base = 'One run\'s wiring was read from the data-lineage store (authoritative); the other was ' +
                    'inferred from work-dir input symlinks (best-effort). For information only. It never affects ' +
                    'the **identical** verdict or `--fail-on-change`.'
        else
            base = 'Process wiring inferred from each task\'s staged input symlinks (a link into another task\'s ' +
                    'work directory is a producer→consumer edge). This is a best-effort reconstruction. Set ' +
                    '`lineage.enabled=true` for an authoritative graph. For information only. It never affects ' +
                    'the **identical** verdict or `--fail-on-change`.'
        if( missing > 0 )
            return (base + " ${missing} task(s) had a missing work directory; recovered wiring may be incomplete.").toString()
        return base
    }

    /**
     * Populate the staged-inputs layer ({@code --diff-inputs}): for each task
     * matched in both runs, compare the input files Nextflow staged into its
     * work directory (see {@link InputComparator}). Like the outputs layer it
     * needs the work directories, and a changed input counts as a difference.
     */
    private void computeInputs(DiffResult result, ExecutorService pool) {
        if( !diffInputs )
            return
        result.diffInputs = true
        final comparator = new InputComparator(outputsMaxBytes, outputsMaxLines, numericTolerance)
        final matched = result.tasks.findAll { TaskDiff td -> td.a != null && td.b != null }
        result.inputs = mapMatchedInParallel(pool, matched,
                { TaskDiff td -> comparator.compare(td.a, td.b) } as Function<TaskDiff, DiffResult.OutputDiff>)

        final unavailable = result.inputs.count { DiffResult.OutputDiff od -> !od.availableA || !od.availableB }
        if( result.inputs.isEmpty() )
            result.inputsNote = 'No tasks were matched in both runs, so there were no inputs to compare.'
        else if( unavailable == result.inputs.size() )
            result.inputsNote = ('No work directories were available locally, so inputs could not be compared. ' +
                    'Input diffing needs the tasks\' work directories to still exist on this machine.').toString()
        else
            result.inputsNote = ("Input files staged into each task's work directory (Nextflow's input symlinks), " +
                    "followed to the files they point at as those exist now. Inputs that resolve to the same file in " +
                    "both runs are unchanged without being read; others are compared by size, then SHA-256, and " +
                    "changed text files are diffed line by line. Inputs staged by copy are not covered." +
                    (unavailable > 0 ? " ${unavailable} task(s) had a missing work directory and were skipped." : '') +
                    toleranceNote(result.inputs.collectMany { DiffResult.OutputDiff od -> od.files })).toString()
    }

    /**
     * Populate the outputs layer: for each task matched in both runs, compare
     * the files it wrote to its work directory. Skipped unless output diffing
     * was requested. Only matched tasks are inspected — an added/removed task
     * has no counterpart to diff outputs against.
     */
    private void computeOutputs(DiffResult result, ExecutorService pool) {
        if( !diffOutputs )
            return
        result.diffOutputs = true

        // One comparator instance is shared across threads: compare() only
        // reads final config and creates fresh locals per call, so it is safe
        // to run matched task pairs concurrently (each pair streams SHA-256 over
        // independent work dirs). Ordering follows result.tasks regardless.
        final comparator = new OutputComparator(outputsMaxBytes, outputsMaxLines, outputsIgnore, numericTolerance)
        result.outputs = mapMatchedInParallel(pool, result.tasks,
                { TaskDiff td -> comparator.compare(td.a, td.b) } as Function<TaskDiff, DiffResult.OutputDiff>)

        final unavailable = result.outputs.count { DiffResult.OutputDiff od -> !od.availableA || !od.availableB }
        final capped = outputsMaxBytes > 0 ? " Same-size files larger than ${outputsMaxBytes} bytes are left content-unverified." : ''
        if( result.outputs.isEmpty() )
            result.outputsNote = 'No tasks were matched in both runs, so there were no outputs to compare.'
        else if( unavailable == result.outputs.size() )
            result.outputsNote = ('No work directories were available locally, so outputs could not be compared. ' +
                    'Output diffing needs the tasks\' work directories to still exist on this machine.').toString()
        else
            result.outputsNote = ("Output files compared by size, then SHA-256 for same-size files, from each task's " +
                    "work directory as it exists now. Changed text files are additionally diffed line by line " +
                    "(first ${outputsMaxLines} lines per file; binary files show a size/hash change only).${capped}" +
                    (unavailable > 0 ? " ${unavailable} task(s) had a missing work directory and were skipped." : '') +
                    ignoredNote((int) result.outputs.sum(0) { DiffResult.OutputDiff od -> od.ignoredFiles.size() }) +
                    toleranceNote(result.outputs.collectMany { DiffResult.OutputDiff od -> od.files })).toString()
    }

    /** Note fragment saying a numeric tolerance is in use and how many files it let through, or empty. */
    private String toleranceNote(List<DiffResult.OutputFileDiff> files) {
        if( numericTolerance <= 0 )
            return ''
        final count = files.count { DiffResult.OutputFileDiff f -> f.withinTolerance } as int
        return (" Numbers in text files were compared with `--numeric-tolerance=${numericTolerance}`; " +
                "${count} file(s) differed only within it and count as unchanged.").toString()
    }

    /** Note fragment saying how many files --outputs-ignore skipped, or empty. */
    private String ignoredNote(int count) {
        if( outputsIgnore.isEmpty() )
            return ''
        return " ${count} file(s) matching `--outputs-ignore` (${outputsIgnore.describe()}) were skipped and never count as a change.".toString()
    }

    /**
     * Populate the logs layer: for each task matched in both runs, compare the
     * standard log files ({@code .command.out/.err/.log}) it wrote to its work
     * directory. Skipped unless log diffing was requested. Only matched tasks
     * are inspected — an added/removed task has no counterpart to diff against.
     * This layer is informational and never affects {@link DiffResult#isIdentical()}.
     */
    private void computeLogs(DiffResult result, ExecutorService pool) {
        if( !diffLogs )
            return
        result.diffLogs = true

        // Shared, stateless comparator; matched task pairs are diffed in
        // parallel (independent, read-only per-task log I/O) while the returned
        // list preserves result.tasks order.
        final comparator = new LogComparator(logsMaxLines)
        result.logs = mapMatchedInParallel(pool, result.tasks,
                { TaskDiff td -> comparator.compare(td.a, td.b) } as Function<TaskDiff, DiffResult.LogDiff>)

        final unavailable = result.logs.count { DiffResult.LogDiff ld -> !ld.availableA || !ld.availableB }
        if( result.logs.isEmpty() )
            result.logsNote = 'No tasks were matched in both runs, so there were no task logs to compare.'
        else if( unavailable == result.logs.size() )
            result.logsNote = ('No work directories were available locally, so task logs could not be compared. ' +
                    'Log diffing needs the tasks\' work directories to still exist on this machine.').toString()
        else
            result.logsNote = ("Task stdout and stderr (`.command.out`, `.command.err`, `.command.log`) compared line by line, tailed to the last " +
                    "${logsMaxLines} lines per file. Logs are for information only. They never affect the " +
                    "**identical** verdict or `--fail-on-change`." +
                    (unavailable > 0 ? " ${unavailable} task(s) had a missing work directory and were skipped." : '')).toString()
    }

    /**
     * Count matched tasks whose cache hash differs between the two runs. A
     * differing hash means Nextflow would recompute the task rather than resume
     * it, so this is the "why did work get redone?" signal.
     */
    private static int countRecomputed(List<TaskDiff> tasks) {
        int n = 0
        tasks.each { TaskDiff td ->
            if( td.a != null && td.b != null && td.a.hash != null && td.b.hash != null && td.a.hash != td.b.hash )
                n++
        }
        return n
    }

    /**
     * Flag numeric metrics (runtime, memory) that changed by at least
     * {@link #perfThreshold} percent between matched tasks. The result is sorted
     * worst-regression first (largest positive delta), with improvements after.
     */
    private List<DiffResult.RegressionDiff> computeRegressions(List<TaskDiff> tasks) {
        final out = new ArrayList<DiffResult.RegressionDiff>()
        tasks.each { TaskDiff td ->
            if( td.a == null || td.b == null )
                return
            PERF_METRICS.each { List<String> m ->
                final field = m[0]
                final label = m[1]
                final va = td.a.numeric(field)
                final vb = td.b.numeric(field)
                final pct = Format.pctDelta(va, vb)
                // An unchanged metric (0.0%) is never a regression, even with
                // --perf-threshold=0, which means "flag any measurable change" (#19).
                if( pct == null || pct == 0.0d || Math.abs(pct) < perfThreshold )
                    return
                // Sub-second realtime changes are below Nextflow's worst-case
                // timing resolution (whole seconds in BusyBox-based containers).
                if( field == 'realtime' && Math.abs(vb - va) < MIN_REALTIME_DELTA_MILLIS )
                    return
                out << new DiffResult.RegressionDiff(
                        taskKey  : td.key,
                        process  : td.process(),
                        metric   : field,
                        label    : label,
                        valueA   : va,
                        valueB   : vb,
                        displayA : td.a.display.get(field),
                        displayB : td.b.display.get(field),
                        pctDelta : pct,
                        sameHash : td.a.hash != null && td.a.hash == td.b.hash )
            }
        }
        out.sort { DiffResult.RegressionDiff r -> -r.pctDelta }
        return out
    }

    private List<FieldDiff> compareMetadata(RunSnapshot a, RunSnapshot b) {
        final diffs = new ArrayList<FieldDiff>()
        // Pipeline (project) name — a real change worth flagging when it differs.
        // Added only when at least one run recorded it, so runs without a
        // lineage store or a parseable command are not padded with a blank row.
        if( a.pipeline != null || b.pipeline != null )
            diffs << field('Pipeline', a.pipeline, b.pipeline)
        diffs << field('Run name', a.runName, b.runName)
        diffs << field('Session ID', a.sessionId?.toString(), b.sessionId?.toString())
        // Use the Nextflow/Platform status vocabulary (SUCCEEDED/FAILED) rather
        // than the terse OK/ERR history tokens, matching the header status pill.
        diffs << field('Status', a.statusLabel(), b.statusLabel())
        diffs << field('Revision', a.revisionId, b.revisionId)
        diffs << field('Command', a.command, b.command)
        diffs << field('Launched', a.timestamp?.toString(), b.timestamp?.toString())
        diffs << field('Wall duration', Format.duration(a.durationMillis), Format.duration(b.durationMillis))
        diffs << field('Total task realtime', Format.duration(a.totalRealtimeMillis()), Format.duration(b.totalRealtimeMillis()))
        final suffix = filter.isPassThrough() ? '' : ' (filtered)'
        final ta = a.tasks.findAll { TaskInfo t -> filter.accepts(t.process ?: '(unknown)') }
        final tb = b.tasks.findAll { TaskInfo t -> filter.accepts(t.process ?: '(unknown)') }
        diffs << field('Task count' + suffix, String.valueOf(ta.size()), String.valueOf(tb.size()))
        diffs << field('Cached tasks' + suffix, String.valueOf(ta.count { it.cached }), String.valueOf(tb.count { it.cached }), !filter.isPassThrough())
        diffs << field('Distinct processes' + suffix, String.valueOf(ta.collect { it.process ?: '(unknown)' }.toSet().size()), String.valueOf(tb.collect { it.process ?: '(unknown)' }.toSet().size()))
        // Nextflow version & runtime environment, recovered from the lineage
        // WorkflowRun record (Nextflow does not persist per-run plugin versions,
        // so those cannot be compared). Each row is added only when at least one
        // run recorded the value, so non-lineage runs are not padded with blank
        // rows. Version/engine/Wave/Fusion are meaningful changes; the build
        // number tracks the version and is treated as context (see OBVIOUS_METADATA).
        if( a.nextflowVersion != null || b.nextflowVersion != null ) {
            diffs << field('Nextflow version', a.nextflowVersion, b.nextflowVersion)
            diffs << field('Nextflow build', a.nextflowBuild, b.nextflowBuild)
        }
        if( a.containerEngine != null || b.containerEngine != null )
            diffs << field('Container engine', a.containerEngine, b.containerEngine)
        if( a.waveEnabled != null || b.waveEnabled != null )
            diffs << field('Wave enabled', boolText(a.waveEnabled), boolText(b.waveEnabled))
        if( a.fusionEnabled != null || b.fusionEnabled != null )
            diffs << field('Fusion enabled', boolText(a.fusionEnabled), boolText(b.fusionEnabled))
        diffs.each { FieldDiff fd -> fd.obvious = OBVIOUS_METADATA.contains(fd.field) }
        return diffs
    }

    /** Render a nullable environment flag for display; null (unrecorded) stays null so the row shows a missing value. */
    private static String boolText(Boolean value) {
        return value != null ? value.toString() : null
    }

    /**
     * Diff the launch-command flags of the two runs. Nextflow options (single
     * dash) are listed first, then pipeline params (double dash); each group is
     * sorted by name for stable output. A flag present in only one run shows a
     * missing value on the other side.
     */
    private List<FieldDiff> compareParams(RunSnapshot a, RunSnapshot b) {
        final ra = CommandParams.resolve(a.command, baseDirA)
        final rb = CommandParams.resolve(b.command, baseDirB)
        final pa = ra.values
        final pb = rb.values
        final keys = new TreeSet<String>()
        keys.addAll(pa.keySet())
        keys.addAll(pb.keySet())

        final ordered = new ArrayList<String>()
        ordered.addAll(keys.findAll { String k -> !CommandParams.isPipelineParam(k) })
        ordered.addAll(keys.findAll { String k -> CommandParams.isPipelineParam(k) })

        return ordered.collect { String k ->
            final fd = field(k, pa.get(k), pb.get(k), OBVIOUS_PARAM_KEYS.contains(k))
            fd.sourceA = ra.sources.get(k)
            fd.sourceB = rb.sources.get(k)
            return fd
        }
    }

    /**
     * Populate the configuration layer: resolve each run's effective Nextflow
     * config (see {@link ConfigLoader}) and diff the flattened key/value maps.
     * Config resolution reads the current on-disk config files, so failures
     * (missing project dir, unparseable config, unknown profile) are recorded
     * as a note rather than allowed to break the whole comparison.
     */
    private void computeConfig(DiffResult result, RunSnapshot a, RunSnapshot b) {
        if( baseDirA == null && baseDirB == null ) {
            result.configNote = 'Configuration diff skipped: no project directory available.'
            return
        }
        Map<String,String> ca
        Map<String,String> cb
        try {
            ca = ConfigLoader.resolveCached(a.command, baseDirA, a.revisionId, configFileA)
            cb = ConfigLoader.resolveCached(b.command, baseDirB, b.revisionId, configFileB)
        }
        catch( Exception e ) {
            log.warn "nf-diff: could not resolve configuration: ${e.message}"
            result.configNote = crossProject
                    ? "Configuration could not be resolved from `${baseDirA}` (run A) / `${baseDirB}` (run B): ${e.message}".toString()
                    : "Configuration could not be resolved from `${baseDirA}`: ${e.message}".toString()
            return
        }

        final keys = new TreeSet<String>()
        keys.addAll(ca.keySet())
        keys.addAll(cb.keySet())
        result.config = keys.collect { String k -> field(k, ca.get(k), cb.get(k)) }

        if( keys.isEmpty() )
            result.configNote = crossProject
                    ? "No Nextflow configuration was resolved from `${baseDirA}` (run A) or `${baseDirB}` (run B).".toString()
                    : "No Nextflow configuration was resolved from `${baseDirA}` for either run.".toString()
        else
            result.configNote = crossProject
                    ? ('Resolved from the current on-disk config files under ' +
                       "`${baseDirA}` (run A) and `${baseDirB}` (run B), applying each run's " +
                       '`-profile`, `-c` and `-C` options, `--params` and `-params-file` (plus the pipeline\'s own config for remote pipelines). This is not a snapshot of the config at launch time.').toString()
                    : ('Resolved from the current on-disk config files under ' +
                       "`${baseDirA}`, applying each run's `-profile`, `-c` and `-C` options, `--params` and " +
                       '`-params-file` (plus the pipeline\'s own config for remote pipelines). This is not a snapshot of the config at launch time.').toString()

        final revNotes = [['A', a.command, baseDirA], ['B', b.command, baseDirB]].findResults { List it ->
            final n = ConfigLoader.revisionNote((String) it[1], (Path) (it[2] ?: java.nio.file.Paths.get('.')))
            n ? "Run ${it[0]}: ${n}".toString() : null
        }
        if( revNotes )
            result.configNote = result.configNote + ' ' + revNotes.join('; ') + '.'

        final replaced = [['A', configFileA], ['B', configFileB]].findResults { List it ->
            it[1] != null ? "run ${it[0]} used `${it[1]}`".toString() : null
        }
        if( replaced )
            result.configNote = result.configNote + ' In place of `nextflow.config`, ' + replaced.join(' and ') + '.'

        final missing = [['A', a.command, baseDirA], ['B', b.command, baseDirB]].findResults { List it ->
            final files = ConfigLoader.missingConfigFiles((String) it[1], (Path) it[2])
            files ? "run ${it[0]}'s ${files.collect { String f -> "`${f}`" }.join(', ')}".toString() : null
        }
        if( missing )
            result.configNote = result.configNote + ' These config files from the launch command no longer exist, ' +
                    'so they were left out: ' + missing.join('; ') + '.'

        result.configProvenance = computeConfigProvenance(a, b)
    }

    /**
     * Determine whether the working tree the config was resolved from has
     * drifted from the git revision each run was launched at. When the checkout
     * moved (or has uncommitted changes) since a run, the resolved config no
     * longer reflects what that run actually used — a caveat surfaced by the
     * renderers. Git state is inspected best-effort: when {@code baseDir} is not
     * a git work tree, the provenance simply reports "unknown" and warns about
     * nothing.
     */
    private DiffResult.ConfigProvenance computeConfigProvenance(RunSnapshot a, RunSnapshot b) {
        final prov = new DiffResult.ConfigProvenance(
                crossProject: crossProject,
                revisionA: a.revisionId,
                revisionB: b.revisionId )

        final gp = new GitProvenance()
        final stateA = gp.inspect(baseDirA)
        // In same-project mode both runs share one tree, so reuse stateA rather
        // than inspecting the same directory twice.
        final stateB = crossProject ? gp.inspect(baseDirB) : stateA

        prov.gitAvailable = crossProject ? (stateA.isRepo() || stateB.isRepo()) : stateA.isRepo()

        // Run A side (also the shared tree in same-project mode).
        final Predicate<String> commitInA = { String rev -> gp.isCommit(baseDirA, rev) } as Predicate<String>
        final Predicate<String> commitInB = { String rev -> gp.isCommit(baseDirB, rev) } as Predicate<String>

        if( stateA.isRepo() ) {
            prov.currentRevision = stateA.headCommit
            prov.workingTreeDirty = stateA.dirty
            prov.driftedA = revisionDrifted(a.revisionId, stateA.headCommit, commitInA)
        }

        // Run B side.
        if( crossProject ) {
            prov.dirA = baseDirA?.toString()
            prov.dirB = baseDirB?.toString()
            if( stateB.isRepo() ) {
                prov.currentRevisionB = stateB.headCommit
                prov.dirtyB = stateB.dirty
                prov.driftedB = revisionDrifted(b.revisionId, stateB.headCommit, commitInB)
            }
        }
        else if( stateA.isRepo() ) {
            prov.driftedB = revisionDrifted(b.revisionId, stateA.headCommit, commitInA)
        }
        return prov
    }

    /**
     * True when a run's recorded revision is a commit of the launch directory's
     * repository and differs from its current HEAD.
     *
     * <p>Nextflow records {@code commitId ?: scriptId} in history, so the value
     * is frequently NOT a commit of this repo: a local {@code main.nf} run
     * records a hash of the script text, and a remote/hub pipeline records a
     * commit of its {@code ~/.nextflow/assets} checkout (#9). Such values carry
     * no evidence about the launch directory and are never treated as drift;
     * only a revision that {@code isRepoCommit} confirms is compared. Commit ids
     * may be abbreviated, so a shared prefix in either direction is a match
     * (checked first, so the common no-drift case needs no extra git call).
     * Package-private for unit testing.
     */
    static boolean revisionDrifted(String runRevision, String currentHead, Predicate<String> isRepoCommit) {
        if( !runRevision || !currentHead )
            return false
        final r = runRevision.trim()
        final c = currentHead.trim()
        if( !r || c.startsWith(r) || r.startsWith(c) )
            return false
        return isRepoCommit != null && isRepoCommit.test(r)
    }

    /**
     * Task counts per process. {@code a} is run A as seen through the detected
     * {@code renames} (so a renamed process already carries run B's name);
     * those rows are tagged with run A's original name and the evidence.
     */
    private List<ProcessDiff> compareProcesses(RunSnapshot a, RunSnapshot b, List<ProcessRenameDetector.Rename> renames) {
        final countsA = a.taskCountByProcess()
        final countsB = b.taskCountByProcess()
        final names = new TreeSet<String>()
        names.addAll(countsA.keySet())
        names.addAll(countsB.keySet())
        final byTarget = new HashMap<String,ProcessRenameDetector.Rename>()
        renames.each { ProcessRenameDetector.Rename r -> byTarget.put(r.to, r) }

        return names.collect { String p ->
            final r = byTarget.get(p)
            new ProcessDiff(process: p, countA: (countsA[p] ?: 0), countB: (countsB[p] ?: 0),
                    renamedFrom: r?.from, renameEvidence: r != null ? new ArrayList<String>(r.evidence) : new ArrayList<String>())
        }
    }

    /**
     * Diff the software environment per process: the distinct container
     * image(s) and conda package spec(s) each process's tasks ran with. A
     * process present in only one run is ADDED/REMOVED; a process present in
     * both whose container or conda set differs is CHANGED. Values come from
     * the cached trace records, so this needs no work directories.
     */
    private List<DiffResult.SoftwareDiff> compareSoftware(RunSnapshot a, RunSnapshot b) {
        final sa = softwareByProcess(a)
        final sb = softwareByProcess(b)
        final names = new TreeSet<String>()
        names.addAll(sa.keySet())
        names.addAll(sb.keySet())

        return names.collect { String p ->
            final ea = sa.get(p)
            final eb = sb.get(p)
            final containersA = ea != null ? new ArrayList<String>(ea.get('containers')) : new ArrayList<String>()
            final containersB = eb != null ? new ArrayList<String>(eb.get('containers')) : new ArrayList<String>()
            final condaA = ea != null ? new ArrayList<String>(ea.get('conda')) : new ArrayList<String>()
            final condaB = eb != null ? new ArrayList<String>(eb.get('conda')) : new ArrayList<String>()

            DiffResult.Kind kind
            if( ea != null && eb == null )
                kind = Kind.REMOVED
            else if( ea == null && eb != null )
                kind = Kind.ADDED
            else
                kind = (containersA != containersB || condaA != condaB) ? Kind.CHANGED : Kind.UNCHANGED

            return new DiffResult.SoftwareDiff(
                    process     : p,
                    containersA : containersA, containersB : containersB,
                    condaA      : condaA, condaB : condaB,
                    kind        : kind )
        }
    }

    /**
     * Collect the distinct container image(s) and conda spec(s) each process
     * used across its tasks, keyed by process name. Values are read from the
     * task's {@code container} field and its formatted {@code conda} value;
     * empty or {@code -} placeholders are treated as absent.
     */
    private static Map<String,Map<String,Set<String>>> softwareByProcess(RunSnapshot snap) {
        final map = new TreeMap<String,Map<String,Set<String>>>()
        snap.tasks.each { TaskInfo t ->
            final p = t.process ?: '(unknown)'
            Map<String,Set<String>> entry = map.get(p)
            if( entry == null ) {
                entry = ['containers': new TreeSet<String>(), 'conda': new TreeSet<String>()] as Map<String,Set<String>>
                map.put(p, entry)
            }
            final container = cleanSoftware(t.container)
            if( container != null )
                entry.get('containers').add(container)
            final conda = cleanSoftware(t.display?.get('conda'))
            if( conda != null )
                entry.get('conda').add(conda)
        }
        return map
    }

    /** Normalise a software value: trim, treating empty or {@code -} placeholders as absent. */
    private static String cleanSoftware(String value) {
        if( value == null )
            return null
        final v = value.trim()
        return (v.isEmpty() || v == '-') ? null : v
    }

    /**
     * Compute per-process resource-provisioning efficiency for both runs: the
     * requested {@code cpus}/{@code memory} versus the measured peak
     * {@code %cpu}/{@code peak_rss}, aggregated per process. All values come
     * from the cached trace records, so no work directories are needed. Peaks
     * are taken as the max across the process's tasks (a retried task that used
     * more is the honest worst case); requested values are likewise the max
     * (a task retried with a bumped request represents the allocation that
     * mattered). Processes with neither a CPU nor a memory figure on either
     * side are dropped so the layer stays quiet when the trace lacks metrics.
     */
    private List<DiffResult.ProcessEfficiency> computeEfficiency(RunSnapshot a, RunSnapshot b) {
        final map = new TreeMap<String,DiffResult.ProcessEfficiency>()
        accumulateEfficiency(map, a, true)
        accumulateEfficiency(map, b, false)
        return new ArrayList<DiffResult.ProcessEfficiency>(map.values()).findAll { DiffResult.ProcessEfficiency e ->
            e.cpuEffA() != null || e.cpuEffB() != null || e.memEffA() != null || e.memEffB() != null
        }
    }

    private static void accumulateEfficiency(Map<String,DiffResult.ProcessEfficiency> map, RunSnapshot snap, boolean sideA) {
        snap.tasks.each { TaskInfo t ->
            final p = t.process ?: '(unknown)'
            DiffResult.ProcessEfficiency e = map.get(p)
            if( e == null ) {
                e = new DiffResult.ProcessEfficiency(process: p)
                map.put(p, e)
            }
            final Integer cpus = t.numeric('cpus')?.intValue()
            final Long mem = t.numeric('memory')
            final Double pcpu = t.numericDouble('%cpu')
            final Long rss = t.numeric('peak_rss')
            if( sideA ) {
                e.cpusReqA = maxInt(e.cpusReqA, cpus)
                e.memReqBytesA = maxLong(e.memReqBytesA, mem)
                e.peakCpuPctA = maxDouble(e.peakCpuPctA, pcpu)
                e.peakRssBytesA = maxLong(e.peakRssBytesA, rss)
            }
            else {
                e.cpusReqB = maxInt(e.cpusReqB, cpus)
                e.memReqBytesB = maxLong(e.memReqBytesB, mem)
                e.peakCpuPctB = maxDouble(e.peakCpuPctB, pcpu)
                e.peakRssBytesB = maxLong(e.peakRssBytesB, rss)
            }
        }
    }

    private static Integer maxInt(Integer cur, Integer val) {
        if( val == null ) return cur
        if( cur == null ) return val
        return Math.max(cur, val)
    }

    private static Long maxLong(Long cur, Long val) {
        if( val == null ) return cur
        if( cur == null ) return val
        return Math.max(cur, val)
    }

    private static Double maxDouble(Double cur, Double val) {
        if( val == null ) return cur
        if( cur == null ) return val
        return Math.max(cur, val)
    }

    /**
     * Populate the failure rollup: the failed tasks in each run and their
     * roll-up by (process, status, exit) signature — the top-level "what failed
     * and why" summary. Failures are detected from cached status/exit fields, so
     * no work directories are needed. Respects the active process filter so the
     * rollup is consistent with the rest of the report. Informational only — it
     * never affects {@link DiffResult#isIdentical()}.
     */
    private void computeFailures(DiffResult result, RunSnapshot a, RunSnapshot b) {
        result.failuresA = collectFailures(a)
        result.failuresB = collectFailures(b)
        result.failureGroups = groupFailures(result.failuresA, result.failuresB)
    }

    /** Failed tasks in a run, in task order, filtered by the active process filter. */
    private List<DiffResult.TaskFailure> collectFailures(RunSnapshot snap) {
        final out = new ArrayList<DiffResult.TaskFailure>()
        snap.tasks.each { TaskInfo t ->
            final p = t.process ?: '(unknown)'
            if( !filter.accepts(p) )
                return
            if( DiffResult.isTaskFailure(t.status, t.exit) ) {
                out << new DiffResult.TaskFailure(
                        taskKey: t.matchKey(),
                        process: p,
                        tag    : t.tag,
                        attempt: t.numeric('attempt'),
                        status : (t.status ?: 'UNKNOWN'),
                        exit   : DiffResult.normalizeExit(t.exit) )
            }
        }
        return out
    }

    /**
     * Roll failures up by their (process, status, exit) signature, counting how
     * many tasks matched it in each run. Sorted with the biggest total blast
     * radius first, then by process for stable output.
     */
    private static List<DiffResult.FailureGroup> groupFailures(List<DiffResult.TaskFailure> a,
                                                               List<DiffResult.TaskFailure> b) {
        final map = new LinkedHashMap<String,DiffResult.FailureGroup>()
        accumulateFailures(map, a, true)
        accumulateFailures(map, b, false)
        final groups = new ArrayList<DiffResult.FailureGroup>(map.values())
        groups.sort { DiffResult.FailureGroup x, DiffResult.FailureGroup y ->
            final byTotal = (y.countA + y.countB) <=> (x.countA + x.countB)
            if( byTotal != 0 )
                return byTotal
            final byProc = (x.process ?: '') <=> (y.process ?: '')
            if( byProc != 0 )
                return byProc
            return (x.exit ?: '') <=> (y.exit ?: '')
        }
        return groups
    }

    private static void accumulateFailures(Map<String,DiffResult.FailureGroup> map,
                                           List<DiffResult.TaskFailure> failures, boolean sideA) {
        failures.each { DiffResult.TaskFailure f ->
            final key = "${f.process}\u0000${f.status}\u0000${f.exit}".toString()
            DiffResult.FailureGroup g = map.get(key)
            if( g == null ) {
                g = new DiffResult.FailureGroup(process: f.process, status: f.status, exit: f.exit)
                map.put(key, g)
            }
            if( sideA ) g.countA++
            else        g.countB++
        }
    }

    private void computeTaskWarnings(DiffResult result, RunSnapshot a, RunSnapshot b) {
        final retried = new LinkedHashSet<String>()
        [a, b].each { RunSnapshot s ->
            final procOf = new HashMap<String,String>()
            s.tasks.each { TaskInfo t -> procOf.put(t.matchKey(), t.process ?: '(unknown)') }
            s.attemptCounts().each { String k, Integer n ->
                if( n > 1 && filter.accepts(procOf.get(k)) )
                    retried << k
            }
        }
        if( retried )
            result.warnings << "${retried.size()} task(s) have multiple attempts; the final attempt is compared (${retried.take(5).join(', ')}${retried.size() > 5 ? ', ...' : ''}).".toString()

        final positional = new LinkedHashSet<String>()
        positional.addAll(a.positionallyMatchedProcesses())
        positional.addAll(b.positionallyMatchedProcesses())
        final shown = positional.findAll { String p -> filter.accepts(p) }
        if( shown )
            result.warnings << "Untagged tasks of ${shown.join(', ')} are matched by submission index, which can differ between runs; set 'tag' on these processes for reliable matching.".toString()

        result.warnings.each { String w -> log.warn "nf-diff: ${w}" }
    }

    private List<TaskDiff> compareTasks(RunSnapshot a, RunSnapshot b) {
        final mapA = a.tasksByKey()
        final mapB = b.tasksByKey()

        // preserve A order first, then B-only tasks
        final keys = new LinkedHashSet<String>()
        keys.addAll(mapA.keySet())
        keys.addAll(mapB.keySet())

        return keys.collect { String key ->
            final ta = mapA.get(key)
            final tb = mapB.get(key)
            if( ta != null && tb == null )
                return new TaskDiff(key: key, kind: Kind.REMOVED, a: ta)
            if( ta == null && tb != null )
                return new TaskDiff(key: key, kind: Kind.ADDED, b: tb)

            final fieldDiffs = compareTaskFields(ta, tb)
            final changed = fieldDiffs.any { it.isHighlighted(showObvious) }
            return new TaskDiff(
                    key: key,
                    kind: changed ? Kind.CHANGED : Kind.UNCHANGED,
                    a: ta, b: tb,
                    fieldDiffs: fieldDiffs )
        }
    }

    private List<FieldDiff> compareTaskFields(TaskInfo a, TaskInfo b) {
        return TASK_FIELDS.collect { String f ->
            field(f, a.display.get(f), b.display.get(f), OBVIOUS_TASK_FIELDS.contains(f))
        }
    }

    private static FieldDiff field(String name, String va, String vb, boolean obvious = false) {
        return new FieldDiff(field: name, valueA: va, valueB: vb, obvious: obvious)
    }
}
