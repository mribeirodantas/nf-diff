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

import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

import groovy.json.JsonSlurper
import groovy.transform.CompileStatic
import groovy.transform.PackageScope
import groovy.util.logging.Slf4j
import io.seqera.nf.diff.DiffResult.DagEdge

/**
 * Reads Nextflow's data-lineage store (the {@code .lineage/} directory produced
 * when {@code lineage.enabled = true}, Nextflow 25.04+) and reconstructs a
 * run's process&#8594;process wiring from the <em>authoritative</em> provenance
 * Nextflow records, rather than inferring it from work-dir input symlinks.
 *
 * <p>Nextflow writes one JSON record per lineage entity under the store, keyed
 * by its lineage id (LID). Each record is a {@code lineage/v1beta1} envelope
 * whose discriminator is {@code kind} and whose payload is nested under
 * {@code spec} (older, pre-{@code v1beta1} stores put the same fields flat at
 * the top level under {@code type} — both shapes are accepted). The record
 * kinds relevant here are:
 * <ul>
 *   <li>{@code WorkflowRun} — one per run, carrying the {@code sessionId};</li>
 *   <li>{@code TaskRun} — one per task, carrying its process {@code name},
 *       {@code sessionId}, and an {@code input} list whose values reference the
 *       upstream outputs it consumed as {@code lid://<taskHash>/...} URIs.</li>
 * </ul>
 * A {@code TaskRun} input that references another {@code TaskRun}'s output
 * (its LID hash) is a producer&#8594;consumer edge — the same edge the
 * {@link DagComparator} symlink heuristic tries to recover, but read straight
 * from what Nextflow persisted, so it needs no work directories and is not
 * best-effort.
 *
 * <p>Records are read directly off disk (each is a {@code .data.json} file under
 * a per-LID directory) rather than through the {@code nf-lineage} module's
 * classes, so this layer imposes no compile-time dependency on that plugin and
 * degrades gracefully if the store is absent or in an unexpected shape — the
 * caller then falls back to the symlink reconstruction.
 *
 * <p>The store is found at the run's {@code lineage.store.location} when it
 * set one, otherwise at the default {@code <launchDir>/.lineage}.
 */
@Slf4j
@CompileStatic
class LineageStore {

    /** Default store directory name, relative to a run's launch directory. */
    static final String DEFAULT_DIR = '.lineage'

    /** The per-LID record filename Nextflow writes inside each entry directory. */
    private static final String RECORD_FILE = '.data.json'

    /** Cap on record files read, so a huge or foreign store can never hang the diff. */
    static final int MAX_RECORDS = 200_000

    /** The cap in force; tests lower it. */
    @PackageScope
    static int maxRecords = MAX_RECORDS

    /**
     * Indexes already built, by store root. Both runs, and both the environment
     * and the wiring lookups, usually read the same store, so it is walked and
     * parsed once per nf-diff invocation.
     */
    private static final Map<Path,Index> INDEXES = Collections.synchronizedMap(new HashMap<Path,Index>())

    private final Path storeRoot

    private LineageStore(Path storeRoot) {
        this.storeRoot = storeRoot
    }

    /** Config key Nextflow reads for a non-default store location. */
    static final String LOCATION_KEY = 'lineage.store.location'

    /** Configured locations already reported missing, so each is warned about once. */
    private static final Set<String> WARNED = Collections.synchronizedSet(new HashSet<String>())

    /**
     * Locate the lineage store for a run launched from {@code launchDir}, or
     * {@code null} when none exists.
     *
     * <p>{@code location} is the run's {@code lineage.store.location}, when it
     * set one. A relative location is resolved against {@code launchDir}, as
     * Nextflow does; an absolute path or a {@code file://} URI is used as is.
     * A remote store ({@code s3://}, {@code gs://}, ...) cannot be read here,
     * so it is reported and skipped. When the configured store is missing or
     * remote, the default {@code <launchDir>/.lineage} is still tried.
     */
    static LineageStore locate(Path launchDir, String location = null) {
        if( launchDir == null && !location )
            return null
        try {
            if( location ) {
                final root = resolveLocation(launchDir, location)
                if( root != null && Files.isDirectory(root) )
                    return new LineageStore(root.toAbsolutePath().normalize())
                if( WARNED.add(location) ) {
                    if( root == null )
                        log.warn "nf-diff: lineage store '${location}' is not on the local filesystem, so nf-diff cannot read it"
                    else
                        log.warn "nf-diff: lineage store configured at '${root}' (${LOCATION_KEY}) was not found"
                }
            }
            if( launchDir == null )
                return null
            final root = launchDir.resolve(DEFAULT_DIR)
            return Files.isDirectory(root) ? new LineageStore(root.toAbsolutePath().normalize()) : null
        }
        catch( Exception e ) {
            log.debug "nf-diff: could not access lineage store under '${launchDir}' (location '${location}'): ${e.message}"
            return null
        }
    }

    /**
     * The local path a {@code lineage.store.location} value points to, resolved
     * against {@code launchDir} when relative, or {@code null} when it is blank
     * or names a remote (non-{@code file}) store.
     */
    static Path resolveLocation(Path launchDir, String location) {
        if( !location?.trim() )
            return null
        final value = location.trim()
        final scheme = value =~ /^([a-zA-Z][a-zA-Z0-9+.-]*):\/\//
        Path path
        if( scheme.find() ) {
            if( scheme.group(1).toLowerCase() != 'file' )
                return null
            path = Paths.get(URI.create(value))
        }
        else
            path = Paths.get(value)
        if( !path.isAbsolute() && launchDir != null )
            path = launchDir.resolve(path)
        return path.toAbsolutePath().normalize()
    }

    /**
     * The {@code lineage.store.location} a run was configured with, read from
     * its resolved Nextflow config (see {@link ConfigLoader#resolveCached}), or
     * {@code null} when it set none or the config cannot be resolved.
     */
    static String configuredLocation(String command, Path launchDir, String revision, Path configFile = null) {
        if( !command )
            return null
        try {
            return ConfigLoader.resolveCached(command, launchDir, revision, configFile).get(LOCATION_KEY) ?: null
        }
        catch( Exception e ) {
            log.debug "nf-diff: could not resolve ${LOCATION_KEY} for '${command}': ${e.message}"
            return null
        }
    }

    /**
     * The subset of a run's Nextflow environment that {@code nf-diff} can
     * recover from the lineage {@code WorkflowRun} record's {@code metadata}.
     * Every field is nullable: it is {@code null} either because the store has
     * no {@code WorkflowRun} for the session, or because that Nextflow build did
     * not populate the field. Note there is deliberately no {@code plugins}
     * field — Nextflow does not persist per-run plugin versions anywhere in the
     * lineage store (nor in the history file or the task cache), so they cannot
     * be compared.
     */
    @CompileStatic
    static class RunEnv {
        String pipeline
        String pipelinePath
        String nextflowVersion
        String nextflowBuild
        String containerEngine
        Boolean waveEnabled
        Boolean fusionEnabled
    }

    /**
     * Read the Nextflow version and runtime environment for the run identified
     * by {@code sessionId} from its {@code WorkflowRun} lineage record's
     * {@code metadata} block. Returns {@code null} when the store holds no
     * {@code WorkflowRun} for that session (so the caller leaves the fields
     * unset and the report simply omits the corresponding rows).
     */
    RunEnv environmentForSession(UUID sessionId, String runName = null) {
        if( sessionId == null )
            return null
        final idx = index()
        if( idx.failed )
            return null
        final session = sessionId.toString()
        // Records lacking a runName match the session only as a fallback.
        Object fallbackMeta = null
        for( WorkflowRunRecord wf : idx.workflowRuns ) {
            if( wf.sessionId != session )
                continue
            if( runName == null || wf.runName == runName )
                return toRunEnv(wf.metadata)
            if( wf.runName == null && fallbackMeta == null )
                fallbackMeta = wf.metadata
        }
        if( fallbackMeta != null )
            return toRunEnv(fallbackMeta)
        log.debug "nf-diff: lineage store under '${storeRoot}' has no WorkflowRun record for session ${session}"
        return null
    }

    /**
     * True when the store holds more than {@link #MAX_RECORDS} records, so only
     * the first ones were read and the wiring and environment of a run may be
     * incomplete or missing.
     */
    boolean isTruncated() {
        return index().truncated
    }

    /** Build a {@link RunEnv} from a {@code WorkflowRun.metadata} map, tolerating missing sub-objects. */
    private static RunEnv toRunEnv(Object metadata) {
        final meta = metadata instanceof Map ? (Map) metadata : null
        if( meta == null )
            return null
        final nf = meta.get('nextflow') instanceof Map ? (Map) meta.get('nextflow') : null
        final wave = meta.get('wave') instanceof Map ? (Map) meta.get('wave') : null
        final fusion = meta.get('fusion') instanceof Map ? (Map) meta.get('fusion') : null
        // Prefer the git repository (e.g. nf-core/rnaseq) as the pipeline name;
        // fall back to projectName, which for a local run is the script name
        // (e.g. main.nf) — the same label Nextflow itself reports.
        final pipeline = asText(meta.get('repository')) ?: asText(meta.get('projectName'))
        return new RunEnv(
                pipeline        : pipeline,
                pipelinePath    : asText(meta.get('scriptFile')),
                nextflowVersion : nf != null ? asText(nf.get('version')) : null,
                nextflowBuild   : nf != null ? asText(nf.get('build')) : null,
                containerEngine : asText(meta.get('containerEngine')),
                waveEnabled     : wave != null ? asBool(wave.get('enabled')) : null,
                fusionEnabled   : fusion != null ? asBool(fusion.get('enabled')) : null )
    }

    /** Coerce a lineage JSON value to a Boolean, or null when absent/unrecognised. */
    private static Boolean asBool(Object value) {
        if( value instanceof Boolean )
            return (Boolean) value
        if( value instanceof CharSequence )
            return Boolean.valueOf(value.toString())
        return null
    }

    /**
     * Reconstruct the process&#8594;process edges for the run identified by
     * {@code sessionId}. Returns {@code null} when the store holds no records
     * for that session (so the caller can fall back), or an edge set (possibly
     * empty — a linear single-task run legitimately has no edges) when it does.
     */
    Set<DagEdge> edgesForSession(UUID sessionId, String runName = null) {
        if( sessionId == null )
            return null
        final idx = index()
        if( idx.failed )
            return null

        final session = sessionId.toString()
        // LID hashes of the WorkflowRun(s) named runName; null = no scoping.
        Set<String> runLids = null
        if( runName != null ) {
            runLids = new HashSet<String>()
            for( WorkflowRunRecord wf : idx.workflowRuns )
                if( wf.sessionId == session && wf.runName == runName && wf.lid != null )
                    runLids << wf.lid
        }

        // Pass 1: this run's tasks, by LID hash -> process.
        final taskHashToProcess = new HashMap<String,String>()
        final tasks = new ArrayList<TaskRunRecord>()
        for( TaskRunRecord t : idx.taskRuns ) {
            if( t.sessionId != session )
                continue
            if( runLids && t.owner != null && !runLids.contains(t.owner) )
                continue
            taskHashToProcess.put(t.lid, t.process)
            tasks << t
        }
        if( tasks.isEmpty() ) {
            log.debug "nf-diff: lineage store under '${storeRoot}' has no TaskRun records for session ${session}"
            return null
        }

        // Pass 2: resolve each task's input LIDs back to the producing task's
        // process, and record a producer -> consumer edge.
        final edges = new LinkedHashSet<DagEdge>()
        for( TaskRunRecord t : tasks ) {
            for( String producerHash : t.inputs ) {
                final producer = taskHashToProcess.get(producerHash)
                if( producer != null )
                    edges << new DagEdge(from: producer, to: t.process)
            }
        }
        return edges
    }

    /** What the index keeps of a {@code WorkflowRun} record. */
    @CompileStatic
    private static class WorkflowRunRecord {
        String lid
        String sessionId
        String runName
        Object metadata
    }

    /** What the index keeps of a {@code TaskRun} record. */
    @CompileStatic
    private static class TaskRunRecord {
        String lid
        String sessionId
        /** LID hash of the WorkflowRun that owns the task, when recorded. */
        String owner
        String process
        Set<String> inputs
    }

    /** The store's WorkflowRun and TaskRun records, read in one walk. */
    @CompileStatic
    private static class Index {
        final List<WorkflowRunRecord> workflowRuns = new ArrayList<>()
        final List<TaskRunRecord> taskRuns = new ArrayList<>()
        boolean truncated
        boolean failed
    }

    /** Forget every built index. For tests that change a store after reading it. */
    @PackageScope
    static void clearIndexCache() {
        INDEXES.clear()
    }

    private Index index() {
        synchronized( INDEXES ) {
            Index idx = INDEXES.get(storeRoot)
            if( idx == null ) {
                idx = buildIndex()
                INDEXES.put(storeRoot, idx)
            }
            return idx
        }
    }

    private Index buildIndex() {
        final idx = new Index()
        final slurper = new JsonSlurper()
        final cap = maxRecords
        int scanned = 0
        try {
            Files.walkFileTree(storeRoot, new SimpleFileVisitor<Path>() {
                @Override
                FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if( file.getFileName()?.toString() != RECORD_FILE )
                        return FileVisitResult.CONTINUE
                    if( ++scanned > cap ) {
                        idx.truncated = true
                        return FileVisitResult.TERMINATE
                    }
                    addRecord(idx, file, parse(slurper, file))
                    return FileVisitResult.CONTINUE
                }

                @Override
                FileVisitResult visitFileFailed(Path file, IOException exc) {
                    log.debug "nf-diff: could not read lineage record '${file}': ${exc.message}"
                    return FileVisitResult.CONTINUE
                }
            })
        }
        catch( Exception e ) {
            log.warn "nf-diff: failed to read lineage store under '${storeRoot}': ${e.message}"
            idx.failed = true
            return idx
        }
        if( idx.truncated )
            log.warn "nf-diff: lineage store under '${storeRoot}' has more than ${cap} records; read only the first ${cap}"
        return idx
    }

    private void addRecord(Index idx, Path file, Map<String,Object> record) {
        if( record == null )
            return
        final kind = kindOf(record)
        if( kind == 'WorkflowRun' ) {
            final spec = specOf(record)
            idx.workflowRuns << new WorkflowRunRecord(
                    lid: lidHash(file),
                    sessionId: asText(spec.get('sessionId')),
                    runName: asText(spec.get('runName')),
                    metadata: spec.get('metadata'))
        }
        else if( kind == 'TaskRun' ) {
            final spec = specOf(record)
            final hash = lidHash(file)
            final process = processName(asText(spec.get('name')))
            if( hash == null || process == null )
                return
            idx.taskRuns << new TaskRunRecord(
                    lid: hash,
                    sessionId: asText(spec.get('sessionId')),
                    owner: lidHashOf(asText(spec.get('workflowRun'))),
                    process: process,
                    inputs: inputLidHashes(spec.get('input')))
        }
    }

    /**
     * Extract every {@code lid://<hash>[/...]} reference reachable from a
     * {@code TaskRun.input} value (a list of inputs, each with a nested
     * {@code value} that may be a string, a list, or a map), returning the
     * leading LID hash of each. Only the first path segment is kept, since that
     * is the producing task's (or workflow run's) LID.
     */
    private static Set<String> inputLidHashes(Object input) {
        final hashes = new LinkedHashSet<String>()
        collectLidHashes(input, hashes)
        return hashes
    }

    private static void collectLidHashes(Object node, Set<String> acc) {
        if( node == null )
            return
        if( node instanceof CharSequence ) {
            final h = lidHashOf(node.toString())
            if( h != null )
                acc << h
            return
        }
        if( node instanceof Map ) {
            ((Map) node).values().each { Object v -> collectLidHashes(v, acc) }
            return
        }
        if( node instanceof Iterable ) {
            ((Iterable) node).each { Object v -> collectLidHashes(v, acc) }
        }
    }

    /** {@code lid://abc123/foo/bar} -> {@code abc123}; non-LID strings -> null. */
    private static String lidHashOf(String value) {
        if( value == null || !value.startsWith('lid://') )
            return null
        final rest = value.substring('lid://'.length())
        if( !rest )
            return null
        final slash = rest.indexOf('/')
        return slash >= 0 ? rest.substring(0, slash) : rest
    }

    /**
     * The LID hash of a record file is the name of the entry directory that
     * contains its {@code .data.json}. For a {@code TaskRun} this is the single
     * hash segment (a nested output subpath would belong to a FileOutput, not a
     * TaskRun, so this is safe here).
     */
    private String lidHash(Path recordFile) {
        final parent = recordFile.getParent()
        return parent != null ? parent.getFileName()?.toString() : null
    }

    /**
     * Derive the process name from a task's lineage {@code name}, dropping the
     * trailing task-index/tag (e.g. {@code "ALIGN:BWA (sample1)"} -> {@code
     * "ALIGN:BWA"}) so it matches the process-level edges the rest of nf-diff
     * compares.
     */
    private static String processName(String taskName) {
        if( !taskName )
            return null
        final trimmed = taskName.replaceFirst(/\s*\(.*\)\s*$/, '').trim()
        return trimmed ?: taskName.trim()
    }

    @SuppressWarnings('unchecked')
    private static Map<String,Object> parse(JsonSlurper slurper, Path file) {
        try {
            final parsed = slurper.parse(file.toFile())
            return parsed instanceof Map ? (Map<String,Object>) parsed : null
        }
        catch( Exception e ) {
            log.debug "nf-diff: skipping unparseable lineage record '${file}': ${e.message}"
            return null
        }
    }

    private static String asText(Object value) {
        return value != null ? value.toString() : null
    }

    /**
     * The record's discriminator. Nextflow's {@code lineage/v1beta1} envelope
     * names it {@code kind} and nests the payload under {@code spec}; the
     * pre-{@code v1beta1} flat records used {@code type} at the top level. We
     * accept either so a store from either era reconstructs.
     */
    private static String kindOf(Map<String,Object> record) {
        final kind = record.get('kind')
        return kind != null ? kind.toString() : asText(record.get('type'))
    }

    /**
     * The record's payload map: the {@code spec} sub-object for a
     * {@code v1beta1} envelope, or the record itself for a legacy flat record
     * (where {@code sessionId}/{@code name}/{@code input} live at the top level).
     */
    @SuppressWarnings('unchecked')
    private static Map<String,Object> specOf(Map<String,Object> record) {
        final spec = record.get('spec')
        return spec instanceof Map ? (Map<String,Object>) spec : record
    }
}
