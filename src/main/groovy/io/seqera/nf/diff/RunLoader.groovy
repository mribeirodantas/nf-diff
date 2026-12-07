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

import groovy.transform.CompileStatic
import groovy.util.logging.Slf4j
import nextflow.cache.CacheDB
import nextflow.cache.DefaultCacheStore
import nextflow.exception.AbortOperationException
import nextflow.trace.TraceRecord
import nextflow.util.HistoryFile

/**
 * Loads a {@link RunSnapshot} for a given run identifier by reading the local
 * {@code .nextflow/history} file and the run's LevelDB cache directory
 * ({@code .nextflow/cache/<sessionId>}), reusing Nextflow's own internal APIs.
 */
@Slf4j
@CompileStatic
class RunLoader {

    /** Directory the runs were launched from: config, logs and lineage are found from here. */
    private final Path launchDir

    /**
     * Nextflow's cache folder, holding {@code history} and {@code cache/}:
     * {@code NXF_CACHE_DIR} when set, else {@code <launchDir>/.nextflow}.
     * Override with {@link #withCacheDir}.
     */
    private Path nextflowDir

    /** Nextflow log file given on the command line ({@code --log}); null = work it out per run. */
    private Path logFile

    /** Config file used in place of {@code nextflow.config} ({@code --config}); null = the one on disk. */
    private Path configFile

    /**
     * Central archive consulted when a run is not present in the local history/
     * cache — e.g. the project folder that produced it was deleted, but the run
     * was archived (via {@code diff.archive.enabled}). Defaults to the standard
     * location; override with {@link #withArchiveDir} to read a custom store.
     */
    private Path archiveDir = ArchiveStore.defaultDir()

    RunLoader(Path baseDir) {
        this.launchDir = baseDir
        this.nextflowDir = defaultCacheDir(baseDir)
    }

    /**
     * Lineage store given on the command line ({@code --lineage-dir}). When
     * set it replaces the location read from the run's config.
     */
    private Path lineageDir

    /**
     * Nextflow's cache folder for a run launched from {@code launchDir}: where
     * {@code NXF_CACHE_DIR} points (relative to {@code launchDir}), else
     * {@code <launchDir>/.nextflow}, as Nextflow itself decides.
     */
    static Path defaultCacheDir(Path launchDir, Map<String,String> env = System.getenv()) {
        final custom = env?.get('NXF_CACHE_DIR')
        if( custom ) {
            final p = java.nio.file.Paths.get(custom)
            return p.isAbsolute() ? p : launchDir.resolve(p)
        }
        return launchDir.resolve('.nextflow')
    }

    /** Read history and task cache from {@code dir} (a {@code .nextflow} folder); returns {@code this}. */
    RunLoader withCacheDir(Path dir) {
        if( dir != null )
            this.nextflowDir = dir
        return this
    }

    /** Resolve the run's config with {@code file} in place of its {@code nextflow.config}; returns {@code this}. */
    RunLoader withConfigFile(Path file) {
        this.configFile = file
        return this
    }

    /** Read the Nextflow version from {@code file} and its rotated copies; returns {@code this}. */
    RunLoader withLogFile(Path file) {
        this.logFile = file
        return this
    }

    /** Read the run's lineage from {@code dir} instead of its configured store; returns {@code this}. */
    RunLoader withLineageDir(Path dir) {
        this.lineageDir = dir
        return this
    }

    /** Point the archive fallback at a specific directory; returns {@code this}. */
    RunLoader withArchiveDir(Path dir) {
        if( dir != null )
            this.archiveDir = dir
        return this
    }

    /**
     * Resolve {@code idOrName} to a full snapshot. The local {@code .nextflow}
     * history + cache is authoritative; when the run is not found there, the
     * central archive is consulted so a run whose project folder was deleted can
     * still be compared (provided it was archived). The original local error is
     * preserved when neither source has the run.
     *
     * @throws IllegalArgumentException if the run cannot be found in either source.
     */
    RunSnapshot load(String idOrName) {
        try {
            return loadFromLocal(idOrName)
        }
        catch( AmbiguousRunException ambiguous ) {
            // The run exists locally but the id matched several entries. Surface
            // that immediately rather than silently substituting an archived run
            // that happens to share the same name/prefix.
            throw ambiguous
        }
        catch( IllegalArgumentException localErr ) {
            final store = new ArchiveStore(archiveDir)
            if( store.has(idOrName) ) {
                log.debug "nf-diff: run '${idOrName}' not in local history; loading from archive ${archiveDir}"
                final snap = store.load(idOrName)
                if( lineageDir != null )
                    snap.lineageLocation = lineageDir.toAbsolutePath().normalize().toString()
                return snap
            }
            throw localErr
        }
    }

    /**
     * Raised when {@code idOrName} matches more than one local run. Distinct
     * from a plain "not found" so {@link #load} can surface the ambiguity
     * instead of falling through to the archive.
     */
    @groovy.transform.InheritConstructors
    static class AmbiguousRunException extends IllegalArgumentException { }

    /**
     * Resolve {@code idOrName} against the local history file and hydrate a full
     * snapshot including every cached task.
     *
     * @throws IllegalArgumentException if the run cannot be found locally.
     */
    private RunSnapshot loadFromLocal(String idOrName) {
        final history = openHistory()
        final matches = findMatches(history, idOrName)
        if( !matches )
            throw new IllegalArgumentException("Run '${idOrName}' not found in ${historyPath()}. Recent runs: ${recentNamesHint(history)}")
        if( matches.size() > 1 ) {
            if( matches.collect { HistoryFile.Record r -> r.sessionId }.unique().size() == 1 ) {
                final names = matches.collect { HistoryFile.Record r -> r.runName }.join(', ')
                throw new AmbiguousRunException("Session ${matches.first().sessionId} has ${matches.size()} runs (${names}); pass the run name.")
            }
            final labels = matches.collect { HistoryFile.Record r -> "${r.runName} (${shortId(r.sessionId)})" }.join(', ')
            throw new AmbiguousRunException("Run '${idOrName}' is ambiguous — matched ${matches.size()} entries: ${labels}. Use a longer session id.")
        }

        final record = matches.first()

        final snapshot = new RunSnapshot(
                requestedId : idOrName,
                runName     : record.runName,
                sessionId   : record.sessionId,
                status      : record.status,
                revisionId  : record.revisionId,
                command     : record.command,
                timestamp   : record.timestamp,
                durationMillis: record.duration?.toMillis() )

        snapshot.tasks = loadTasks(record.sessionId, record.runName)
        snapshot.lineageLocation = lineageDir != null
                ? lineageDir.toAbsolutePath().normalize().toString()
                : LineageStore.configuredLocation(record.command, launchDir, record.revisionId, configFile)
        populateEnvironment(snapshot)
        // No lineage record: recover the Nextflow version from the rotated
        // .nextflow.log* files, which only cover the ten most recent runs.
        if( !snapshot.nextflowVersion )
            populateVersionFromLogs(snapshot, record.command)
        // Fall back to the recorded command's positional project argument when
        // the lineage store did not supply a pipeline name (no .lineage/ store).
        if( !snapshot.pipeline )
            snapshot.pipeline = CommandParams.projectName(record.command)
        log.debug "nf-diff: loaded ${snapshot.tasks.size()} task(s) for run '${record.runName}' (${record.sessionId})"
        return snapshot
    }

    /**
     * Look up matching history records, translating {@link HistoryFile}'s own
     * ambiguity signal into our {@link AmbiguousRunException} sentinel.
     *
     * <p>When a session-id prefix matches several distinct sessions,
     * {@code HistoryFile.findById} throws {@link AbortOperationException}
     * ("Which session ID do you mean?"). We convert it to
     * {@code AmbiguousRunException} so {@link #load} surfaces the ambiguity to
     * the user instead of falling through to the archive and silently comparing
     * an unrelated archived run that happens to share the prefix.
     */
    private List<HistoryFile.Record> findMatches(HistoryFile history, String idOrName) {
        try {
            return history.findByIdOrName(idOrName)
        }
        catch( AbortOperationException ambiguous ) {
            throw new AmbiguousRunException("Run '${idOrName}' is ambiguous — ${ambiguous.message?.trim()}. Use a longer session id.")
        }
    }

    /**
     * Enrich {@code snapshot} with the Nextflow version and runtime environment
     * from the run's lineage store: the configured {@code lineage.store.location}
     * when the run set one, else the {@code .lineage/} next to the
     * {@code .nextflow/} directory. Best-effort: a missing store, a store without
     * a matching {@code WorkflowRun}, or any read error simply leaves the fields
     * null and the report omits the corresponding rows.
     */
    private void populateEnvironment(RunSnapshot snapshot) {
        final store = LineageStore.locate(launchDir, snapshot.lineageLocation)
        if( store == null )
            return
        final env = store.environmentForSession(snapshot.sessionId, snapshot.runName)
        if( env == null )
            return
        snapshot.pipeline        = env.pipeline
        snapshot.pipelinePath    = env.pipelinePath
        snapshot.nextflowVersion = env.nextflowVersion
        snapshot.nextflowBuild   = env.nextflowBuild
        snapshot.containerEngine = env.containerEngine
        snapshot.waveEnabled     = env.waveEnabled
        snapshot.fusionEnabled   = env.fusionEnabled
    }

    /**
     * Fill {@code nextflowVersion}/{@code nextflowBuild} from the run's Nextflow
     * log and its rotated copies (see {@link NextflowLogReader#logFileFor}).
     * Best-effort: leaves the fields null when no log matches the run's session
     * id and run name, and says where it looked.
     */
    private void populateVersionFromLogs(RunSnapshot snapshot, String command) {
        final file = NextflowLogReader.logFileFor(command, launchDir, logFile)
        final info = file != null ? NextflowLogReader.forLogFile(file).versionFor(snapshot.sessionId, snapshot.runName) : null
        if( info == null ) {
            log.info "nf-diff: Nextflow version of run '${snapshot.runName}' is unknown: no lineage record, and no " +
                    "Nextflow log for it at ${file}(.N). Pass --log to point at the run's log."
            return
        }
        snapshot.nextflowVersion = info.version
        snapshot.nextflowBuild   = info.build
    }

    /**
     * Resolve the run pair for {@code --last}: compare the run {@code backA}
     * positions before the most recent (A) against the run {@code backB}
     * positions before the most recent (B), where {@code 0} means the latest
     * run. The bare {@code --last} (and single {@code --last=N}) passes
     * {@code backB == 0}, so run B is the latest; the explicit {@code --last=A:B}
     * form can name any pair, e.g. {@code 2:1} for the two runs just before the
     * latest. The returned list is {@code [olderId, newerId]} (A first).
     *
     * @throws IllegalArgumentException if the offsets are out of range
     *         ({@code backA <= backB} or {@code backB < 0}) or history has fewer
     *         than {@code backA + 1} finished runs. Unfinished runs (no OK/ERR
     *         status: still running, or killed) are skipped when counting.
     */
    List<String> lastPair(int backA, int backB = 0) {
        if( backB < 0 )
            throw new IllegalArgumentException("--last run B offset must be >= 0, got ${backB}")
        if( backA <= backB )
            throw new IllegalArgumentException("--last run A must be older than run B (A > B), got A=${backA}, B=${backB}")
        // Nextflow appends the history row when a run STARTS and only fills in
        // its status (OK/ERR) when it ends, so a row without one is a run that
        // is still in progress (its cache is locked) or was killed (its task set
        // is partial). Offsets therefore count finished runs only (#21).
        final history = openHistory().findAll()
        final all = history.findAll { HistoryFile.Record r -> isFinished(r) }
        final skipped = history.size() - all.size()
        if( skipped > 0 )
            log.info "nf-diff: --last skipped ${skipped} unfinished run(s) (in progress or killed): " +
                    history.findAll { HistoryFile.Record r -> !isFinished(r) }.collect { HistoryFile.Record r -> runId(r) }.join(', ')
        final needed = backA + 1
        if( all.size() < needed ) {
            final note = skipped > 0 ? " (${skipped} unfinished run(s) skipped)" : ''
            throw new IllegalArgumentException("--last needs at least ${needed} finished runs in history (run A is ${backA} back), but only ${all.size()} found in ${historyPath()}${note}")
        }
        final newer = all.get(all.size() - 1 - backB)
        final older = all.get(all.size() - 1 - backA)
        return [runId(older), runId(newer)]
    }

    /**
     * True when a history row records a final status ({@code OK}/{@code ERR}),
     * i.e. the run finished. Package-private for unit testing.
     */
    static boolean isFinished(HistoryFile.Record r) {
        final s = r?.status?.trim()
        return s == 'OK' || s == 'ERR'
    }

    /** Path to the {@code .nextflow/history} file. */
    private Path historyPath() {
        return nextflowDir.resolve('history')
    }

    /** Open the history file, validating that it exists first. */
    private HistoryFile openHistory() {
        final path = historyPath()
        if( !path.toFile().exists() )
            throw new IllegalArgumentException("No Nextflow history found at ${path} — run from a project directory or pass --dir or --cache-dir")
        return new HistoryFile(path.toFile())
    }

    /** A short, human-friendly list of the most recent run names for error hints. */
    private static String recentNamesHint(HistoryFile history, int max = 10) {
        final all = history.findAll()
        if( !all )
            return '(none)'
        final names = all.collect { HistoryFile.Record r -> runId(r) }
        final tail = names.size() > max ? names.subList(names.size() - max, names.size()) : names
        return tail.join(', ')
    }

    /** Prefer the run name, falling back to the session id, for identifying a record. */
    private static String runId(HistoryFile.Record r) {
        return r.runName ?: r.sessionId?.toString()
    }

    /** First 8 characters of a session id, for compact display. Package-private for unit testing. */
    static String shortId(UUID id) {
        return id ? id.toString().substring(0, 8) : '????????'
    }

    /** Max attempts to open a run's LevelDB cache when a lock is contended. */
    private static final int LOCK_MAX_ATTEMPTS = 5
    /** Base backoff (ms) between lock-acquisition retries; grows linearly. */
    private static final long LOCK_BACKOFF_MS = 300L

    private List<TaskInfo> loadTasks(UUID sessionId, String runName) {
        final tasks = new ArrayList<TaskInfo>()
        CacheDB db = null
        try {
            db = openForReadWithRetry(sessionId, runName)
            db.eachRecord { TraceRecord trace ->
                tasks.add(toTaskInfo(trace))
            }
        }
        catch( Exception e ) {
            throw new IllegalArgumentException("Unable to read cache for run '${runName}' (${sessionId}): ${e.message}", e)
        }
        finally {
            db?.close()
        }
        // stable ordering: by process then task name
        tasks.sort { TaskInfo a, TaskInfo b ->
            final byProc = (a.process ?: '') <=> (b.process ?: '')
            byProc != 0 ? byProc : ((a.name ?: '') <=> (b.name ?: ''))
        }
        return tasks
    }

    /**
     * Open a run's cache for reading, retrying on transient lock-acquisition
     * failures. The local LevelDB cache holds an exclusive lock while open, so
     * a concurrent reader (e.g. {@code nextflow log}, or an IDE/language-server
     * indexing {@code .nextflow/cache}) can briefly block the open. These
     * failures are transient, so we back off and retry a few times before
     * giving up.
     */
    private CacheDB openForReadWithRetry(UUID sessionId, String runName) {
        Exception last = null
        for( int attempt = 1; attempt <= LOCK_MAX_ATTEMPTS; attempt++ ) {
            try {
                return new CacheDB(new DefaultCacheStore(sessionId, runName, nextflowDir)).openForRead()
            }
            catch( Exception e ) {
                if( !isLockError(e) || attempt == LOCK_MAX_ATTEMPTS )
                    throw e
                last = e
                final waitMs = LOCK_BACKOFF_MS * attempt
                log.warn "nf-diff: cache for '${runName}' is locked (attempt ${attempt}/${LOCK_MAX_ATTEMPTS}); retrying in ${waitMs}ms"
                // Use Thread.sleep, not Groovy's sleep(): the latter swallows
                // InterruptedException and clears the flag, so a Ctrl-C during
                // a contended cache open would be ignored. Restore the flag and
                // abort the retry loop instead.
                try {
                    Thread.sleep(waitMs)
                }
                catch( InterruptedException ie ) {
                    Thread.currentThread().interrupt()
                    throw e
                }
            }
        }
        // unreachable, but keeps the compiler happy about the return type
        throw last
    }

    /**
     * Message fragments (compared case-insensitively) that mark a <em>transient</em>
     * cache-lock failure worth retrying. The LevelDB store Nextflow opens holds
     * an exclusive OS lock, so a concurrent reader surfaces one of these. Kept as
     * a small allow-list rather than a single literal so a phrasing change in
     * LevelDB/Nextflow does not silently disable the retry path — but every entry
     * still requires lock-specific wording, so we never mistake an unrelated
     * failure for a transient one and retry it pointlessly. All entries must be
     * lower case.
     */
    private static final List<String> LOCK_SIGNATURES = [
            'unable to acquire lock',            // LevelDB JNI: another process holds the db
            'resource temporarily unavailable',  // EAGAIN surfaced by the native flock
            'another process is using this database',
            'lock currently held',
    ]

    /**
     * True when {@code e} (or any exception in its cause chain) looks like a
     * transient cache-lock contention failure. Package-private for direct unit
     * testing.
     */
    static boolean isLockError(Throwable e) {
        Throwable t = e
        while( t != null ) {
            final msg = t.message?.toLowerCase(Locale.ROOT)
            if( msg && LOCK_SIGNATURES.any { String sig -> msg.contains(sig) } )
                return true
            t = t.cause
        }
        return false
    }

    /**
     * Convert a Nextflow {@link TraceRecord} into a {@link TaskInfo}. Shared by
     * the cache-reading load path here and by {@link DiffObserver}, which
     * collects live {@code TraceRecord}s during a run and archives them — so
     * both paths produce byte-for-byte identical task snapshots. Package-visible
     * for that reuse (and for direct unit testing).
     */
    static TaskInfo toTaskInfo(TraceRecord trace) {
        final store = trace.getStore()

        final display = new LinkedHashMap<String,String>()
        TraceRecord.FIELDS.keySet().each { String field ->
            final formatted = trace.getFmtStr(field)
            if( formatted != null )
                display[field] = formatted
        }

        final submit = asLong(store.get('submit'))
        final complete = asLong(store.get('complete'))
        final realtime = asLong(store.get('realtime'))

        final info = new TaskInfo(
                hash      : asString(store.get('hash')),
                process   : asString(store.get('process')),
                name      : asString(store.get('name')),
                tag       : asString(store.get('tag')),
                status    : asString(store.get('status')),
                exit      : asString(store.get('exit')),
                container : asString(store.get('container')),
                script    : asString(store.get('script')),
                workdir   : asString(store.get('workdir')),
                cached    : trace.cached,
                realtimeMillis : realtime ?: 0L,
                durationMillis : (submit != null && complete != null) ? (complete - submit) : (realtime ?: 0L),
                display   : display,
                // No defensive copy: CacheDB.eachRecord deserializes a fresh
                // TraceRecord (hence a fresh store map) per iteration, and the
                // record is discarded here, so nothing else can mutate or reuse
                // this map. Copying it just doubled per-task memory on large
                // runs for no isolation benefit.
                raw       : store )

        return info
    }

    /** Coerce a raw trace-store value to a String. Package-private for unit testing. */
    static String asString(Object value) {
        return value != null ? value.toString() : null
    }

    /**
     * Coerce a raw trace-store value to a Long, returning null for a null or
     * non-numeric value. Package-private for unit testing.
     */
    static Long asLong(Object value) {
        if( value == null )
            return null
        if( value instanceof Number )
            return ((Number) value).longValue()
        try {
            return Long.parseLong(value.toString())
        }
        catch( NumberFormatException ignored ) {
            return null
        }
    }
}
