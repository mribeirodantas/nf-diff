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

import java.nio.file.Files
import java.nio.file.Path

import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Unroll

/**
 * Unit coverage of {@link RunLoader}'s pure static helpers plus a
 * fixture-backed slice of {@link RunLoader#lastPair}. The full {@code load}
 * path additionally needs a LevelDB cache directory, but {@code lastPair} only
 * reads {@code .nextflow/history}, so it can be exercised end to end against a
 * hand-written history fixture. The pure helpers — transient-lock detection
 * that drives the retry loop, the trace-store value coercions, and session-id
 * shortening — are tested in isolation. Pinning them guards the retry path
 * against silent breakage if a LevelDB/Nextflow message is reworded, and locks
 * in the null-handling the snapshot mapping relies on.
 */
class RunLoaderTest extends Specification {

    // ---- isLockError -------------------------------------------------------

    @Unroll
    def 'isLockError detects transient cache-lock failure: #desc'() {
        expect:
        RunLoader.isLockError(throwable) == expected

        where:
        desc                             | throwable                                                        || expected
        'literal LevelDB message'        | new IOException('Unable to acquire lock on \'/x/.nextflow/cache\'') || true
        'case-insensitive match'         | new IOException('UNABLE TO ACQUIRE LOCK')                        || true
        'resource temporarily unavail.'  | new IOException('lock failed: Resource temporarily unavailable')  || true
        'another process message'        | new RuntimeException('Another process is using this database')    || true
        'lock currently held'            | new RuntimeException('lock currently held by another process')    || true
        'unrelated failure'              | new IOException('No such file or directory')                      || false
        'null message'                   | new NullPointerException()                                        || false
    }

    def 'isLockError walks the cause chain'() {
        given: 'a wrapper whose root cause is a lock error'
        def root = new IOException('Unable to acquire lock on the cache')
        def mid = new RuntimeException('open failed', root)
        def top = new IllegalStateException('could not read run', mid)

        expect:
        RunLoader.isLockError(top)

        and: 'a chain with no lock error anywhere returns false'
        !RunLoader.isLockError(new RuntimeException('a', new IOException('b')))
    }

    def 'isLockError is null-safe'() {
        expect:
        !RunLoader.isLockError(null)
    }

    // ---- asLong ------------------------------------------------------------

    @Unroll
    def 'asLong coerces #value to #expected'() {
        expect:
        RunLoader.asLong(value) == expected

        where:
        value        || expected
        null         || null
        42L          || 42L
        42           || 42L
        (3.9d)       || 3L          // Number path truncates toward zero
        '1000'       || 1000L
        '-7'         || -7L
        'abc'        || null
        '1.5'        || null        // not an integer string
        ' 5 '        || null        // parseLong does not trim
        ''           || null
    }

    // ---- asString ----------------------------------------------------------

    @Unroll
    def 'asString renders #value as #expected'() {
        expect:
        RunLoader.asString(value) == expected

        where:
        value   || expected
        null    || null
        'hi'    || 'hi'
        42      || '42'
        true    || 'true'
    }

    // ---- shortId -----------------------------------------------------------

    def 'shortId returns the first 8 chars of a session id'() {
        given:
        def id = UUID.fromString('12345678-90ab-cdef-1234-567890abcdef')

        expect:
        RunLoader.shortId(id) == '12345678'
    }

    def 'shortId returns a placeholder for a null id'() {
        expect:
        RunLoader.shortId(null) == '????????'
    }

    // ---- lastPair (fixture-backed) ----------------------------------------

    @TempDir
    Path tmp

    /**
     * Write a {@code .nextflow/history} fixture with one row per run name, in
     * chronological order (latest last, matching Nextflow's append-only file),
     * and return a {@link RunLoader} rooted at the fixture's base dir.
     */
    private RunLoader loaderWithHistory(List<String> runNames, Map<String,String> statuses = [:]) {
        final dir = Files.createDirectories(tmp.resolve('.nextflow'))
        final rev = 'afff16a9b45c8e8a4f5a3743780ac13a541762f8'
        final lines = runNames.withIndex().collect { String name, int i ->
            // timestamp, duration, runName, status, revisionId, sessionId, command
            [ "2026-09-08 12:0${i}:00", '1.5s', name, statuses.get(name, 'OK'), rev,
              UUID.randomUUID().toString(), 'nextflow run hello' ].join('\t')
        }
        Files.write(dir.resolve('history'), (lines.join('\n') + '\n').bytes)
        return new RunLoader(tmp)
    }

    def 'load asks for the run name when a session id matches several resumed runs'() {
        given: 'two history rows (original + -resume) sharing one session id'
        def dir = Files.createDirectories(tmp.resolve('.nextflow'))
        def sid = UUID.randomUUID().toString()
        def rev = 'afff16a9b45c8e8a4f5a3743780ac13a541762f8'
        def lines = ['run_a', 'run_b'].withIndex().collect { String name, int i ->
            ["2026-09-08 12:0${i}:00", '1.5s', name, 'OK', rev, sid, 'nextflow run hello'].join('\t')
        }
        Files.write(dir.resolve('history'), (lines.join('\n') + '\n').bytes)
        def loader = new RunLoader(tmp).withArchiveDir(tmp.resolve('no-archive'))

        when:
        loader.load(sid)

        then:
        def e = thrown(RunLoader.AmbiguousRunException)
        e.message.contains("Session ${sid} has 2 runs")
        e.message.contains('run_a, run_b')
        e.message.contains('pass the run name')
        !e.message.contains('longer session id')
    }

    def 'defaultCacheDir honours NXF_CACHE_DIR, relative to the launch dir'() {
        expect:
        RunLoader.defaultCacheDir(tmp, [:]) == tmp.resolve('.nextflow')
        RunLoader.defaultCacheDir(tmp, [NXF_CACHE_DIR: 'cache/nf']) == tmp.resolve('cache/nf')
        RunLoader.defaultCacheDir(tmp, [NXF_CACHE_DIR: '/scratch/nf']) == java.nio.file.Paths.get('/scratch/nf')
    }

    def 'withCacheDir reads the history from a moved .nextflow folder'() {
        given: 'the history lives in a copied cache folder, not in <dir>/.nextflow'
        def moved = Files.createDirectories(tmp.resolve('backup/nf-cache'))
        def rev = 'afff16a9b45c8e8a4f5a3743780ac13a541762f8'
        def lines = ['old', 'new'].withIndex().collect { String name, int i ->
            ["2026-09-08 12:0${i}:00", '1.5s', name, 'OK', rev, UUID.randomUUID().toString(), 'nextflow run hello'].join('\t')
        }
        Files.write(moved.resolve('history'), (lines.join('\n') + '\n').bytes)
        def project = Files.createDirectories(tmp.resolve('project'))

        expect:
        new RunLoader(project).withCacheDir(moved).lastPair(1) == ['old', 'new']

        when: 'without the override the project has no history'
        new RunLoader(project).lastPair(1)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('--cache-dir')
    }

    def 'lastPair with the default B offset compares run A-back against the latest'() {
        given:
        def loader = loaderWithHistory(['r0', 'r1', 'r2', 'r3', 'r4'])

        expect: 'bare --last (backA=1) picks the two most recent runs'
        loader.lastPair(1) == ['r3', 'r4']

        and: '--last=2 skips the run in between and diffs against the latest'
        loader.lastPair(2) == ['r2', 'r4']
    }

    def 'lastPair with an explicit B offset names an adjacent pair'() {
        given:
        def loader = loaderWithHistory(['r0', 'r1', 'r2', 'r3', 'r4'])

        expect: '--last=2:1 compares the run two back (A) against the run one back (B)'
        loader.lastPair(2, 1) == ['r2', 'r3']

        and: 'B=0 is equivalent to the single-offset form'
        loader.lastPair(2, 0) == loader.lastPair(2)
    }

    def 'lastPair rejects a negative B offset'() {
        given:
        def loader = loaderWithHistory(['r0', 'r1'])

        when:
        loader.lastPair(1, -1)

        then:
        thrown(IllegalArgumentException)
    }

    def 'lastPair rejects A <= B'() {
        given:
        def loader = loaderWithHistory(['r0', 'r1', 'r2'])

        when:
        loader.lastPair(1, 2)

        then:
        thrown(IllegalArgumentException)
    }

    def 'lastPair fails when history has fewer than A+1 runs'() {
        given:
        def loader = loaderWithHistory(['r0', 'r1'])

        when: 'run A is 2 back but only 2 runs exist (needs 3)'
        loader.lastPair(2)

        then:
        thrown(IllegalArgumentException)
    }

    def 'lastPair skips unfinished (in-progress or killed) runs (#21)'() {
        given: 'r4 is still running and r2 was killed (status "-"); r3 failed (ERR)'
        def loader = loaderWithHistory(['r0', 'r1', 'r2', 'r3', 'r4'], [r2: '-', r3: 'ERR', r4: '-'])

        expect: 'bare --last compares the two most recent FINISHED runs (ERR counts as finished)'
        loader.lastPair(1) == ['r1', 'r3']

        and: 'offsets count finished runs only'
        loader.lastPair(2) == ['r0', 'r3']
    }

    def 'lastPair counts only finished runs when checking there are enough (#21)'() {
        given: 'three rows but only one finished run'
        def loader = loaderWithHistory(['r0', 'r1', 'r2'], [r1: '-', r2: '-'])

        when:
        loader.lastPair(1)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('finished runs')
        e.message.contains('2 unfinished run(s) skipped')
    }

    // ---- archive fallback --------------------------------------------------

    def 'load falls back to the archive when the run is absent locally'() {
        given: 'an empty project dir (no .nextflow history) and an archived run'
        def project = Files.createDirectories(tmp.resolve('project'))
        def archiveDir = tmp.resolve('archive')
        def sid = UUID.fromString('deadbeef-0000-0000-0000-000000000000')
        def snap = new RunSnapshot(runName: 'archived_run', sessionId: sid, status: 'OK')
        snap.tasks = [new TaskInfo(process: 'FOO', name: 'FOO (1)', exit: '0')]
        new ArchiveStore(archiveDir).save(snap, false)

        when: 'the loader cannot find the run locally but the archive has it'
        def loaded = new RunLoader(project).withArchiveDir(archiveDir).load('archived_run')

        then:
        loaded.runName == 'archived_run'
        loaded.sessionId == sid
        loaded.tasks.size() == 1
        loaded.tasks[0].matchKey() == 'FOO (1)'
    }

    def 'an explicit lineage dir overrides the location an archived run recorded'() {
        given:
        def project = Files.createDirectories(tmp.resolve('project'))
        def archiveDir = tmp.resolve('archive')
        def lineage = Files.createDirectories(tmp.resolve('copied-lineage'))
        def snap = new RunSnapshot(runName: 'archived_run', sessionId: UUID.randomUUID(), status: 'OK',
                lineageLocation: '/gone/lineage')
        new ArchiveStore(archiveDir).save(snap, false)

        expect: 'the recorded location is kept without the flag'
        new RunLoader(project).withArchiveDir(archiveDir).load('archived_run').lineageLocation == '/gone/lineage'

        and: 'the flag replaces it'
        new RunLoader(project).withArchiveDir(archiveDir).withLineageDir(lineage)
                .load('archived_run').lineageLocation == lineage.toAbsolutePath().normalize().toString()
    }

    def 'load surfaces the local error when neither history nor archive has the run'() {
        given:
        def project = Files.createDirectories(tmp.resolve('project2'))
        def archiveDir = tmp.resolve('archive2')

        when:
        new RunLoader(project).withArchiveDir(archiveDir).load('missing')

        then:
        thrown(IllegalArgumentException)
    }

    def 'a locally ambiguous id is surfaced, not masked by an archived run sharing the prefix'() {
        given: 'two local runs whose session ids share the queried prefix'
        def dir = Files.createDirectories(tmp.resolve('.nextflow'))
        def rev = 'afff16a9b45c8e8a4f5a3743780ac13a541762f8'
        def rows = [
            [ '2026-09-08 12:00:00', '1.5s', 'run_a', 'OK', rev, 'aaaaaaaa-1111-0000-0000-000000000000', 'nextflow run hello' ],
            [ '2026-09-08 12:01:00', '1.5s', 'run_b', 'OK', rev, 'aaaaaaaa-2222-0000-0000-000000000000', 'nextflow run hello' ],
        ].collect { it.join('\t') }
        Files.write(dir.resolve('history'), (rows.join('\n') + '\n').bytes)
        def loader = new RunLoader(tmp)

        and: 'an archived run that also matches the prefix (so it would be a tempting substitute)'
        def archiveDir = tmp.resolve('archive3')
        def snap = new RunSnapshot(runName: 'archived', sessionId: UUID.fromString('aaaaaaaa-9999-0000-0000-000000000000'), status: 'OK')
        snap.tasks = [new TaskInfo(process: 'FOO', name: 'FOO (1)', exit: '0')]
        new ArchiveStore(archiveDir).save(snap, false)

        when: 'the queried id is locally ambiguous'
        loader.withArchiveDir(archiveDir).load('aaaaaaaa')

        then: 'the ambiguity is raised rather than silently returning the archived run'
        thrown(RunLoader.AmbiguousRunException)
    }
}
