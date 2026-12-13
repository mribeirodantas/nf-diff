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

/**
 * Argument-parsing behaviour for the {@code diff} verb, focused on the
 * --format / --fail-on-change options and the format-aware output default.
 */
class DiffCommandTest extends Specification {

    @TempDir
    Path tmp

    private DiffCommand parse(List<String> args) {
        def cmd = new DiffCommand()
        cmd.parse(args)
        return cmd
    }

    def 'defaults to html format and the html output file'() {
        when:
        def cmd = parse(['runA', 'runB'])

        then:
        cmd.format == 'html'
        cmd.outputFile.fileName.toString() == 'nf-diff-report.html'
        !cmd.failOnChange
    }

    def 'json format switches the default output extension'() {
        when:
        def cmd = parse(['runA', 'runB', '--format=json'])

        then:
        cmd.format == 'json'
        cmd.outputFile.fileName.toString() == 'nf-diff-report.json'
    }

    def 'explicit output path is preserved regardless of format'() {
        when:
        def cmd = parse(['runA', 'runB', '--format=json', '--output=custom.out'])

        then:
        cmd.format == 'json'
        cmd.outputFile.fileName.toString() == 'custom.out'
    }

    def 'format value is case-insensitive'() {
        expect:
        parse(['a', 'b', '--format=JSON']).format == 'json'
        parse(['a', 'b', '--format=Html']).format == 'html'
    }

    def 'fail-on-change flag is parsed'() {
        expect:
        parse(['runA', 'runB', '--fail-on-change']).failOnChange
    }

    def 'summary-only defaults off and is parsed from every alias and form'() {
        expect:
        !parse(['runA', 'runB']).summaryOnly
        parse(['runA', 'runB', '--summary-only']).summaryOnly
        parse(['runA', 'runB', '--quiet']).summaryOnly
        parse(['runA', 'runB', '-q']).summaryOnly
        // launcher-injected `--flag true`, inline, and explicit false forms
        parse(['runA', 'runB', '--summary-only', 'true']).summaryOnly
        parse(['runA', 'runB', '--summary-only=true']).summaryOnly
        !parse(['runA', 'runB', '--summary-only=false']).summaryOnly
    }

    def 'outputs-max-lines defaults and is parsed from inline or spaced form'() {
        expect:
        parse(['runA', 'runB']).outputsMaxLines == OutputComparator.DEFAULT_MAX_LINES
        parse(['runA', 'runB', '--outputs-max-lines=50']).outputsMaxLines == 50
        parse(['runA', 'runB', '--outputs-max-lines', '80']).outputsMaxLines == 80
    }

    def 'a non-integer outputs-max-lines is rejected'() {
        when:
        parse(['runA', 'runB', '--outputs-max-lines=lots'])

        then:
        thrown(DiffCommand.UsageException)
    }

    def 'a non-positive outputs-max-lines is rejected'() {
        when:
        parse(['runA', 'runB', '--outputs-max-lines=0'])

        then:
        thrown(DiffCommand.UsageException)
    }

    def 'an unsupported format is rejected'() {
        when:
        parse(['runA', 'runB', '--format=yaml'])

        then:
        thrown(DiffCommand.UsageException)
    }

    def 'lineage-dir flags default to unset'() {
        when:
        def cmd = parse(['runA', 'runB'])

        then:
        cmd.lineageDir == null
        cmd.lineageDirA == null
        cmd.lineageDirB == null
    }

    def 'lineage-dir flags are parsed from inline and spaced forms'() {
        given:
        def shared = Files.createDirectories(tmp.resolve('shared'))
        def a = Files.createDirectories(tmp.resolve('a'))
        def b = Files.createDirectories(tmp.resolve('b'))

        when:
        def cmd = parse(['runA', 'runB', "--lineage-dir=${shared}".toString(),
                         '--lineage-dir-a', a.toString(), "--lineage-dir-b=${b}".toString()])

        then:
        cmd.lineageDir == shared
        cmd.lineageDirA == a
        cmd.lineageDirB == b
    }

    def 'a lineage-dir that is not a directory is rejected'() {
        given:
        def file = Files.write(tmp.resolve('not-a-dir'), 'x'.bytes)

        when:
        parse(['runA', 'runB', "${flag}=${target == 'file' ? file : tmp.resolve('missing')}".toString()])

        then:
        def e = thrown(DiffCommand.UsageException)
        e.message.startsWith(flag)

        where:
        flag              | target
        '--lineage-dir'   | 'missing'
        '--lineage-dir-a' | 'file'
        '--lineage-dir-b' | 'missing'
    }

    def 'cache-dir, config and log flags are parsed for both runs and per run'() {
        given:
        def cache = Files.createDirectories(tmp.resolve('cache'))
        def cacheB = Files.createDirectories(tmp.resolve('cacheB'))
        def cfg = Files.write(tmp.resolve('n.config'), 'x = 1'.bytes)
        def cfgA = Files.write(tmp.resolve('a.config'), 'x = 1'.bytes)
        def log = Files.write(tmp.resolve('run.log'), 'x'.bytes)
        def logB = Files.write(tmp.resolve('b.log'), 'x'.bytes)

        when:
        def cmd = parse(['runA', 'runB', "--cache-dir=${cache}".toString(), '--cache-dir-b', cacheB.toString(),
                         "--config=${cfg}".toString(), "--config-a=${cfgA}".toString(),
                         '--log', log.toString(), "--log-b=${logB}".toString()])

        then:
        cmd.cacheDir == cache && cmd.cacheDirA == null && cmd.cacheDirB == cacheB
        cmd.configFile == cfg && cmd.configFileA == cfgA && cmd.configFileB == null
        cmd.logFile == log && cmd.logFileA == null && cmd.logFileB == logB
    }

    def 'a missing cache-dir, config or log path is rejected'() {
        when:
        parse(['runA', 'runB', "${flag}=${tmp.resolve('missing')}".toString()])

        then:
        def e = thrown(DiffCommand.UsageException)
        e.message.startsWith(flag)

        where:
        flag << ['--cache-dir', '--cache-dir-a', '--cache-dir-b', '--config', '--config-a', '--config-b',
                 '--log', '--log-a', '--log-b']
    }

    def 'config and log must be files, not directories'() {
        when:
        parse(['runA', 'runB', "${flag}=${tmp}".toString()])

        then:
        thrown(DiffCommand.UsageException)

        where:
        flag << ['--config', '--log']
    }

    def '--last cannot be combined with differing per-run cache folders'() {
        given:
        def a = Files.createDirectories(tmp.resolve('ca'))
        def b = Files.createDirectories(tmp.resolve('cb'))

        when:
        new DiffCommand().run(['--last', "--cache-dir-a=${a}".toString(), "--cache-dir-b=${b}".toString()])

        then:
        def e = thrown(DiffCommand.UsageException)
        e.message.contains('--cache-dir-a/--cache-dir-b')
    }

    def 'extra output flags are parsed by format'() {
        when:
        def cmd = parse(['runA', 'runB', '--format=md', '--output-html=r.html', '--output-json', 'r.json'])

        then:
        cmd.extraOutputs == [html: java.nio.file.Paths.get('r.html'), json: java.nio.file.Paths.get('r.json')]
    }

    def 'an extra output cannot be stdout or share a path with another report'() {
        when:
        parse(['runA', 'runB'] + args)

        then:
        def e = thrown(DiffCommand.UsageException)
        e.message.contains(message)

        where:
        args                                                  || message
        ['--output-html=-']                                   || 'cannot write to stdout'
        ['--output=same.md', '--format=md', '--output-html=same.md'] || 'both write to'
        ['--output-json=x', '--output-md=x']                  || 'both write to'
    }

    def 'one run writes the main report and every extra format'() {
        given: 'two archived runs, so the diff needs no Nextflow cache'
        def archive = tmp.resolve('archive')
        def store = new ArchiveStore(archive)
        ['run_one', 'run_two'].eachWithIndex { String name, int i ->
            def snap = new RunSnapshot(runName: name, sessionId: UUID.randomUUID(), status: 'OK',
                    command: 'nextflow run main.nf', timestamp: new Date())
            snap.tasks = [new TaskInfo(process: 'FOO', name: 'FOO (1)', exit: '0', status: 'COMPLETED',
                    hash: "ab/${i}", script: "echo ${i}")]
            store.save(snap, false)
        }
        def project = Files.createDirectories(tmp.resolve('project'))
        def md = project.resolve('report.md')
        def html = project.resolve('out/report.html')
        def json = project.resolve('report.json')

        when:
        def code = new DiffCommand().run(['run_one', 'run_two', "--dir=${project}".toString(),
                "--archive-dir=${archive}".toString(), '--format=md', "--output=${md}".toString(),
                "--output-html=${html}".toString(), "--output-json=${json}".toString()])

        then: 'each file holds its own format, and the extra one in a new folder is created'
        code == 0
        Files.readString(md).contains('run_one')
        Files.readString(html).startsWith('<!DOCTYPE html>')
        new groovy.json.JsonSlurper().parse(json.toFile()) instanceof Map
    }

    def 'software section compares supplied reported versions for archived runs'() {
        given:
        def archive = tmp.resolve('archive')
        def store = new ArchiveStore(archive)
        ['old', 'new'].eachWithIndex { String name, int i ->
            def snap = new RunSnapshot(runName: name, sessionId: UUID.randomUUID(), status: 'OK',
                    command: 'nextflow run main.nf', timestamp: new Date())
            snap.tasks = [new TaskInfo(process: 'FOO', name: 'FOO (1)', exit: '0', status: 'COMPLETED',
                    hash: "ab/${i}", container: "image:${i}")]
            store.save(snap, false)
        }
        def project = Files.createDirectories(tmp.resolve('project'))
        def oldVersions = Files.writeString(tmp.resolve('old.yml'), 'FOO:\n  tool: "1.0"\n')
        def newVersions = Files.writeString(tmp.resolve('new.yml'), 'FOO:\n  tool: "2.0"\n')
        def output = tmp.resolve('changes.md')
        def jsonOutput = tmp.resolve('changes.json')
        def htmlOutput = tmp.resolve('changes.html')

        when:
        def code = new DiffCommand().run(['old', 'new', "--dir=${project}".toString(),
                "--archive-dir=${archive}".toString(), '--format=md', '--section=software',
                "--versions-a=${oldVersions}".toString(), "--versions-b=${newVersions}".toString(),
                "--output=${output}".toString(), "--output-json=${jsonOutput}".toString(),
                "--output-html=${htmlOutput}".toString()])
        def text = Files.readString(output)

        then:
        code == 0
        text.contains('| `FOO` | `tool` | `1.0` | `2.0` | changed |')
        text.contains('| `FOO` | Container | `image:0` | `image:1` |')
        !text.contains('## Task detail')
        !text.contains('comparison is incomplete')
        new groovy.json.JsonSlurper().parse(jsonOutput.toFile()).reportedVersions.entries[0].status == 'changed'
        Files.readString(htmlOutput).contains('<td>FOO</td><td>tool</td><td>1.0</td><td>2.0</td><td>changed</td>')
    }

    def 'software section rejects incompatible options'() {
        when:
        parse(['a', 'b'] + args)

        then:
        thrown(DiffCommand.UsageException)

        where:
        args << [
                ['--section=software'],
                ['--format=md', '--section=other'],
                ['--format=md', '--section=software', '--summary-only']
        ]
    }

    def 'reported versions are opt-in except for the software section or supplied files'() {
        expect:
        !parse(['a', 'b']).diffVersions
        parse(['a', 'b', '--diff-versions']).diffVersions
        !parse(['a', 'b', '--diff-versions=false']).diffVersions
        parse(['a', 'b', '--format=md', '--section=software']).diffVersions
        parse(['a', 'b', '--format=json', '--versions-a=versions.yml']).diffVersions
    }

    def 'software section writes only Markdown to stdout'() {
        given:
        def archive = tmp.resolve('archive')
        def store = new ArchiveStore(archive)
        ['run_one', 'run_two'].each { String name ->
            store.save(new RunSnapshot(runName: name, sessionId: UUID.randomUUID(), status: 'OK',
                    command: 'nextflow run main.nf', timestamp: new Date()), false)
        }
        def project = Files.createDirectories(tmp.resolve('project'))
        def stdout = new ByteArrayOutputStream()
        def stderr = new ByteArrayOutputStream()
        def oldOut = System.out
        def oldErr = System.err

        when:
        try {
            System.setOut(new PrintStream(stdout))
            System.setErr(new PrintStream(stderr))
            new DiffCommand().run(['run_one', 'run_two', "--dir=${project}".toString(),
                    "--archive-dir=${archive}".toString(), '--format=md', '--section=software', '--output=-'])
        }
        finally {
            System.setOut(oldOut)
            System.setErr(oldErr)
        }

        then:
        stdout.toString('UTF-8').contains('## Software changes\n')
        !stdout.toString('UTF-8').contains('comparison complete')
        stderr.toString('UTF-8').contains('comparison complete')
    }

    def 'a software report cannot overwrite its versions input'() {
        when:
        parse(['a', 'b', '--format=md', '--section=software', '--versions-a=versions.yml',
               '--output=versions.yml'])

        then:
        def e = thrown(DiffCommand.UsageException)
        e.message.contains('overwrite --versions-a')
    }

    def 'a software report cannot overwrite a versions input through a symlink'() {
        given:
        def versions = Files.writeString(tmp.resolve('versions.yml'), 'FOO: {tool: 1}')
        def alias = Files.createSymbolicLink(tmp.resolve('alias.yml'), versions)

        when:
        parse(['a', 'b', '--format=md', '--section=software', "--versions-a=${versions}".toString(),
               "--output=${alias}".toString()])

        then:
        def e = thrown(DiffCommand.UsageException)
        e.message.contains('overwrite --versions-a')
    }

    def 'reported version comparison participates in JSON and fail-on-change only when enabled'() {
        given:
        def archive = tmp.resolve('archive')
        def store = new ArchiveStore(archive)
        ['run_one', 'run_two'].each { String name ->
            store.save(new RunSnapshot(runName: name, sessionId: UUID.randomUUID(), status: 'OK',
                    command: 'nextflow run main.nf', timestamp: new Date(0),
                    tasks: [new TaskInfo(process: 'FOO', name: 'FOO (1)', hash: 'ab/cdef',
                            status: 'COMPLETED', exit: '0', script: 'echo hi')]), false)
        }
        def project = Files.createDirectories(tmp.resolve('project'))
        def oldVersions = Files.writeString(tmp.resolve('old.yml'), 'FOO: {tool: 1.0}\n')
        def newVersions = Files.writeString(tmp.resolve('new.yml'), 'FOO: {tool: 2.0}\n')
        def output = tmp.resolve('result.json')
        def base = ['run_one', 'run_two', "--dir=${project}".toString(), "--archive-dir=${archive}".toString(),
                    '--format=json', "--output=${output}".toString(), '--fail-on-change']

        when: 'the version layer is not requested'
        def baselineCode = new DiffCommand().run(base)
        def baseline = new groovy.json.JsonSlurper().parse(output.toFile())
        then:
        baselineCode == 0
        !baseline.diffVersions
        baseline.reportedVersions == null

        when: 'reported versions are supplied'
        def changedCode = new DiffCommand().run(base + ["--versions-a=${oldVersions}".toString(),
                                                        "--versions-b=${newVersions}".toString()])
        def changed = new groovy.json.JsonSlurper().parse(output.toFile())
        then:
        changedCode == 3
        changed.diffVersions
        !changed.identical
        changed.summary.reportedVersionsChanged == 1
        changed.reportedVersions.entries == [[process: 'FOO', tool: 'tool', versionsA: ['1.0'],
                                               versionsB: ['2.0'], completeA: true, completeB: true, status: 'changed']]

        when: 'the second version file is unavailable'
        def incompleteCode = new DiffCommand().run(base + ["--versions-a=${oldVersions}".toString(),
                                                           "--versions-b=${tmp.resolve('missing.yml')}".toString()])
        def incomplete = new groovy.json.JsonSlurper().parse(output.toFile())
        then:
        incompleteCode == 0
        incomplete.identical
        !incomplete.reportedVersions.completeB
        incomplete.reportedVersions.entries[0].status == 'incomplete'
        incomplete.reportedVersions.warningsB

        when: 'an unrelated process has invalid entries in both merged files'
        Files.writeString(oldVersions, 'FOO: {tool: 1.0}\nBAR: {tool: null}\n')
        Files.writeString(newVersions, 'FOO: {tool: 2.0}\nBAR: {tool: null}\n')
        def partialCode = new DiffCommand().run(base + ["--versions-a=${oldVersions}".toString(),
                                                        "--versions-b=${newVersions}".toString()])
        def partial = new groovy.json.JsonSlurper().parse(output.toFile())
        then:
        partialCode == 3
        !partial.reportedVersions.completeA && !partial.reportedVersions.completeB
        partial.reportedVersions.entries.find { it.process == 'FOO' }.status == 'changed'
    }

    def 'discovered version files cannot be overwritten by main or extra reports'() {
        given:
        def work = Files.createDirectories(tmp.resolve('work'))
        def versions = Files.writeString(work.resolve('versions.yml'), 'FOO: {tool: 1.0}\n')
        def alias = Files.createSymbolicLink(tmp.resolve('alias.yml'), versions)
        def archive = tmp.resolve('archive')
        def store = new ArchiveStore(archive)
        ['run_one', 'run_two'].each { String name ->
            store.save(new RunSnapshot(runName: name, sessionId: UUID.randomUUID(), status: 'OK',
                    command: 'nextflow run main.nf', timestamp: new Date(0),
                    tasks: [new TaskInfo(process: 'FOO', name: 'FOO (1)', hash: 'ab/cdef',
                            status: 'COMPLETED', exit: '0', workdir: work.toString())]), false)
        }
        def project = Files.createDirectories(tmp.resolve('project'))
        def target = symlink ? alias : versions
        def args = ['run_one', 'run_two', "--dir=${project}".toString(), "--archive-dir=${archive}".toString(),
                    '--format=md', '--section=software']
        args += extra ? ["--output=${tmp.resolve('report.md')}".toString(), "--output-html=${target}".toString()]
                      : ["--output=${target}".toString()]

        when:
        new DiffCommand().run(args)

        then:
        def error = thrown(DiffCommand.UsageException)
        error.message.contains('would overwrite reported versions file')
        Files.readString(versions) == 'FOO: {tool: 1.0}\n'
        !Files.exists(tmp.resolve('report.md'))

        where:
        extra | symlink
        false | false
        true  | true
    }

    def 'the space-separated --format form is also accepted'() {
        expect:
        parse(['runA', 'runB', '--format', 'json']).format == 'json'
    }

    def '--last is parsed and needs no positional run identifiers'() {
        when:
        def cmd = parse(['--last'])

        then:
        cmd.last
        cmd.runA == null
        cmd.runB == null
    }

    def '--last combines with other options'() {
        when:
        def cmd = parse(['--last', '--format=json', '--fail-on-change'])

        then:
        cmd.last
        cmd.format == 'json'
        cmd.failOnChange
        cmd.outputFile.fileName.toString() == 'nf-diff-report.json'
    }

    // --- Nextflow `plugin` launcher normalizes forwarded args: bare flags
    //     arrive as `--flag true` and `--opt=val` arrives as `--opt val`. ---

    def 'bare --last as forwarded by the launcher (--last true) needs no positionals'() {
        when:
        def cmd = parse(['--last', 'true'])

        then:
        cmd.last
        cmd.lastBack == 1
        cmd.runA == null
        cmd.runB == null
    }

    def '--last=N as forwarded by the launcher (--last N) sets the offset'() {
        when:
        def cmd = parse(['--last', '2'])

        then:
        cmd.last
        cmd.lastBack == 2
    }

    def 'boolean flags forwarded with an injected true value are parsed'() {
        when:
        def cmd = parse(['--last', 'true', '--fail-on-change', 'true', '--diff-outputs', 'true', '--diff-logs', 'true', '--verbose', 'true'])

        then:
        cmd.last
        cmd.failOnChange
        cmd.diffOutputs
        cmd.diffLogs
        cmd.verbose
        cmd.runA == null
        cmd.runB == null
    }

    def '--diff-all enables all four work-dir layers'() {
        when:
        def cmd = parse(['runA', 'runB', '--diff-all'])

        then:
        cmd.diffOutputs
        cmd.diffLogs
        cmd.diffDag
        cmd.diffInputs
    }

    def '--diff-all=false is a no-op, leaving the layers off'() {
        when:
        def cmd = parse(['runA', 'runB', '--diff-all=false'])

        then:
        !cmd.diffOutputs
        !cmd.diffLogs
        !cmd.diffDag
    }

    def '--diff-all only enables, so a later --diff-dag=false still opts one layer out'() {
        when:
        def cmd = parse(['runA', 'runB', '--diff-all', '--diff-dag=false'])

        then:
        cmd.diffOutputs
        cmd.diffLogs
        !cmd.diffDag
    }

    def '--diff-inputs is off by default, settable, and part of --diff-all'() {
        expect:
        !parse(['runA', 'runB']).diffInputs
        parse(['runA', 'runB', '--diff-inputs']).diffInputs
        parse(['runA', 'runB', '--diff-all']).diffInputs
        !parse(['runA', 'runB', '--diff-all', '--diff-inputs=false']).diffInputs
    }

    def '--last cannot be combined with explicit run identifiers'() {
        when:
        parse(['runA', 'runB', '--last'])

        then:
        thrown(DiffCommand.UsageException)
    }

    def 'two run identifiers are still required without --last'() {
        when:
        parse(['runA'])

        then:
        thrown(DiffCommand.UsageException)
    }

    def '--output=- selects stdout output'() {
        when:
        def cmd = parse(['runA', 'runB', '--output=-'])

        then:
        cmd.toStdout()
        cmd.outputFile.toString() == '-'
    }

    def 'stdout output is preserved even with json format'() {
        when:
        def cmd = parse(['runA', 'runB', '--format=json', '--output=-'])

        then:
        cmd.format == 'json'
        cmd.toStdout()
        cmd.outputFile.toString() == '-'
    }

    def 'a normal output path is not treated as stdout'() {
        expect:
        !parse(['runA', 'runB']).toStdout()
        !parse(['runA', 'runB', '--output=report.html']).toStdout()
    }

    def 'md format switches the default output extension'() {
        when:
        def cmd = parse(['runA', 'runB', '--format=md'])

        then:
        cmd.format == 'md'
        cmd.outputFile.fileName.toString() == 'nf-diff-report.md'
    }

    def 'markdown is accepted as an alias for md'() {
        expect:
        parse(['a', 'b', '--format=markdown']).format == 'md'
        parse(['a', 'b', '--format=Markdown']).format == 'md'
    }

    def '--last accepts an integer back-offset'() {
        when:
        def cmd = parse(['--last=3'])

        then:
        cmd.last
        cmd.lastBack == 3
        cmd.lastBackB == 0
    }

    def '--last=A:B sets both offsets (inline form)'() {
        when:
        def cmd = parse(['--last=2:1'])

        then:
        cmd.last
        cmd.lastBack == 2
        cmd.lastBackB == 1
    }

    def '--last A:B as forwarded space-separated by the launcher sets both offsets'() {
        when:
        def cmd = parse(['--last', '3:1'])

        then:
        cmd.last
        cmd.lastBack == 3
        cmd.lastBackB == 1
    }

    def '--last=A:B allows B=0 (explicit latest)'() {
        when:
        def cmd = parse(['--last=2:0'])

        then:
        cmd.lastBack == 2
        cmd.lastBackB == 0
    }

    def '--last=A:B rejects A <= B'() {
        when:
        parse(['--last=1:2'])

        then:
        thrown(DiffCommand.UsageException)
    }

    def '--last=A:B rejects a non-integer offset'() {
        when:
        parse(['--last=2:x'])

        then:
        thrown(DiffCommand.UsageException)
    }

    def 'bare --last defaults to a back-offset of one'() {
        expect:
        parse(['--last']).lastBack == 1
    }

    def '--last rejects a non-integer value'() {
        when:
        parse(['--last=x'])

        then:
        thrown(DiffCommand.UsageException)
    }

    def '--last rejects a non-positive value'() {
        when:
        parse(['--last=0'])

        then:
        thrown(DiffCommand.UsageException)
    }

    def '--only collects comma-separated globs'() {
        when:
        def cmd = parse(['runA', 'runB', '--only=FOO,BAR:*'])

        then:
        cmd.onlyGlobs == ['FOO', 'BAR:*']
    }

    def '--exclude collects globs and accepts the space-separated form'() {
        when:
        def cmd = parse(['runA', 'runB', '--exclude', 'QC*'])

        then:
        cmd.excludeGlobs == ['QC*']
    }

    def '--only and --exclude can be combined'() {
        when:
        def cmd = parse(['runA', 'runB', '--only=ALIGN:*', '--exclude=*:INDEX'])

        then:
        cmd.onlyGlobs == ['ALIGN:*']
        cmd.excludeGlobs == ['*:INDEX']
    }

    def 'rename detection is on by default and --detect-renames=#value sets it'() {
        expect:
        parse(['runA', 'runB']).detectRenames
        parse(['runA', 'runB', "--detect-renames=${value}".toString()]).detectRenames == expected

        where:
        value   | expected
        'false' | false
        'true'  | true
    }

    def '--outputs-ignore takes comma-separated globs and is repeatable'() {
        when:
        def cmd = parse(['runA', 'runB', '--outputs-ignore=*.html, versions.yml', '--outputs-ignore', 'pipeline_info/'])

        then:
        cmd.outputsIgnore == ['*.html', 'versions.yml', 'pipeline_info/']
    }

    def '--numeric-tolerance parses a number and rejects negatives'() {
        expect:
        parse(['runA', 'runB']).numericTolerance == 0.0d
        parse(['runA', 'runB', '--numeric-tolerance=1e-6']).numericTolerance == 1e-6d

        when:
        parse(['runA', 'runB', '--numeric-tolerance=-1'])

        then:
        thrown(DiffCommand.UsageException)
    }
}
