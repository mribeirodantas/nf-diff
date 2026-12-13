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

class ReportedVersionsTest extends Specification {
    @TempDir
    Path tmp

    private static ProcessFilter all() { ProcessFilter.of([], []) }

    def 'merged versions preserve unquoted scalars and apply process filters'() {
        given:
        def file = Files.writeString(tmp.resolve('versions.yml'), '''
versions:
  "WF:FOO":
    tool: 1.10
    other: "2.0"
  "WF:BAR":
    tool: 3.0
''')

        when:
        def result = ReportedVersions.read(new RunSnapshot(), file, ProcessFilter.of(['WF:FOO'], []))

        then:
        result.complete
        result.warnings.empty
        result.values == ['WF:FOO': [tool: ['1.10'] as Set, other: ['2.0'] as Set]]
    }

    def 'task discovery retains conflicting versions and marks missing task reports incomplete'() {
        given:
        def first = Files.createDirectories(tmp.resolve('first'))
        def second = Files.createDirectories(tmp.resolve('second'))
        Files.writeString(first.resolve('versions.yml'), 'FOO:\n  tool: "1.0"\n')
        Files.writeString(second.resolve('versions.yml'), 'tool: "2.0"\n')
        def run = new RunSnapshot(tasks: [
                new TaskInfo(process: 'FOO', workdir: first.toString()),
                new TaskInfo(process: 'FOO', workdir: second.toString()),
                new TaskInfo(process: 'FOO', workdir: tmp.resolve('missing').toString()),
                new TaskInfo(process: 'SKIP', workdir: tmp.resolve('missing').toString())])

        when:
        def result = ReportedVersions.read(run, null, ProcessFilter.of(['FOO'], []))

        then:
        !result.complete
        result.values == [FOO: [tool: ['1.0', '2.0'] as Set]]
        result.warnings.size() == 1
        result.warnings[0].contains('FOO: versions.yml')
        !result.warnings[0].contains('SKIP')
    }

    def 'missing invalid and unsafe files are reported as incomplete'() {
        given:
        def file = tmp.resolve('input.yml')
        if( content != null )
            Files.writeString(file, content)

        when:
        def result = ReportedVersions.read(new RunSnapshot(), file, all())

        then:
        !result.complete
        !result.warnings.empty

        where:
        content << [null, '', 'FOO: [', 'FOO:\n  tool: null\n',
                    'FOO:\n  tool: [1, 2]\n', '!!java.net.URL ["https://example.invalid"]']
    }

    def 'duplicate tool values are retained but flagged as incomplete'() {
        given:
        def file = Files.writeString(tmp.resolve('versions.yml'), 'FOO:\n  tool: 1.0\n  tool: 2.0\n')

        when:
        def result = ReportedVersions.read(new RunSnapshot(), file, all())

        then:
        !result.complete
        result.values.FOO.tool == ['1.0', '2.0'] as Set
        result.warnings.any { it.contains('duplicate tool') }
    }

    def 'a task file reporting only another process does not imply complete coverage'() {
        given:
        def work = Files.createDirectories(tmp.resolve('work'))
        Files.writeString(work.resolve('versions.yml'), 'OTHER:\n  tool: 1.0\n')
        def run = new RunSnapshot(tasks: [new TaskInfo(process: 'FOO', workdir: work.toString())])

        when:
        def result = ReportedVersions.read(run, null, ProcessFilter.of(['FOO'], []))

        then:
        !result.complete
        result.values.isEmpty()
        result.warnings.any { it.contains("no versions reported for task process 'FOO'") }
    }

    def 'task versions are read from a complete archive'() {
        given:
        def work = Files.createDirectories(tmp.resolve('work'))
        Files.writeString(work.resolve('versions.yml'), 'FOO:\n  tool: "1.0"\n')
        def store = new ArchiveStore(tmp.resolve('archive'))
        def run = new RunSnapshot(runName: 'run', sessionId: UUID.randomUUID(), status: 'OK',
                tasks: [new TaskInfo(process: 'FOO', name: 'FOO (1)', hash: 'ab/cdef', workdir: work.toString())])
        store.save(run, true)
        Files.delete(work.resolve('versions.yml'))

        when:
        def result = ReportedVersions.read(store.load('run'), null, all())

        then:
        result.complete
        result.values.FOO.tool == ['1.0'] as Set
    }

    def '#issue data does not hide a change in a different fully observed process'() {
        given:
        def aDir = Files.createDirectories(tmp.resolve('a'))
        def bDir = Files.createDirectories(tmp.resolve('b'))
        def barDir = Files.createDirectories(tmp.resolve('bar'))
        Files.writeString(aDir.resolve('versions.yml'), 'FOO: {tool: 1.0}\n')
        Files.writeString(bDir.resolve('versions.yml'), 'FOO: {tool: 2.0}\n')
        Files.writeString(barDir.resolve('versions.yml'), 'BAR: {tool: 1.0}\n')
        def problemA = tmp.resolve('problem-a')
        def problemB = tmp.resolve('problem-b')
        if( issue == 'malformed' ) {
            Files.createDirectories(problemA)
            Files.createDirectories(problemB)
            Files.writeString(problemA.resolve('versions.yml'), 'BAR: [')
            Files.writeString(problemB.resolve('versions.yml'), 'BAR: [')
        }
        def a = ReportedVersions.read(new RunSnapshot(tasks: [
                new TaskInfo(process: 'FOO', workdir: aDir.toString()),
                new TaskInfo(process: 'BAR', workdir: barDir.toString()),
                new TaskInfo(process: 'BAR', workdir: problemA.toString())]), null, all())
        def b = ReportedVersions.read(new RunSnapshot(tasks: [
                new TaskInfo(process: 'FOO', workdir: bDir.toString()),
                new TaskInfo(process: 'BAR', workdir: problemB.toString())]), null, all())

        when:
        def comparison = ReportedVersionComparison.compare(a, b, [:], all())

        then:
        !a.complete && !b.complete
        comparison.hasChanges()
        comparison.entries.collectEntries { [(it.process): it.status] } == [BAR: 'incomplete', FOO: 'changed']

        where:
        issue << ['missing', 'malformed']
    }

    def 'merged versions isolate #issue in #selection process'() {
        given:
        def fileA = Files.writeString(tmp.resolve('a.yml'), "FOO: {tool: 1.0}\nBAR: ${badEntry}\n")
        def fileB = Files.writeString(tmp.resolve('b.yml'), "FOO: {tool: 2.0}\nBAR: ${badEntry}\n")
        def filter = filtered ? ProcessFilter.of(['FOO'], []) : all()
        def a = ReportedVersions.read(new RunSnapshot(), fileA, filter)
        def b = ReportedVersions.read(new RunSnapshot(), fileB, filter)

        when:
        def comparison = ReportedVersionComparison.compare(a, b, [:], filter)

        then:
        a.complete == filtered
        b.complete == filtered
        a.completeFor('FOO') && b.completeFor('FOO')
        a.completeFor('BAR') == filtered
        b.completeFor('BAR') == filtered
        a.warnings.empty == filtered
        b.warnings.empty == filtered
        comparison.entries.find { it.process == 'FOO' }.status == 'changed'
        comparison.entries.findAll { it.process == 'BAR' }.every { it.status == 'incomplete' }
        comparison.hasChanges()

        where:
        [issue, badEntry, selection, filtered] << [
                ['invalid tool', '{tool: null}', 'selected', false],
                ['partially invalid tools', '{tool: 1, bad: null}', 'selected', false],
                ['invalid process mapping', 'null', 'selected', false],
                ['duplicate tool', '{tool: 1, tool: 2}', 'selected', false],
                ['invalid tool', '{tool: null}', 'excluded', true],
                ['partially invalid tools', '{tool: 1, bad: null}', 'excluded', true],
                ['invalid process mapping', 'null', 'excluded', true],
                ['duplicate tool', '{tool: 1, tool: 2}', 'excluded', true],
        ]
    }

    def 'unidentifiable malformed merged process leaves all processes incomplete'() {
        given:
        def file = Files.writeString(tmp.resolve('versions.yml'), 'FOO: {tool: 1.0}\n? [BAR]\n: {tool: 1.0}\n')

        when:
        def result = ReportedVersions.read(new RunSnapshot(), file, ProcessFilter.of(['FOO'], []))

        then:
        !result.complete
        !result.completeFor('FOO')
        result.warnings
    }

    def 'missing versions are incomplete rather than a reported change'() {
        given:
        def work = Files.createDirectories(tmp.resolve('work'))
        Files.writeString(work.resolve('versions.yml'), 'FOO: {tool: 1.0}\n')
        def a = ReportedVersions.read(new RunSnapshot(tasks: [
                new TaskInfo(process: 'FOO', workdir: work.toString())]), null, all())
        def b = ReportedVersions.read(new RunSnapshot(tasks: [
                new TaskInfo(process: 'FOO', workdir: tmp.resolve('missing').toString())]), null, all())

        when:
        def comparison = ReportedVersionComparison.compare(a, b, [:], all())

        then:
        !comparison.hasChanges()
        comparison.entries*.status == ['incomplete']
        comparison.entries[0].versionsA == ['1.0']
        comparison.entries[0].versionsB == []
    }

    def 'missing data remains incomplete across process renames'() {
        given:
        def work = Files.createDirectories(tmp.resolve('work'))
        Files.writeString(work.resolve('versions.yml'), 'NEW: {tool: 2.0}\n')
        def filter = ProcessFilter.of(['NEW'], [])
        def a = ReportedVersions.read(new RunSnapshot(tasks: [
                new TaskInfo(process: 'OLD', workdir: tmp.resolve('missing').toString())]), null,
                filter.withAliases(['OLD': 'NEW']))
        def b = ReportedVersions.read(new RunSnapshot(tasks: [
                new TaskInfo(process: 'NEW', workdir: work.toString())]), null, filter)

        when:
        def comparison = ReportedVersionComparison.compare(a, b, ['OLD': 'NEW'], filter)

        then:
        !comparison.hasChanges()
        comparison.entries*.status == ['incomplete']
        !comparison.entries[0].completeA
    }
}
