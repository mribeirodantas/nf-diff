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
import java.nio.file.Paths

import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j

/**
 * Parses arguments for the `diff` verb and orchestrates loading, comparing and
 * rendering. Argument parsing and validation live here so the plugin entry
 * point ({@link DiffPlugin}) stays a thin dispatcher.
 */
@Slf4j
@CompileStatic
class DiffCommand {

    /** Thrown for bad/missing arguments; the caller prints {@link #usage()}. */
    static class UsageException extends RuntimeException {
        UsageException(String message) { super(message) }
    }

    /**
     * Thrown when the user explicitly asked for help ({@code -h}/{@code --help}).
     * Not an error: the caller prints {@link #usage()} to stdout and exits 0.
     */
    static class HelpRequested extends RuntimeException {
        HelpRequested() { super('help requested') }
    }

    String runA
    String runB
    Path outputFile = Paths.get('nf-diff-report.html')
    /** Whether {@link #outputFile} was set explicitly (vs. the format default). */
    private boolean outputExplicit = false
    /**
     * Extra reports written from the same comparison, by format
     * ({@code --output-html}, {@code --output-json}, {@code --output-md}), so a
     * caller that needs several formats runs the diff once.
     */
    Map<String,Path> extraOutputs = new LinkedHashMap<String,Path>()
    Path baseDir = Paths.get('.')
    /**
     * Optional per-run project directory for run A. When null, run A is loaded
     * from (and its config/params resolved against) {@link #baseDir}. Set via
     * {@code --dir-a} to compare a run from one checkout/project against a run
     * from another.
     */
    Path baseDirA = null
    /** Optional per-run project directory for run B; falls back to {@link #baseDir}. */
    Path baseDirB = null
    /**
     * Lineage store for both runs ({@code --lineage-dir}). Takes precedence
     * over the run's {@code lineage.store.location} and the default
     * {@code .lineage}. Null = find the store from the run's config.
     */
    Path lineageDir = null
    /** Lineage store for run A only; falls back to {@link #lineageDir}. */
    Path lineageDirA = null
    /** Lineage store for run B only; falls back to {@link #lineageDir}. */
    Path lineageDirB = null
    /**
     * Nextflow cache folder ({@code --cache-dir}), holding {@code history} and
     * {@code cache/}. Null = {@code NXF_CACHE_DIR}, else {@code <dir>/.nextflow}.
     */
    Path cacheDir = null
    /** Cache folder for run A only; falls back to {@link #cacheDir}. */
    Path cacheDirA = null
    /** Cache folder for run B only; falls back to {@link #cacheDir}. */
    Path cacheDirB = null
    /** Config file used in place of each run's {@code nextflow.config} ({@code --config}). */
    Path configFile = null
    /** Replacement config for run A only; falls back to {@link #configFile}. */
    Path configFileA = null
    /** Replacement config for run B only; falls back to {@link #configFile}. */
    Path configFileB = null
    /**
     * Nextflow log file to read each run's version from ({@code --log}). Null =
     * the run's {@code -log}, else {@code NXF_LOG_FILE}, else {@code <dir>/.nextflow.log}.
     */
    Path logFile = null
    /** Log file for run A only; falls back to {@link #logFile}. */
    Path logFileA = null
    /** Log file for run B only; falls back to {@link #logFile}. */
    Path logFileB = null
    /** Include fields that always differ between runs (run name, work dir, timing, resources). */
    boolean verbose = false
    /** Report format: {@code html} (default), {@code json} or {@code md}. */
    String format = 'html'
    String section = null
    Path versionsFileA = null
    Path versionsFileB = null
    boolean diffVersions = false
    /** When true, return a non-zero exit code if the runs are not identical. */
    boolean failOnChange = false
    /**
     * When true, print only the human-readable summary block and skip rendering
     * and writing the full report. Useful in CI logs where the full HTML/MD/JSON
     * is noise but the "N changed, …" line is the signal. The summary is
     * computed regardless, so this only suppresses the report body; exit-code
     * behaviour (including {@code --fail-on-change}) is unaffected.
     */
    boolean summaryOnly = false
    /** When true, compare runs from history rather than explicit run identifiers. */
    boolean last = false
    /**
     * How many runs back from the latest to use as run A (the older side) when
     * {@link #last} is set. {@code 1} (the bare {@code --last}) compares the two
     * most recent runs; a single {@code --last=N} compares the run N positions
     * before the latest against the latest ({@link #lastBackB} stays {@code 0}).
     */
    int lastBack = 1

    /**
     * How many runs back from the latest to use as run B (the newer side) when
     * {@link #last} is set. Defaults to {@code 0} (the latest run). Set only by
     * the explicit two-offset form {@code --last=A:B}, which lets callers name
     * an adjacent (or any) pair — e.g. {@code --last=2:1} compares the run two
     * back against the run one back — instead of always diffing against the
     * latest and silently skipping the runs in between.
     */
    int lastBackB = 0
    /** Process-name globs to include; empty means include everything. */
    List<String> onlyGlobs = []
    /** Process-name globs to exclude; applied after {@link #onlyGlobs}. */
    List<String> excludeGlobs = []
    /** Percentage change beyond which a task metric is flagged as a regression. */
    double perfThreshold = RunComparator.DEFAULT_PERF_THRESHOLD

    /** When true, compare the output files each matched task wrote to its work dir. */
    boolean diffOutputs = false

    /**
     * Maximum file size (bytes) to hash when comparing same-size outputs; 0
     * (the default) means no limit. Only used when {@link #diffOutputs} is set.
     */
    long outputsMaxBytes = 0L

    /**
     * Maximum leading lines kept per side when line-diffing a changed text
     * output file under {@link #diffOutputs}. Defaults to
     * {@link OutputComparator#DEFAULT_MAX_LINES}.
     */
    int outputsMaxLines = OutputComparator.DEFAULT_MAX_LINES

    /** File patterns left out of the outputs and published comparisons ({@code --outputs-ignore}). */
    List<String> outputsIgnore = []

    /** Tolerance for numbers in text files ({@code --numeric-tolerance}); 0 compares exactly. */
    double numericTolerance = 0.0d

    /** When true, compare the standard log files each matched task wrote. */
    boolean diffLogs = false

    /**
     * When true, reconstruct each run's process&#8594;process wiring from its
     * task work-dir input symlinks and diff the two. Like {@link #diffOutputs}
     * and {@link #diffLogs}, this needs the work directories to still exist
     * locally.
     */
    boolean diffDag = false

    /**
     * When true, compare the input files staged into each matched task's work
     * directory. Like {@link #diffOutputs}, needs the work directories locally.
     */
    boolean diffInputs = false

    /**
     * When true (the default), pair a process found only in run A with one found
     * only in run B as a rename when they did the same work. {@code
     * --detect-renames=false} reports them as removed and added instead.
     */
    boolean detectRenames = true

    /**
     * Maximum tail lines kept per log file when {@link #diffLogs} is set.
     * Defaults to {@link LogComparator#DEFAULT_MAX_LINES}.
     */
    int logsMaxLines = LogComparator.DEFAULT_MAX_LINES

    /**
     * Run A's published output directory (its {@code outdir} / {@code publishDir}
     * tree). When both this and {@link #publishedDirB} are set, the published-
     * outputs layer compares the two trees. Unlike {@link #diffOutputs}, this
     * reads the durable published results rather than the work directories, so
     * it works after the work dirs are gone or lived on remote storage.
     */
    Path publishedDirA = null

    /** Run B's published output directory; pairs with {@link #publishedDirA}. */
    Path publishedDirB = null

    /**
     * Directory of the central run archive to consult when a run identifier is
     * not found in the local {@code .nextflow} history/cache. Used to compare
     * runs whose project folder was deleted after they were archived (via
     * {@code diff.archive.enabled}). When null, {@link ArchiveStore}'s default
     * location ({@code $NXF_HOME/nf-diff/archive}, or {@code NXF_DIFF_ARCHIVE_DIR})
     * is used, matching where the observer writes.
     */
    Path archiveDir = null

    /** Exit code returned when {@link #failOnChange} is set and runs differ. */
    static final int EXIT_CHANGED = 3

    int run(List<String> args) {
        parse(args)

        // Effective per-run project directories: each defaults to the shared
        // --dir, but --dir-a/--dir-b can point the two runs at different
        // checkouts (compare "same pipeline, two projects").
        final dirA = baseDirA ?: baseDir
        final dirB = baseDirB ?: baseDir
        final crossProject = dirA.toAbsolutePath().normalize() != dirB.toAbsolutePath().normalize()

        final cacheA = cacheDirA ?: cacheDir
        final cacheB = cacheDirB ?: cacheDir

        if( last ) {
            if( crossProject )
                throw new UsageException('--last compares two runs from a single history, so it cannot be ' +
                        'combined with differing --dir-a/--dir-b; pass explicit run identifiers instead')
            if( cacheA?.toAbsolutePath()?.normalize() != cacheB?.toAbsolutePath()?.normalize() )
                throw new UsageException('--last compares two runs from a single history, so it cannot be ' +
                        'combined with differing --cache-dir-a/--cache-dir-b; pass explicit run identifiers instead')
            final names = new RunLoader(dirA).withCacheDir(cacheA).lastPair(lastBack, lastBackB)
            runA = names[0]
            runB = names[1]
            // Spell out the offsets so the selection is unmistakable: run A is
            // `lastBack` runs back, run B is `lastBackB` back (0 = latest).
            log.info "nf-diff: --last selected A='${runA}' (${lastBack} run(s) before latest) " +
                    "and B='${runB}' (${lastBackB == 0 ? 'latest' : "${lastBackB} run(s) before latest"})"
        }

        log.info "nf-diff: comparing runs '${runA}' and '${runB}'"
        log.debug "nf-diff: run A directory = ${dirA.toAbsolutePath()}"
        log.debug "nf-diff: run B directory = ${dirB.toAbsolutePath()}"
        log.debug "nf-diff: report output  = ${outputFile.toAbsolutePath()}"

        // Resolve the archive location once (flag > NXF_DIFF_ARCHIVE_DIR > default)
        // so the reader consults the same store the observer writes to.
        final resolvedArchive = ArchiveStore.resolveDir(archiveDir?.toString())
        final snapA = new RunLoader(dirA).withArchiveDir(resolvedArchive).withCacheDir(cacheA)
                .withConfigFile(configFileA ?: configFile).withLogFile(logFileA ?: logFile)
                .withLineageDir(lineageDirA ?: lineageDir).load(runA)
        final snapB = new RunLoader(dirB).withArchiveDir(resolvedArchive).withCacheDir(cacheB)
                .withConfigFile(configFileB ?: configFile).withLogFile(logFileB ?: logFile)
                .withLineageDir(lineageDirB ?: lineageDir).load(runB)

        final filter = ProcessFilter.of(onlyGlobs, excludeGlobs)
        // Set each knob by name (property assignment compiles cleanly under
        // @CompileStatic) so the comparator can never be handed a transposed
        // pair of same-typed arguments.
        final opts = new CompareOptions()
        opts.showObvious = verbose
        opts.filter = filter
        opts.baseDir = baseDir
        opts.baseDirA = dirA
        opts.baseDirB = dirB
        opts.configFileA = configFileA ?: configFile
        opts.configFileB = configFileB ?: configFile
        opts.perfThreshold = perfThreshold
        opts.diffOutputs = diffOutputs
        opts.outputsMaxBytes = outputsMaxBytes
        opts.outputsMaxLines = outputsMaxLines
        opts.outputsIgnore = outputsIgnore
        opts.numericTolerance = numericTolerance
        opts.diffLogs = diffLogs
        opts.logsMaxLines = logsMaxLines
        opts.diffDag = diffDag
        opts.diffInputs = diffInputs
        opts.detectRenames = detectRenames
        opts.diffPublished = diffPublished()
        opts.publishedDirA = publishedDirA
        opts.publishedDirB = publishedDirB
        final diff = new RunComparator(opts).compare(snapA, snapB)

        // --summary-only suppresses the report body entirely, so there is no
        // point rendering it; the summary is computed either way.
        final aliases = new HashMap<String,String>()
        if( diffVersions ) {
            diff.processes.each { DiffResult.ProcessDiff process ->
                if( process.renamedFrom )
                    aliases.put(process.renamedFrom, process.process)
            }
            final versionsA = ReportedVersions.read(snapA, versionsFileA, filter.withAliases(aliases))
            final versionsB = ReportedVersions.read(snapB, versionsFileB, filter)
            protectVersionInputs(versionsA.inputFiles + versionsB.inputFiles)
            diff.reportedVersions = ReportedVersionComparison.compare(versionsA, versionsB, aliases, filter)
        }
        final content = summaryOnly ? null : (section == 'software'
                ? new MarkdownReportRenderer().renderSoftwareChangelog(diff)
                : renderContent(diff, format))

        // Extra formats from the same comparison (--output-html and friends).
        // Written even with --summary-only, since they were asked for by name.
        final extraLines = new StringBuilder()
        extraOutputs.each { String fmt, Path file ->
            final dest = file.toAbsolutePath()
            if( dest.parent != null )
                java.nio.file.Files.createDirectories(dest.parent)
            java.nio.file.Files.write(dest, renderContent(diff, fmt).getBytes('UTF-8'))
            extraLines << "\n  Also  : ${dest} (${fmt})"
        }

        // When writing to stdout ("-"), the report is the only thing on stdout
        // so it can be piped (e.g. `--format=json --output=- | jq`). The human
        // summary then goes to stderr to keep the piped stream clean.
        final destination = toStdout() ? '<stdout>' : outputFile.toAbsolutePath().toString()
        final reportLine = summaryOnly
                ? '  Report: (suppressed by --summary-only)'
                : "  Report: ${destination} (${format})"
        final versions = diff.reportedVersions
        final versionsLine = versions == null ? '' :
                "\n  Versions: ${versions.changedCount()} changed${!versions.runA.complete || !versions.runB.complete ? ' (incomplete)' : ''}"
        final summary = """\
nf-diff: comparison complete
  Run A : ${snapA.label()}  (${snapA.tasks.size()} tasks)
  Run B : ${snapB.label()}  (${snapB.tasks.size()} tasks)
  Diff  : ${diff.tasksChanged} changed, ${diff.tasksAdded} only-in-B, ${diff.tasksRemoved} only-in-A, ${diff.tasksUnchanged} unchanged${versionsLine}
  Mode  : ${verbose ? 'verbose (all fields, including always-changing ones)' : 'meaningful changes only (use --verbose for all fields)'}
${reportLine}${extraLines}"""

        if( summaryOnly ) {
            // No report body is produced; the summary is the whole output and
            // goes to stdout regardless of --output.
            System.out.println(summary)
        }
        else if( toStdout() ) {
            System.out.print(content)
            System.out.flush()
            System.err.println(summary)
        }
        else {
            final out = outputFile.toAbsolutePath()
            if( out.parent != null )
                java.nio.file.Files.createDirectories(out.parent)
            java.nio.file.Files.write(out, content.getBytes('UTF-8'))
            System.out.println(summary)
        }

        if( failOnChange && !diff.identical ) {
            log.debug "nf-diff: runs differ and --fail-on-change is set; exiting ${EXIT_CHANGED}"
            return EXIT_CHANGED
        }
        return 0
    }

    /** Render the diff into {@code fmt} ({@code html}, {@code json} or {@code md}). */
    private static String renderContent(DiffResult diff, String fmt) {
        switch( fmt ) {
            case 'json':
                return new JsonReportRenderer().render(diff)
            case 'md':
                return new MarkdownReportRenderer().render(diff)
            default:
                return new HtmlReportRenderer().render(diff)
        }
    }

    /** True when the report should be written to stdout ({@code --output=-}). */
    protected boolean toStdout() {
        return outputFile.toString() == '-'
    }

    private void protectVersionInputs(Collection<Path> inputs) {
        final outputs = new LinkedHashMap<Path,String>()
        if( !summaryOnly && !toStdout() )
            outputs.put(outputFile.toAbsolutePath().normalize(), '--output')
        extraOutputs.each { String fmt, Path path ->
            outputs.put(path.toAbsolutePath().normalize(), "--output-${fmt}".toString())
        }
        inputs.each { Path inputFile ->
            final input = inputFile.toAbsolutePath().normalize()
            outputs.each { Path path, String flag ->
                if( path == input || (java.nio.file.Files.exists(path) && java.nio.file.Files.exists(input) &&
                        java.nio.file.Files.isSameFile(path, input)) )
                    throw new UsageException("${flag} would overwrite reported versions file '${inputFile}'")
            }
        }
    }

    /**
     * True when the published-outputs layer should run — i.e. both runs'
     * published directories were supplied. {@link #parse} already rejects the
     * one-sided case, so by the time this is read either both or neither is set.
     */
    protected boolean diffPublished() {
        return publishedDirA != null && publishedDirB != null
    }

    /**
     * Parse positional run identifiers and options.
     * Positional: &lt;runA&gt; &lt;runB&gt;
     * Options: -o/--output &lt;file&gt;, -d/--dir &lt;dir&gt;, -h/--help
     */
    protected void parse(List<String> args) {
        // An explicit help request is not an error (stdout, exit 0); running the
        // verb with no arguments at all still is (stderr, exit 2).
        if( args && (args.contains('-h') || args.contains('--help')) )
            throw new HelpRequested()
        if( !args )
            throw new UsageException('no arguments given: expected two run identifiers, or --last')

        final positional = new ArrayList<String>()
        // The cursor owns position tracking, inline `--key=value` splitting, and
        // value/bool/numeric extraction, so each option case is a single
        // assignment instead of the old parse + range-check + `if( inlineVal ==
        // null ) i++` boilerplate. Nextflow's `plugin` launcher forwards
        // `--key=value` reliably but rewrites bare flags to `--flag true` and
        // `--key=value` to `--key value`, so the cursor honours both forms.
        final cur = new ArgCursor(args)
        while( cur.hasNext() ) {
            final arg = cur.next()
            switch( cur.key ) {
                case '-o':
                case '--output':
                    outputFile = Paths.get(cur.requireValue())
                    outputExplicit = true
                    break
                case '--output-html':
                    extraOutputs.put('html', Paths.get(cur.requireValue()))
                    break
                case '--output-json':
                    extraOutputs.put('json', Paths.get(cur.requireValue()))
                    break
                case '--output-md':
                    extraOutputs.put('md', Paths.get(cur.requireValue()))
                    break
                case '-f':
                case '--format':
                    format = cur.requireValue()
                    break
                case '--section':
                    section = cur.requireValue()
                    break
                case '--versions-a':
                    versionsFileA = Paths.get(cur.requireValue())
                    break
                case '--versions-b':
                    versionsFileB = Paths.get(cur.requireValue())
                    break
                case '--diff-versions':
                    diffVersions = cur.boolValue()
                    break
                case '--fail-on-change':
                    failOnChange = cur.boolValue()
                    break
                case '-l':
                case '--last':
                    last = true
                    // Bare `--last` arrives as `--last true`; `--last=N` arrives
                    // space-separated as `--last N`. So resolve the value from
                    // the inline form OR the following token.
                    String lastVal = cur.inlineVal
                    if( lastVal == null ) {
                        final nxt = cur.peek()
                        if( nxt == 'true' || nxt == 'false' ) {
                            // Injected boolean for the bare flag; not a value.
                            last = Boolean.parseBoolean(nxt)
                            cur.consumePeeked()
                        }
                        // A single offset (`--last N`) or the explicit two-offset
                        // pair (`--last A:B`); anything else is not a --last value.
                        else if( nxt != null && nxt ==~ /\d+(:\d+)?/ ) {
                            lastVal = nxt
                            cur.consumePeeked()
                        }
                    }
                    if( lastVal != null )
                        parseLastValue(lastVal)
                    break
                case '--only':
                    onlyGlobs.addAll(splitGlobs(cur.requireValue()))
                    break
                case '--exclude':
                    excludeGlobs.addAll(splitGlobs(cur.requireValue()))
                    break
                case '--perf-threshold':
                    perfThreshold = cur.doubleValue(0.0d, 'a number (percent)')
                    break
                case '--diff-outputs':
                    diffOutputs = cur.boolValue()
                    break
                case '--outputs-max-bytes':
                    outputsMaxBytes = cur.longValue(0L, 'an integer number of bytes')
                    break
                case '--outputs-max-lines':
                    outputsMaxLines = cur.intValue(1, 'an integer')
                    break
                case '--outputs-ignore':
                    outputsIgnore.addAll(splitGlobs(cur.requireValue()))
                    break
                case '--numeric-tolerance':
                    numericTolerance = cur.doubleValue(0.0d, 'a number (e.g. 1e-6)')
                    break
                case '--diff-logs':
                    diffLogs = cur.boolValue()
                    break
                case '--diff-dag':
                    diffDag = cur.boolValue()
                    break
                case '--diff-inputs':
                    diffInputs = cur.boolValue()
                    break
                case '--detect-renames':
                    detectRenames = cur.boolValue()
                    break
                case '--diff-all':
                    // Convenience: the opt-in work-dir layers share the
                    // same precondition (work dirs must still exist) and are
                    // commonly wanted together. Only enables — never force
                    // false — so a later explicit --diff-<layer>=false can still
                    // switch an individual layer back off.
                    if( cur.boolValue() ) {
                        diffOutputs = true
                        diffLogs = true
                        diffDag = true
                        diffInputs = true
                    }
                    break
                case '--logs-max-lines':
                    logsMaxLines = cur.intValue(1, 'an integer')
                    break
                case '--published-a':
                    publishedDirA = Paths.get(cur.requireValue())
                    break
                case '--published-b':
                    publishedDirB = Paths.get(cur.requireValue())
                    break
                case '-d':
                case '--dir':
                    baseDir = Paths.get(cur.requireValue())
                    break
                case '--dir-a':
                    baseDirA = Paths.get(cur.requireValue())
                    break
                case '--dir-b':
                    baseDirB = Paths.get(cur.requireValue())
                    break
                case '--archive-dir':
                    archiveDir = Paths.get(cur.requireValue())
                    break
                case '--lineage-dir':
                    lineageDir = Paths.get(cur.requireValue())
                    break
                case '--lineage-dir-a':
                    lineageDirA = Paths.get(cur.requireValue())
                    break
                case '--lineage-dir-b':
                    lineageDirB = Paths.get(cur.requireValue())
                    break
                case '--cache-dir':
                    cacheDir = Paths.get(cur.requireValue())
                    break
                case '--cache-dir-a':
                    cacheDirA = Paths.get(cur.requireValue())
                    break
                case '--cache-dir-b':
                    cacheDirB = Paths.get(cur.requireValue())
                    break
                case '--config':
                    configFile = Paths.get(cur.requireValue())
                    break
                case '--config-a':
                    configFileA = Paths.get(cur.requireValue())
                    break
                case '--config-b':
                    configFileB = Paths.get(cur.requireValue())
                    break
                case '--log':
                    logFile = Paths.get(cur.requireValue())
                    break
                case '--log-a':
                    logFileA = Paths.get(cur.requireValue())
                    break
                case '--log-b':
                    logFileB = Paths.get(cur.requireValue())
                    break
                case '-v':
                case '--verbose':
                case '--all':
                    verbose = cur.boolValue()
                    break
                case '-q':
                case '--quiet':
                case '--summary-only':
                    summaryOnly = cur.boolValue()
                    break
                default:
                    if( arg.startsWith('-') )
                        throw new UsageException("unknown option '${cur.key}'")
                    positional.add(arg)
            }
            cur.advance()
        }

        if( last ) {
            if( positional.size() != 0 )
                throw new UsageException("--last cannot be combined with explicit run identifiers (got ${positional.size()})")
            // runA/runB are resolved from history in run().
        }
        else {
            if( positional.size() != 2 )
                throw new UsageException("expected exactly two run identifiers, got ${positional.size()} (or use --last)")
            runA = positional[0]
            runB = positional[1]
        }

        // The published-outputs layer needs both trees to have anything to
        // compare; a lone --published-a/--published-b is almost certainly a
        // mistake, so fail loudly rather than silently skipping the layer.
        if( (publishedDirA != null) != (publishedDirB != null) ) {
            final given = publishedDirA != null ? '--published-a' : '--published-b'
            final missing = publishedDirA != null ? '--published-b' : '--published-a'
            throw new UsageException("${given} requires ${missing}: both runs' published directories are needed to compare them")
        }

        // A lineage store given explicitly must exist: silently falling back to
        // another store (or to symlink inference) would hide the mistake.
        [['--lineage-dir', lineageDir], ['--lineage-dir-a', lineageDirA], ['--lineage-dir-b', lineageDirB]].each { List it ->
            final dir = (Path) it[1]
            if( dir != null && !java.nio.file.Files.isDirectory(dir) )
                throw new UsageException("${it[0]}: lineage store '${dir.toAbsolutePath().normalize()}' is not a directory")
        }
        [['--cache-dir', cacheDir], ['--cache-dir-a', cacheDirA], ['--cache-dir-b', cacheDirB]].each { List it ->
            final dir = (Path) it[1]
            if( dir != null && !java.nio.file.Files.isDirectory(dir) )
                throw new UsageException("${it[0]}: Nextflow cache folder '${dir.toAbsolutePath().normalize()}' is not a directory")
        }
        [['--config', configFile], ['--config-a', configFileA], ['--config-b', configFileB],
         ['--log', logFile], ['--log-a', logFileA], ['--log-b', logFileB]].each { List it ->
            final file = (Path) it[1]
            if( file != null && !(java.nio.file.Files.isRegularFile(file) && java.nio.file.Files.isReadable(file)) )
                throw new UsageException("${it[0]}: '${file.toAbsolutePath().normalize()}' is not a readable file")
        }

        format = format.toLowerCase()
        if( format == 'markdown' )
            format = 'md'
        if( !FORMAT_EXTENSIONS.containsKey(format) )
            throw new UsageException("unsupported format '${format}' (expected 'html', 'json' or 'md')")
        if( section != null && section != 'software' )
            throw new UsageException("unsupported section '${section}' (expected 'software')")
        if( section == 'software' && format != 'md' )
            throw new UsageException('--section=software requires --format=md')
        if( section == 'software' || versionsFileA != null || versionsFileB != null )
            diffVersions = true
        if( section == 'software' && summaryOnly )
            throw new UsageException('--section=software cannot be combined with --summary-only')

        // When the user did not pick an output path, default the file extension
        // to match the chosen format rather than the .html default.
        if( !outputExplicit )
            outputFile = Paths.get("nf-diff-report.${FORMAT_EXTENSIONS[format]}")

        // Extra outputs are files: not stdout, and never the main report or
        // each other, which would silently overwrite one report with another.
        final seen = new HashMap<Path,String>()
        if( !summaryOnly && !toStdout() )
            seen.put(outputFile.toAbsolutePath().normalize(), '--output')
        extraOutputs.each { String fmt, Path file ->
            final flag = "--output-${fmt}".toString()
            if( file.toString() == '-' )
                throw new UsageException("${flag} cannot write to stdout; use --output=- with --format=${fmt} instead")
            final key = file.toAbsolutePath().normalize()
            final clash = seen.get(key)
            if( clash != null )
                throw new UsageException("${flag} and ${clash} both write to '${file}'")
            seen.put(key, flag)
        }
        [['--versions-a', versionsFileA], ['--versions-b', versionsFileB]].each { List it ->
            final file = (Path) it[1]
            if( file != null ) {
                final input = file.toAbsolutePath().normalize()
                seen.each { Path path, String output ->
                    if( path == input || (java.nio.file.Files.exists(path) && java.nio.file.Files.exists(input) &&
                            java.nio.file.Files.isSameFile(path, input)) )
                        throw new UsageException("${output} would overwrite ${it[0]} '${file}'")
                }
            }
        }
    }

    /** Default output file extension per report format. */
    private static final Map<String,String> FORMAT_EXTENSIONS = [
            html: 'html', json: 'json', md: 'md',
    ]

    /**
     * A cursor over the raw argument list that drives {@link #parse}. Beyond
     * tracking the position it centralises the value extraction each option
     * case used to hand-roll: splitting an inline {@code --key=value}, and —
     * for the space-separated {@code --key value} form — transparently
     * consuming the following token. This removes the repeated
     * {@code if( inlineVal == null ) i++} bookkeeping (and its off-by-one
     * hazard) plus the duplicated parse/range-check blocks from every numeric
     * option, so each option case shrinks to a single assignment.
     *
     * <p>Package-visible (rather than {@code private}) only so {@code
     * ArgCursorTest} can pin its contract directly, independent of the
     * {@link #parse} wiring.
     */
    @CompileStatic
    static class ArgCursor {
        private final List<String> args
        /** Current index into {@link #args}. */
        int i = 0
        /** Option key at the current position, e.g. {@code --format} or {@code -o}. */
        String key
        /** Inline value from a {@code --key=value} token, or {@code null}. */
        String inlineVal

        ArgCursor(List<String> args) { this.args = args }

        /** True while there is an unconsumed token. */
        boolean hasNext() { return i < args.size() }

        /**
         * Load the token at the cursor, splitting a leading {@code --key=value}
         * into {@link #key}/{@link #inlineVal}. A bare value (no leading dash)
         * or a lone {@code -} keeps {@code inlineVal == null}. Returns the raw
         * token so the caller can treat it as a positional argument.
         */
        String next() {
            final arg = args[i]
            final eq = arg.indexOf('=')
            final hasInline = arg.startsWith('-') && eq > 0
            key = hasInline ? arg.substring(0, eq) : arg
            inlineVal = hasInline ? arg.substring(eq + 1) : null
            return arg
        }

        /** Advance past the current token (and any value token it consumed). */
        void advance() { i++ }

        /** The token following the cursor, or {@code null} if there is none. */
        String peek() { return i + 1 < args.size() ? args[i + 1] : null }

        /** Consume the token previously inspected via {@link #peek}. */
        void consumePeeked() { i++ }

        /**
         * The value for an option that requires one: the inline
         * {@code --key=value}, else the following token (which is consumed).
         * Throws {@link UsageException} when neither is present.
         */
        String requireValue() {
            if( inlineVal != null )
                return inlineVal
            if( i + 1 >= args.size() )
                throw new UsageException("missing value for ${key}")
            return args[++i]
        }

        /**
         * Resolve a boolean flag. A bare flag is {@code true}; the Nextflow
         * `plugin` launcher forwards bare flags as {@code --flag true}, so an
         * injected {@code true}/{@code false} in the following token (or the
         * inline {@code --flag=true} form) is honoured and consumed.
         */
        boolean boolValue() {
            if( inlineVal != null )
                return Boolean.parseBoolean(inlineVal)
            if( i + 1 < args.size() && (args[i + 1] == 'true' || args[i + 1] == 'false') )
                return Boolean.parseBoolean(args[++i])
            return true
        }

        /** Parse a required int-valued option, enforcing a {@code >= min} floor. */
        int intValue(int min, String typeDesc) {
            final raw = requireValue()
            int v
            try {
                v = Integer.parseInt(raw)
            }
            catch( NumberFormatException ignored ) {
                throw new UsageException("${key} must be ${typeDesc}, got '${raw}'")
            }
            if( v < min )
                throw new UsageException("${key} must be >= ${min}, got ${v}")
            return v
        }

        /** Parse a required long-valued option, enforcing a {@code >= min} floor. */
        long longValue(long min, String typeDesc) {
            final raw = requireValue()
            long v
            try {
                v = Long.parseLong(raw)
            }
            catch( NumberFormatException ignored ) {
                throw new UsageException("${key} must be ${typeDesc}, got '${raw}'")
            }
            if( v < min )
                throw new UsageException("${key} must be >= ${min}, got ${v}")
            return v
        }

        /** Parse a required double-valued option, enforcing a {@code >= min} floor. */
        double doubleValue(double min, String typeDesc) {
            final raw = requireValue()
            double v
            try {
                v = Double.parseDouble(raw)
            }
            catch( NumberFormatException ignored ) {
                throw new UsageException("${key} must be ${typeDesc}, got '${raw}'")
            }
            if( v < min )
                throw new UsageException("${key} must be >= ${min}, got ${v}")
            return v
        }
    }

    /**
     * Parse the value of {@code --last}. Two forms are accepted:
     * <ul>
     *   <li>a single offset {@code N} (>= 1) — compare the run N positions
     *       before the latest (A) against the latest (B), the historic
     *       behaviour; and</li>
     *   <li>an explicit pair {@code A:B} — compare the run {@code A} positions
     *       before the latest against the run {@code B} positions before the
     *       latest ({@code 0} = latest), requiring {@code A > B >= 0}. This lets
     *       callers name an adjacent pair (e.g. {@code 2:1}) instead of always
     *       diffing against the latest and silently skipping the runs between.</li>
     * </ul>
     */
    private void parseLastValue(String value) {
        if( value.contains(':') ) {
            final parts = value.split(':', -1)
            if( parts.length != 2 )
                throw new UsageException("--last pair must be A:B, got '${value}'")
            def a = 0
            def b = 0
            try {
                a = Integer.parseInt(parts[0])
                b = Integer.parseInt(parts[1])
            }
            catch( NumberFormatException ignored ) {
                throw new UsageException("--last pair offsets must be integers, got '${value}'")
            }
            if( b < 0 )
                throw new UsageException("--last pair offset B must be >= 0, got ${b}")
            if( a <= b )
                throw new UsageException("--last pair must have A > B (A is the older run), got ${a}:${b}")
            lastBack = a
            lastBackB = b
            return
        }
        try {
            lastBack = Integer.parseInt(value)
        }
        catch( NumberFormatException ignored ) {
            throw new UsageException("--last value must be an integer, got '${value}'")
        }
        if( lastBack < 1 )
            throw new UsageException("--last value must be >= 1, got ${lastBack}")
        lastBackB = 0
    }

    /** Split a comma-separated glob list into trimmed, non-empty entries. */
    private static List<String> splitGlobs(String value) {
        return value.split(',').collect { String g -> g.trim() }.findAll { String g -> g }
    }

    static String usage() {
        return '''\
Usage: nextflow plugin nf-diff:diff <runA> <runB> [options]

  Compare two Nextflow runs and render a detailed report of their
  differences: run metadata, parameters & options, resolved configuration,
  process topology, software & versions, per-task detail, failure rollup,
  performance regressions and resource-efficiency. Opt into output-file
  (--diff-outputs), log (--diff-logs) and process-wiring (--diff-dag) layers.

Arguments:
  <runA> <runB>        Run names or session UUIDs from .nextflow/history.
                       Omit both when using --last.

Options:
  -l, --last[=N|A:B]   Compare recent runs from history. Bare --last compares
                       the two most recent runs. --last=N compares the run N
                       positions before the latest (A) against the latest (B) —
                       note this SKIPS the runs in between. Use the explicit
                       --last=A:B form to name an exact pair by their offsets
                       back from the latest (0 = latest, A > B >= 0); e.g.
                       --last=2:1 compares the run two back against the run one
                       back. Cannot be combined with explicit run identifiers.
  --output=<file>      Output report path (default: nf-diff-report.<ext>,
                       where <ext> matches the chosen --format). Use "-" to
                       write the report to stdout (the summary then goes to
                       stderr), e.g. `--format=json --output=- | jq`.
  --output-html=<file>
  --output-json=<file>
  --output-md=<file>   Also write the report in that format to <file>, from the
                       same comparison. Use these instead of running nf-diff
                       twice when you need more than one format, e.g. Markdown
                       for a PR comment plus HTML for an artifact. Written even
                       with --summary-only. Cannot be "-" or the --output path.
  --format=<fmt>       Report format: html (default), json, or md (markdown).
                       JSON is machine-readable for CI/dashboards; Markdown
                       is handy for pull-request comments.
  --section=software   Write a changelog-ready software-only Markdown report.
                       Requires --format=md and compares reported versions.
  --diff-versions      Compare reported task versions in all report formats.
                       Missing data is warned about, not treated as a change.
  --versions-a=<file>
  --versions-b=<file>  Read reported versions for each run from a YAML file
                       instead of discovering versions.yml in task work dirs.
                       Enables --diff-versions. Either may be supplied.
  --only=<globs>       Comma-separated process-name globs; only matching
                       processes/tasks are compared. `*` (spans `:` scopes)
                       and `?` are supported.
  --exclude=<globs>    Comma-separated process-name globs to drop from the
                       comparison; applied after --only.
  --perf-threshold=<n> Percentage change (default: 25) in a task metric
                       (realtime, peak_rss, peak_vmem) beyond which it is
                       flagged in the performance-regressions layer.
  --diff-outputs       Compare the output files each matched task wrote to its
                       work directory (by size, then SHA-256 for same-size
                       files). Changed text files (VCF, CSV, JSON, reports, …)
                       are additionally diffed line by line so you can see what
                       changed, not just that it changed; binary files show a
                       size/hash change only. Needs the tasks' work directories
                       to still exist locally. When enabled, an output-file
                       change counts as a difference for --fail-on-change.
  --outputs-max-bytes=<n>
                       When --diff-outputs is set, skip hashing same-size files
                       larger than <n> bytes (they are reported as content-
                       unverified). Default 0 = no limit (hash any size).
  --outputs-max-lines=<n>
                       When --diff-outputs is set, keep only the first <n> lines
                       of each changed text file before line-diffing it
                       (default: 1000).
  --outputs-ignore=<globs>
                       Comma-separated file patterns left out of --diff-outputs
                       and --published-a/-b, for files expected to differ
                       between runs (e.g. '*.html,versions.yml,pipeline_info/').
                       A pattern without '/' matches a file or folder name
                       anywhere; one with '/' matches the relative path, where
                       '**' spans folders. Skipped files never count toward
                       --fail-on-change; the report says how many were skipped.
                       Repeatable.
  --numeric-tolerance=<x>
                       Treat numbers in changed text files (outputs, published
                       results, inputs) as equal when |a-b| <= x*max(1,|a|,|b|),
                       e.g. 1e-6 for floating-point noise. A file whose lines
                       differ only that way counts as unchanged, and line diffs
                       skip such lines. Numbers inside identifiers (chr1,
                       sample_01) must still match exactly. Default 0 (exact).
  --published-a=<dir>  Compare the two runs' published output directories
  --published-b=<dir>  (their outdir / publishDir trees) instead of — or in
                       addition to — the per-task work-dir outputs. Give both:
                       --published-a is run A's directory, --published-b run B's.
                       Files are matched by their path relative to each root and
                       compared by size, then SHA-256, then a line-level diff for
                       changed text files, exactly like --diff-outputs. Symlinks
                       are followed, so it works whether publishDir used copy or
                       symlink mode. Unlike --diff-outputs, this reads the durable
                       published results, so it still works after the work
                       directories are gone (cleaned up, or on remote storage).
                       When set, a published-file change counts as a difference
                       for --fail-on-change.
  --diff-logs          Compare the standard log files (.command.out/.err/.log)
                       each matched task wrote to its work directory, line by
                       line. Ideal for inspecting why a task's exit code changed.
                       Needs the tasks' work directories to still exist locally.
                       This layer is informational only: it never affects
                       --fail-on-change (the exit-code change already does).
  --logs-max-lines=<n> When --diff-logs is set, keep only the last <n> lines of
                       each log file before diffing (default: 200).
  --diff-dag           Reconstruct each run's process->process wiring from its
                       task work-dir input symlinks and diff the two, so a
                       change like A->C becoming A->B->C is surfaced (the
                       process layer only counts tasks per process). Needs the
                       tasks' work directories to still exist locally. Best
                       effort and informational only: incomplete when work dirs
                       were cleaned up, so it never affects --fail-on-change.
  --diff-inputs        Compare the input files staged into each matched task's
                       work directory (Nextflow's input symlinks, followed to
                       the files they point at): unchanged when both runs used
                       the same file, otherwise by size, SHA-256 and a line
                       diff. Shows whether a changed result came from changed
                       inputs. Needs the work directories locally; a changed
                       input counts as a difference for --fail-on-change.
  --diff-all           Enable all four work-dir layers at once (--diff-outputs,
                       --diff-inputs, --diff-logs, --diff-dag); they share the
                       same precondition (work dirs must still exist). Enables
                       only, so a later --diff-<layer>=false still opts one out.
  --detect-renames=<bool>
                       Pair a process found only in run A with one found only
                       in run B as a rename (e.g. EXAMPLEFOO -> EXAMPLE_FOO)
                       when they did the same work: matching task scripts plus
                       tags, task count, software or a similar name. On by
                       default; set false to report them as removed and added.
  --dir=<dir>          Project directory containing .nextflow/ (default: .).
                       Used for both runs unless overridden per-run below.
  --dir-a=<dir>        Project directory for run A only (its .nextflow/ history,
  --dir-b=<dir>        cache, config and params). Use --dir-a/--dir-b to compare
                       a run from one project/checkout against a run from
                       another ("same pipeline, two directories"). Each falls
                       back to --dir when omitted. Cannot be combined with
                       --last, which needs a single history.
  --archive-dir=<dir>  Directory of the central run archive to consult when a
                       run id is not in the local .nextflow history/cache. Lets
                       you compare runs whose project folder was deleted after
                       they were archived (see diff.archive.enabled). Defaults to
                       $NXF_HOME/nf-diff/archive (or $NXF_DIFF_ARCHIVE_DIR),
                       matching where the archiver writes.
  --cache-dir=<dir>    Nextflow cache folder holding the run history and task
                       cache (normally .nextflow/ in the project directory).
                       Defaults to $NXF_CACHE_DIR, else <dir>/.nextflow. Use it
                       when the folder was moved or copied elsewhere.
  --cache-dir-a=<dir>
  --cache-dir-b=<dir>
                       Cache folder for run A or run B only. Each falls back
                       to --cache-dir. Differing values cannot be combined
                       with --last.
  --config=<file>      Config file to use in place of the project directory's
                       nextflow.config when resolving each run's
                       configuration. The home config, the pipeline's own
                       config and the run's -c files and -profile still apply.
                       Ignored for a run launched with -C.
  --config-a=<file>
  --config-b=<file>
                       Replacement config for run A or run B only. Each falls
                       back to --config.
  --log=<file>         Nextflow log file to read the Nextflow version from,
                       when a run has no lineage store. Its rotated copies
                       (<file>.1, .2, ...) are read too. Defaults to the
                       run's -log, else $NXF_LOG_FILE, else <dir>/.nextflow.log.
  --log-a=<file>
  --log-b=<file>
                       Log file for run A or run B only. Each falls back to
                       --log.
  --lineage-dir=<dir>  Nextflow lineage store (lineage.enabled) to read for
                       both runs. Overrides the run's lineage.store.location,
                       which is otherwise read from its config, falling back
                       to .lineage/ in the project directory. Use it when the
                       store was moved, copied from remote storage, or the
                       config changed since the run. The directory must exist.
  --lineage-dir-a=<dir>
  --lineage-dir-b=<dir>
                       Lineage store for run A or run B only. Each falls back
                       to --lineage-dir when omitted.
  -v, --verbose, --all Also diff fields that always change between runs
                       (run name, session id, launch time, work dir, wall/real
                       time, and resource usage). By default these are shown for
                       context but not flagged as changes.
  --fail-on-change     Exit with a non-zero status (3) when the runs are not
                       identical. Useful for gating CI on unexpected changes.
  -q, --quiet, --summary-only
                       Print only the summary block (the "N changed, …" line);
                       skip rendering and writing the full report. Handy for CI
                       logs where the report body is noise. Exit-code behaviour
                       (including --fail-on-change) is unaffected.
  -h, --help           Show this help

  Use the inline `--output=<file>` form (with `=`). Nextflow's `plugin`
  launcher swallows space-separated flags such as `-o compare.html`
  before they reach the plugin.

Exit codes:
  0  Success: the runs were compared (identical, or differences not gated).
  1  Runtime error (e.g. a run id not found, unreadable history/cache).
  2  Usage error (bad option, wrong number of run identifiers, no arguments).
  3  Runs differ and --fail-on-change was set.

Examples:
  nextflow plugin nf-diff:diff tender_euler happy_curie
  nextflow plugin nf-diff:diff 3a8c1f2e 9f2b7d10 --output=compare.html
  nextflow plugin nf-diff:diff --last
  nextflow plugin nf-diff:diff --last=2
  nextflow plugin nf-diff:diff --last=2:1
  nextflow plugin nf-diff:diff --last --format=json --fail-on-change
  nextflow plugin nf-diff:diff --last --summary-only --fail-on-change
  nextflow plugin nf-diff:diff --last --format=md --output=diff.md
  nextflow plugin nf-diff:diff --last --only='ALIGN:*' --exclude='*:INDEX'
  nextflow plugin nf-diff:diff --last --diff-outputs --fail-on-change
  nextflow plugin nf-diff:diff --last --published-a=runA/results --published-b=runB/results
  nextflow plugin nf-diff:diff --last --diff-logs
  nextflow plugin nf-diff:diff --last --diff-dag
  nextflow plugin nf-diff:diff --last --diff-all --output=compare.html
  nextflow plugin nf-diff:diff runA runB --format=json --output=diff.json
  nextflow plugin nf-diff:diff --last --format=json --output=- | jq .summary

Note:
  Invoke the plugin verb with the BARE id (nf-diff:diff), not a pinned
  version. Nextflow's `plugin` command resolves the plugin instance by
  its bare id, so `nf-diff@<version>:diff` starts the plugin but then
  fails with "Cannot find target plugin: nf-diff@<version>".

  For an unpublished (locally built) plugin, the bare id needs a source
  that advertises its version. Point Nextflow at the local test repo
  produced by `make dev-repo`, then run the verb:

    make dev-repo
    export NXF_PLUGINS_TEST_REPOSITORY="file://$PWD/build/plugin-repo/plugins.json"
    nextflow plugin nf-diff:diff <runA> <runB>

  Once nf-diff is published to the Nextflow plugin registry, the
  NXF_PLUGINS_TEST_REPOSITORY step is no longer needed.
'''
    }
}
