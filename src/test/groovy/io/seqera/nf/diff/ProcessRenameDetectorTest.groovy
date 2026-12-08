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

import spock.lang.Specification

class ProcessRenameDetectorTest extends Specification {

    private static TaskInfo task(String process, String tag, String script, String container = 'quay.io/biocontainers/tool:1.0') {
        new TaskInfo(process: process, name: "${process} (${tag})".toString(), tag: tag, script: script, container: container)
    }

    private static List<TaskInfo> tasks(String process, Map<String,String> scriptByTag, String container = 'quay.io/biocontainers/tool:1.0') {
        scriptByTag.collect { tag, script -> task(process, tag, script, container) }
    }

    private static RunSnapshot snap(List<TaskInfo> tasks) {
        new RunSnapshot(runName: 'r', sessionId: UUID.randomUUID(), tasks: tasks)
    }

    /** nf-core style script: one command line plus a versions.yml block naming the process. */
    private static String nfcore(String process, String command) {
        """\
${command}
cat <<-END_VERSIONS > versions.yml
"${process}":
    samtools: \$(samtools --version | head -1 | sed 's/samtools //')
END_VERSIONS
""".stripIndent()
    }

    def 'a punctuation-only rename with identical scripts is detected'() {
        given:
        def a = snap(tasks('EXAMPLEFOO', [s1: 'foo s1.txt', s2: 'foo s2.txt']))
        def b = snap(tasks('EXAMPLE_FOO', [s1: 'foo s1.txt', s2: 'foo s2.txt']))

        when:
        def renames = new ProcessRenameDetector().detect(a, b)

        then:
        renames.size() == 1
        renames[0].from == 'EXAMPLEFOO'
        renames[0].to == 'EXAMPLE_FOO'
        renames[0].evidence[0] == 'identical script in 2 matched task(s)'
        renames[0].evidence.contains('same tags (2)')
        renames[0].evidence.contains('same task count (2)')
        renames[0].evidence.contains('same container/Conda environment')
    }

    def 'a rename to an unrelated name is detected when the work is identical'() {
        given:
        def a = snap(tasks('WF:ALIGN', [s1: 'bwa mem ref.fa s1.fq']))
        def b = snap(tasks('WF:MAP_READS', [s1: 'bwa mem ref.fa s1.fq']))

        expect:
        new ProcessRenameDetector().detect(a, b)*.to == ['WF:MAP_READS']
    }

    def 'the process name inside the script is masked, so versions.yml blocks still match'() {
        given:
        def a = snap(tasks('NFCORE:SAMTOOLSSORT', [s1: nfcore('NFCORE:SAMTOOLSSORT', 'samtools sort s1.bam')]))
        def b = snap(tasks('NFCORE:SAMTOOLS_SORT', [s1: nfcore('NFCORE:SAMTOOLS_SORT', 'samtools sort s1.bam')]))

        when:
        def renames = new ProcessRenameDetector().detect(a, b)

        then:
        renames*.from == ['NFCORE:SAMTOOLSSORT']
        renames[0].evidence[0].startsWith('identical script')
    }

    def 'a rename that also tweaked the script is detected when the names are similar'() {
        given: 'one of five lines changed'
        def before = 'set -e\nfoo --in s1.txt\nfoo --stats\nfoo --report\necho done'
        def after  = 'set -e\nfoo --in s1.txt --fast\nfoo --stats\nfoo --report\necho done'
        def a = snap(tasks('EXAMPLEFOO', [s1: before]))
        def b = snap(tasks('EXAMPLE_FOO', [s1: after]))

        when:
        def renames = new ProcessRenameDetector().detect(a, b)

        then:
        renames*.to == ['EXAMPLE_FOO']
        renames[0].evidence[0] == 'scripts 94% similar across 1 matched task(s)'
    }

    def 'processes sharing only boilerplate are not paired: SAMTOOLS_SORT removed, SAMTOOLS_INDEX added'() {
        given: 'same container, tags and task count; only the command line differs'
        def a = snap(tasks('SAMTOOLS_SORT', [s1: nfcore('SAMTOOLS_SORT', 'samtools sort s1.bam')]))
        def b = snap(tasks('SAMTOOLS_INDEX', [s1: nfcore('SAMTOOLS_INDEX', 'samtools index s1.bam')]))

        expect:
        new ProcessRenameDetector().detect(a, b).isEmpty()
    }

    def 'a rename that also changed the tag and a file name in the script is detected'() {
        given: 'nf-core/rnavar 1.2.3 -> 1.3.0, with the one-line scripts Nextflow cached'
        def a = snap([task('PREPARE_GENOME:REMOVE_UNKNOWN_REGIONS', 'genome',
                'remove_unknown_regions.py exome.bed genome.dict genome.exon.bed', 'quay.io/biocontainers/python:3.8.3')])
        def b = snap([task('PREPARE_GENOME:REMOVEUNKNOWNREGIONS', 'testdata.nf-core.rnavar',
                'remove_unknown_regions.py exome.bed genome.dict testdata.nf-core.rnavar.exon.bed', 'quay.io/biocontainers/python:3.8.3')])

        when:
        def renames = new ProcessRenameDetector().detect(a, b)

        then:
        renames.size() == 1
        renames[0].from == 'PREPARE_GENOME:REMOVE_UNKNOWN_REGIONS'
        renames[0].to == 'PREPARE_GENOME:REMOVEUNKNOWNREGIONS'
        renames[0].evidence[0] == 'scripts 90% similar across 1 matched task(s)'
        renames[0].evidence.contains('same container/Conda environment')
        !renames[0].evidence.any { it.contains('tags') }
    }

    def 'with every tag changed, each task is paired with its most similar script'() {
        given: 'three tasks whose tags were all renamed; each six-line script changed its output name'
        def script = { String sample, String out ->
            ["set -e", "foo --in ${sample}.fq", "foo --qc ${sample}.fq", "sort tmp", "gzip tmp", "mv tmp.gz ${out}.gz"].join('\n')
        }
        def a = snap(tasks('EXAMPLEFOO', [s1: script('s1', 's1'), s2: script('s2', 's2'), s3: script('s3', 's3')]))
        def b = snap(tasks('EXAMPLE_FOO', [x1: script('s1', 'x1'), x2: script('s2', 'x2'), x3: script('s3', 'x3')]))

        when:
        def renames = new ProcessRenameDetector().detect(a, b)

        then: 'each script pairs with its own sample (5 of 6 lines shared, the 6th one character off)'
        renames.collect { "${it.from}->${it.to}".toString() } == ['EXAMPLEFOO->EXAMPLE_FOO']
        renames[0].evidence[0] == 'scripts 99% similar across 3 matched task(s)'
    }

    def 'boilerplate alone does not pair processes whose tags also changed'() {
        given: 'SAMTOOLS_SORT removed, SAMTOOLS_INDEX added, with different tags'
        def a = snap(tasks('SAMTOOLS_SORT', [s1: nfcore('SAMTOOLS_SORT', 'samtools sort s1.bam')]))
        def b = snap(tasks('SAMTOOLS_INDEX', [x1: nfcore('SAMTOOLS_INDEX', 'samtools index x1.bam')]))

        expect:
        new ProcessRenameDetector().detect(a, b).isEmpty()
    }

    def 'unrelated scripts with changed tags are not a rename, even with a near-identical name'() {
        given:
        def a = snap(tasks('EXAMPLEFOO', [s1: 'foo s1.txt\ngzip s1.txt']))
        def b = snap(tasks('EXAMPLE_FOO', [x1: 'bar x1.csv\nzip x1.csv']))

        expect:
        new ProcessRenameDetector().detect(a, b).isEmpty()
    }

    def 'different scripts are never a rename, even with a near-identical name'() {
        given:
        def a = snap(tasks('EXAMPLEFOO', [s1: 'foo s1.txt']))
        def b = snap(tasks('EXAMPLE_FOO', [s1: 'bar s1.txt']))

        expect:
        new ProcessRenameDetector().detect(a, b).isEmpty()
    }

    def 'identical scripts alone are not enough without a corroborating signal'() {
        given: 'different tags, counts, containers and names'
        def a = snap([task('ALPHA', 'x1', 'echo hi', 'img:1')])
        def b = snap([task('ZULU', 'y1', 'echo hi', 'img:2'), task('ZULU', 'y2', 'echo hi', 'img:2')])

        expect:
        new ProcessRenameDetector().detect(a, b).isEmpty()
    }

    def 'each process is paired at most once, best match first'() {
        given: 'FOOONE could pair with either added process; FOO_ONE matches it more closely'
        def a = snap(tasks('FOOONE', [s1: 'foo s1', s2: 'foo s2']))
        def b = snap(tasks('FOO_ONE', [s1: 'foo s1', s2: 'foo s2']) +
                tasks('OTHER', [s1: 'foo s1', s2: 'foo s2'], 'img:other'))

        expect:
        new ProcessRenameDetector().detect(a, b).collect { "${it.from}->${it.to}".toString() } == ['FOOONE->FOO_ONE']
    }

    def 'without recorded scripts a rename needs a similar name, same count and same tags'() {
        given:
        def a = snap(tasks('EXAMPLEFOO', [s1: null, s2: null]))
        def b = snap(tasks(name, [s1: null, s2: null]))

        expect:
        new ProcessRenameDetector().detect(a, b).size() == expected

        where:
        name          | expected
        'EXAMPLE_FOO' | 1
        'UNRELATED'   | 0
    }

    def 'processes present in both runs are never considered'() {
        given:
        def a = snap(tasks('FOO', [s1: 'x']) + tasks('BAR', [s1: 'y']))
        def b = snap(tasks('FOO', [s1: 'x']))

        expect:
        new ProcessRenameDetector().detect(a, b).isEmpty()
    }

    def 'lineSimilarity counts shared lines, and changed lines by their characters'() {
        expect:
        ProcessRenameDetector.lineSimilarity('a\nb', 'a\nb') == 1.0d
        ProcessRenameDetector.lineSimilarity('sort x\ngzip out', 'sort x\ntar -xf in.tar') == 0.5d
        Math.abs(ProcessRenameDetector.lineSimilarity('mv tmp a1.gz', 'mv tmp b1.gz') - 11 / 12d) < 1e-9
        ProcessRenameDetector.lineSimilarity('echo hello', 'tar -czf x') == 0.0d
    }

    def 'charSimilarity is one minus the edit distance over the longer length'() {
        expect:
        ProcessRenameDetector.charSimilarity('abc', 'abc') == 1.0d
        ProcessRenameDetector.charSimilarity('abcd', 'abed') == 0.75d
        ProcessRenameDetector.charSimilarity('a', 'abcdefgh') == 0.0d
    }

    def 'nameSimilarity ignores case, punctuation and scope'() {
        expect:
        ProcessRenameDetector.nameSimilarity(a, b) == expected

        where:
        a                | b                    | expected
        'EXAMPLEFOO'     | 'EXAMPLE_FOO'        | 1.0d
        'WF:example-foo' | 'OTHER:EXAMPLE_FOO'  | 1.0d
        'ABCD'           | 'WXYZ'               | 0.0d
    }
}
