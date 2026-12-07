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

import groovy.json.JsonOutput
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Direct unit coverage of {@link LineageStore}. {@code DagComparatorTest}
 * exercises the lineage path through {@link DagComparator#graphOf}, but this
 * suite pins the store's own contract — in particular the null-vs-empty return
 * distinction ({@code null} = "no records for this session, caller should fall
 * back" vs an empty set = "authoritative run that legitimately has no edges"),
 * the nested {@code input} value shapes, multi-producer inputs, LID-hash
 * parsing, and resilience to malformed records.
 */
class LineageStoreTest extends Specification {

    @TempDir
    Path tmp

    def cleanup() {
        LineageStore.maxRecords = LineageStore.MAX_RECORDS
        LineageStore.clearIndexCache()
    }

    /** Create the default {@code .lineage} store dir under {@code tmp}. */
    private Path newStore() {
        return Files.createDirectories(tmp.resolve(LineageStore.DEFAULT_DIR))
    }

    /** Write a lineage record as {@code <store>/<hash>/.data.json}. */
    private void record(Path store, String hash, Map rec) {
        def dir = Files.createDirectories(store.resolve(hash))
        Files.write(dir.resolve('.data.json'), JsonOutput.toJson(rec).bytes)
    }

    /** Convenience builder for a legacy flat TaskRun record. */
    private Map taskRun(String session, String name, Object input = []) {
        return [type: 'TaskRun', sessionId: session, name: name, input: input]
    }

    /** Convenience builder for a {@code lineage/v1beta1} TaskRun record. */
    private Map taskRunV1(String session, String name, Object input = []) {
        return [version: 'lineage/v1beta1', kind: 'TaskRun',
                spec: [sessionId: session, name: name, input: input]]
    }

    private Set<String> edgeStrings(Set<DiffResult.DagEdge> edges) {
        return edges.collect { "${it.from}->${it.to}" } as Set
    }

    // --- locate() -----------------------------------------------------------

    def 'locate returns null when the project dir has no .lineage store'() {
        expect:
        LineageStore.locate(tmp) == null
    }

    def 'locate returns null for a null project dir'() {
        expect:
        LineageStore.locate(null) == null
    }

    def 'locate returns a store when .lineage exists'() {
        given:
        newStore()

        expect:
        LineageStore.locate(tmp) != null
    }

    def 'locate returns null when .lineage is a file, not a directory'() {
        given:
        Files.write(tmp.resolve(LineageStore.DEFAULT_DIR), 'not a dir'.bytes)

        expect:
        LineageStore.locate(tmp) == null
    }

    // --- locate() with a configured lineage.store.location ------------------

    private Set<String> edgesFrom(LineageStore store, UUID sid) {
        return edgeStrings(store.edgesForSession(sid))
    }

    /** A store holding the A -> B wiring for {@code sid}, at {@code dir}. */
    private Path wiredStore(Path dir, UUID sid) {
        Files.createDirectories(dir)
        record(dir, 'hA', taskRun(sid.toString(), 'A'))
        record(dir, 'hB', taskRun(sid.toString(), 'B', [[value: 'lid://hA/out.txt']]))
        return dir
    }

    def 'locate resolves a relative configured location against the launch dir'() {
        given:
        def sid = UUID.randomUUID()
        wiredStore(tmp.resolve('custom/lineage'), sid)

        expect:
        edgesFrom(LineageStore.locate(tmp, 'custom/lineage'), sid) == ['A->B'] as Set
    }

    def 'locate uses an absolute configured location as is'() {
        given:
        def sid = UUID.randomUUID()
        def dir = wiredStore(tmp.resolve('elsewhere'), sid)
        def launch = Files.createDirectories(tmp.resolve('launch'))

        expect:
        edgesFrom(LineageStore.locate(launch, dir.toString()), sid) == ['A->B'] as Set
    }

    def 'locate accepts a file:// URI as the configured location'() {
        given:
        def sid = UUID.randomUUID()
        def dir = wiredStore(tmp.resolve('by-uri'), sid)

        expect:
        edgesFrom(LineageStore.locate(tmp, dir.toUri().toString()), sid) == ['A->B'] as Set
    }

    def 'locate prefers the configured location over a default .lineage'() {
        given: 'a stale default store and the configured one'
        def sid = UUID.randomUUID()
        newStore()
        wiredStore(tmp.resolve('custom'), sid)

        expect:
        edgesFrom(LineageStore.locate(tmp, 'custom'), sid) == ['A->B'] as Set
    }

    def 'locate falls back to the default store when the configured one is missing'() {
        given:
        newStore()

        expect:
        LineageStore.locate(tmp, 'does-not-exist') != null
        LineageStore.locate(tmp.resolve('no-default'), 'does-not-exist') == null
    }

    def 'locate skips a remote configured location'() {
        expect:
        LineageStore.locate(tmp, 's3://bucket/lineage') == null
        LineageStore.resolveLocation(tmp, 's3://bucket/lineage') == null
    }

    def 'resolveLocation treats a blank location as unset'() {
        expect:
        LineageStore.resolveLocation(tmp, value) == null

        where:
        value << [null, '', '   ']
    }

    // --- one index per store, and the record cap ------------------------------

    def 'the store is read once, and both lookups use that read'() {
        given:
        def store = newStore()
        def sid = UUID.randomUUID().toString()
        record(store, 'wf1', [type: 'WorkflowRun', sessionId: sid, runName: 'r1',
                metadata: [nextflow: [version: '26.10.0']]])
        record(store, 'hA', taskRun(sid, 'A'))

        when: 'the first lookup builds the index'
        def first = LineageStore.locate(tmp).edgesForSession(UUID.fromString(sid))

        and: 'a record written afterwards'
        record(store, 'hB', taskRun(sid, 'B', [[type: 'path', value: 'lid://hA/out']]))

        then: 'is not seen by a second store object over the same directory'
        first == [] as Set
        LineageStore.locate(tmp).edgesForSession(UUID.fromString(sid)) == [] as Set
        LineageStore.locate(tmp).environmentForSession(UUID.fromString(sid), 'r1').nextflowVersion == '26.10.0'

        when: 'the cache is cleared'
        LineageStore.clearIndexCache()

        then:
        edgeStrings(LineageStore.locate(tmp).edgesForSession(UUID.fromString(sid))) == ['A->B'] as Set
    }

    def 'a store with more records than the cap is read in part, and says so'() {
        given:
        LineageStore.maxRecords = 2
        def store = newStore()
        def sid = UUID.randomUUID().toString()
        ['h1', 'h2', 'h3'].each { record(store, it, taskRun(sid, "P_${it}")) }

        when:
        def lineage = LineageStore.locate(tmp)
        def edges = lineage.edgesForSession(UUID.fromString(sid))

        then:
        lineage.truncated
        edges != null
    }

    def 'a store within the cap is not truncated'() {
        given:
        def store = newStore()
        def sid = UUID.randomUUID().toString()
        record(store, 'h1', taskRun(sid, 'A'))

        expect:
        !LineageStore.locate(tmp).truncated
    }

    // --- edgesForSession(): null vs empty contract --------------------------

    def 'edgesForSession returns null for a null session id'() {
        given:
        newStore()

        expect:
        LineageStore.locate(tmp).edgesForSession(null) == null
    }

    def 'returns null (fall-back signal) when no TaskRun matches the session'() {
        given: 'the store only holds a task from a different session'
        def store = newStore()
        record(store, 'other', taskRun(UUID.randomUUID().toString(), 'X'))
        def sid = UUID.randomUUID()

        expect: 'null tells the caller to fall back to symlink reconstruction'
        LineageStore.locate(tmp).edgesForSession(sid) == null
    }

    def 'returns an empty set (not null) for a linear run with no edges'() {
        given: 'a single-task run for this session, consuming no task outputs'
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'hashA', taskRun(sid.toString(), 'A'))

        when:
        def edges = LineageStore.locate(tmp).edgesForSession(sid)

        then: 'authoritative: records exist for the session, they just have no edges'
        edges != null
        edges.isEmpty()
    }

    // --- edge reconstruction ------------------------------------------------

    def 'reconstructs a single producer -> consumer edge'() {
        given:
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'hashA', taskRun(sid.toString(), 'A'))
        record(store, 'hashB', taskRun(sid.toString(), 'B',
                [[type: 'path', name: 'in', value: ['lid://hashA/out.txt']]]))

        expect:
        edgeStrings(LineageStore.locate(tmp).edgesForSession(sid)) == ['A->B'] as Set
    }

    def 'resolves a bare lid://hash reference with no path segment'() {
        given:
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'hashA', taskRun(sid.toString(), 'A'))
        record(store, 'hashB', taskRun(sid.toString(), 'B',
                [[type: 'path', name: 'in', value: 'lid://hashA']]))

        expect:
        edgeStrings(LineageStore.locate(tmp).edgesForSession(sid)) == ['A->B'] as Set
    }

    def 'records an edge from every producer feeding one consumer'() {
        given:
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'hashA', taskRun(sid.toString(), 'A'))
        record(store, 'hashB', taskRun(sid.toString(), 'B'))
        record(store, 'hashC', taskRun(sid.toString(), 'C',
                [[value: 'lid://hashA/a.txt'], [value: 'lid://hashB/b.txt']]))

        expect:
        edgeStrings(LineageStore.locate(tmp).edgesForSession(sid)) == ['A->C', 'B->C'] as Set
    }

    def 'digs LID references out of nested map/list input values'() {
        given: 'the LID is buried inside a nested map within a list'
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'hashA', taskRun(sid.toString(), 'A'))
        record(store, 'hashB', taskRun(sid.toString(), 'B',
                [[type: 'map', value: [nested: [inner: ['lid://hashA/deep.txt']]]]]))

        expect:
        edgeStrings(LineageStore.locate(tmp).edgesForSession(sid)) == ['A->B'] as Set
    }

    def 'ignores inputs that are not LID references'() {
        given: 'B consumes an external file path, not a task output'
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'hashA', taskRun(sid.toString(), 'A'))
        record(store, 'hashB', taskRun(sid.toString(), 'B',
                [[type: 'path', name: 'reads', value: '/data/reads.fastq']]))

        when:
        def edges = LineageStore.locate(tmp).edgesForSession(sid)

        then:
        edges != null
        edges.isEmpty()
    }

    def 'ignores an input LID whose producer is not in this session'() {
        given: 'B references a hash for which no TaskRun exists in the session'
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'hashB', taskRun(sid.toString(), 'B',
                [[value: 'lid://unknownHash/out.txt']]))

        expect: 'the dangling reference yields no edge'
        LineageStore.locate(tmp).edgesForSession(sid).isEmpty()
    }

    def 'strips the task tag from the lineage name down to the process name'() {
        given:
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'hA', taskRun(sid.toString(), 'ALIGN:BWA (sample1)'))
        record(store, 'hB', taskRun(sid.toString(), 'QC:SAMTOOLS (sample1)',
                [[value: 'lid://hA/aln.bam']]))

        expect:
        edgeStrings(LineageStore.locate(tmp).edgesForSession(sid)) == ['ALIGN:BWA->QC:SAMTOOLS'] as Set
    }

    // --- record filtering & resilience --------------------------------------

    def 'ignores non-TaskRun records such as WorkflowRun'() {
        given: 'only a WorkflowRun for the session, no TaskRun'
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'wf', [type: 'WorkflowRun', sessionId: sid.toString(), name: 'run'])

        expect: 'no TaskRun records -> null fall-back signal'
        LineageStore.locate(tmp).edgesForSession(sid) == null
    }

    def 'skips an unparseable record and still reads the valid ones'() {
        given: 'a corrupt .data.json alongside a valid producer/consumer pair'
        def store = newStore()
        def sid = UUID.randomUUID()
        def bad = Files.createDirectories(store.resolve('corrupt'))
        Files.write(bad.resolve('.data.json'), '{ not valid json'.bytes)
        record(store, 'hashA', taskRun(sid.toString(), 'A'))
        record(store, 'hashB', taskRun(sid.toString(), 'B',
                [[value: 'lid://hashA/out.txt']]))

        expect:
        edgeStrings(LineageStore.locate(tmp).edgesForSession(sid)) == ['A->B'] as Set
    }

    def 'skips a TaskRun record with no usable name'() {
        given: 'one nameless TaskRun plus a normal edge'
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'noname', [type: 'TaskRun', sessionId: sid.toString(), input: []])
        record(store, 'hashA', taskRun(sid.toString(), 'A'))
        record(store, 'hashB', taskRun(sid.toString(), 'B',
                [[value: 'lid://hashA/out.txt']]))

        expect: 'the nameless record is dropped; the real edge survives'
        edgeStrings(LineageStore.locate(tmp).edgesForSession(sid)) == ['A->B'] as Set
    }

    // --- lineage/v1beta1 envelope (the shape Nextflow actually writes) -------

    def 'reads the v1beta1 envelope (kind + nested spec), not just the flat shape'() {
        given: 'producer/consumer pair written as v1beta1 records'
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'hashA', taskRunV1(sid.toString(), 'A'))
        record(store, 'hashB', taskRunV1(sid.toString(), 'B',
                [[type: 'path', name: 'in', value: ['lid://hashA/out.txt']]]))

        expect:
        edgeStrings(LineageStore.locate(tmp).edgesForSession(sid)) == ['A->B'] as Set
    }

    def 'ignores a v1beta1 WorkflowRun (kind), returning the fall-back signal'() {
        given: 'only a WorkflowRun envelope for the session, no TaskRun'
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'wf', [version: 'lineage/v1beta1', kind: 'WorkflowRun',
                             spec: [sessionId: sid.toString(), name: 'run']])

        expect:
        LineageStore.locate(tmp).edgesForSession(sid) == null
    }

    def 'reconstructs the rich-report store from real captured lineage records'() {
        given: 'a checked-in fixture of real v1beta1 records from a rich-report run'
        def projectDir = Path.of('src/test/resources/lineage/rich-report')
        def sessionId = UUID.fromString('b6dff190-2703-4c75-8d05-71dc0cb57a76')

        and: 'sanity: the fixture store is present on the classpath source tree'
        assert Files.isDirectory(projectDir.resolve(LineageStore.DEFAULT_DIR))

        when:
        def store = LineageStore.locate(projectDir)
        def edges = store.edgesForSession(sessionId)

        then: 'the authoritative producer -> consumer chain is recovered end to end'
        store != null
        edgeStrings(edges) == [
                'INDEX_REF->ALIGN',
                'ALIGN->MARKDUP',
                'MARKDUP->QC',
                'QC->MULTIQC',
        ] as Set
    }

    def 'reads the Nextflow version and environment from the real captured fixture'() {
        given: 'the same checked-in rich-report lineage fixture'
        def projectDir = Path.of('src/test/resources/lineage/rich-report')
        def sessionId = UUID.fromString('b6dff190-2703-4c75-8d05-71dc0cb57a76')

        when:
        def env = LineageStore.locate(projectDir).environmentForSession(sessionId)

        then: 'the WorkflowRun metadata is parsed straight from real Nextflow output'
        env != null
        env.nextflowVersion == '26.04.1'
        env.nextflowBuild == '12112'
        env.containerEngine == 'docker'
        env.waveEnabled == Boolean.FALSE
        env.fusionEnabled == Boolean.FALSE
    }

    // --- environmentForSession(): Nextflow version & runtime environment -----

    /** A v1beta1 WorkflowRun record carrying a {@code metadata} block. */
    private Map workflowRun(String session, Map metadata) {
        return [version: 'lineage/v1beta1', kind: 'WorkflowRun',
                spec: [sessionId: session, name: 'run', metadata: metadata]]
    }

    def 'environmentForSession returns null for a null session id'() {
        given:
        newStore()

        expect:
        LineageStore.locate(tmp).environmentForSession(null) == null
    }

    def 'environmentForSession returns null when no WorkflowRun matches the session'() {
        given: 'a WorkflowRun for a different session'
        def store = newStore()
        record(store, 'wf', workflowRun(UUID.randomUUID().toString(),
                [nextflow: [version: '26.04.1']]))

        expect:
        LineageStore.locate(tmp).environmentForSession(UUID.randomUUID()) == null
    }

    def 'environmentForSession reads version, build and runtime environment'() {
        given:
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'wf', workflowRun(sid.toString(), [
                nextflow       : [version: '26.04.1', build: 12112],
                containerEngine: 'docker',
                wave           : [enabled: false],
                fusion         : [enabled: true],
        ]))

        when:
        def env = LineageStore.locate(tmp).environmentForSession(sid)

        then:
        env != null
        env.nextflowVersion == '26.04.1'
        env.nextflowBuild == '12112'
        env.containerEngine == 'docker'
        env.waveEnabled == Boolean.FALSE
        env.fusionEnabled == Boolean.TRUE
    }

    def 'environmentForSession selects the WorkflowRun matching the run name'() {
        given: 'two runs of one (resumed) session'
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'wfA', workflowRunNamed(sid.toString(), 'run_a', [nextflow: [version: '25.04.0']]))
        record(store, 'wfB', workflowRunNamed(sid.toString(), 'run_b', [nextflow: [version: '26.04.1']]))
        def ls = LineageStore.locate(tmp)

        expect:
        ls.environmentForSession(sid, 'run_a').nextflowVersion == '25.04.0'
        ls.environmentForSession(sid, 'run_b').nextflowVersion == '26.04.1'
    }

    def 'edgesForSession scopes TaskRuns to the named run'() {
        given:
        def store = newStore()
        def sid = UUID.randomUUID().toString()
        record(store, 'wfA', workflowRunNamed(sid, 'run_a', [:]))
        record(store, 'wfB', workflowRunNamed(sid, 'run_b', [:]))
        record(store, 'a1', taskRunOf(sid, 'A', 'lid://wfA', []))
        record(store, 'a2', taskRunOf(sid, 'B', 'lid://wfA', ['lid://a1/out']))
        record(store, 'b1', taskRunOf(sid, 'A', 'lid://wfB', []))
        record(store, 'b2', taskRunOf(sid, 'C', 'lid://wfB', ['lid://b1/out']))
        def ls = LineageStore.locate(tmp)

        expect:
        edgeStrings(ls.edgesForSession(UUID.fromString(sid), 'run_a')) == ['A->B'] as Set
        edgeStrings(ls.edgesForSession(UUID.fromString(sid), 'run_b')) == ['A->C'] as Set
    }

    private Map workflowRunNamed(String session, String runName, Map metadata) {
        return [version: 'lineage/v1beta1', kind: 'WorkflowRun',
                spec: [sessionId: session, runName: runName, metadata: metadata]]
    }

    private Map taskRunOf(String session, String name, String workflowRun, List input) {
        return [version: 'lineage/v1beta1', kind: 'TaskRun',
                spec: [sessionId: session, name: name, workflowRun: workflowRun, input: input]]
    }

    def 'environmentForSession tolerates missing sub-objects, leaving fields null'() {
        given: 'a WorkflowRun whose metadata has no nextflow/wave/fusion blocks'
        def store = newStore()
        def sid = UUID.randomUUID()
        record(store, 'wf', workflowRun(sid.toString(), [containerEngine: 'singularity']))

        when:
        def env = LineageStore.locate(tmp).environmentForSession(sid)

        then:
        env != null
        env.nextflowVersion == null
        env.nextflowBuild == null
        env.containerEngine == 'singularity'
        env.waveEnabled == null
        env.fusionEnabled == null
    }
}
