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

/**
 * Guards the structure and hard invariants of the generated HTML report so
 * future styling/refactoring changes cannot silently break it:
 *  - the document is self-contained apart from its font stylesheets, which come
 *    only from Google Fonts / jsDelivr and fall back to system fonts;
 *  - the brand palette and both themes remain defined;
 *  - the Nextflow attribution line stays in the footer;
 *  - the section/nav skeleton and per-task rendering keep working.
 *
 * These assertions deliberately avoid pinning exact colour hex values so an
 * intentional palette tweak does not require a test rewrite.
 */
class HtmlReportRendererTest extends Specification {

    private TaskInfo task(Map args) {
        def t = new TaskInfo(
                process: args.process as String,
                name: args.name as String,
                hash: args.hash as String,
                status: args.status as String,
                script: args.script as String,
                container: args.container as String )
        t.display = (args.display as Map<String,String>) ?: [:]
        t.raw = (args.raw as Map<String,Object>) ?: [:]
        return t
    }

    private RunSnapshot snap(String name, List<TaskInfo> tasks, String command = null) {
        return new RunSnapshot(
                requestedId: name, runName: name,
                sessionId: UUID.randomUUID(), status: 'OK',
                command: command,
                durationMillis: 1000L, tasks: tasks )
    }

    private DiffResult diffOf(List<TaskInfo> a, List<TaskInfo> b, boolean verbose = false) {
        return new RunComparator(new CompareOptions(showObvious: verbose)).compare(snap('runA', a), snap('runB', b))
    }

    private String render(List<TaskInfo> a, List<TaskInfo> b, boolean verbose = false) {
        return new HtmlReportRenderer().render(diffOf(a, b, verbose))
    }

    def 'reported tool changes appear in the HTML process section'() {
        given:
        def diff = diffOf([task(process: 'FOO', name: 'FOO (1)')], [task(process: 'FOO', name: 'FOO (1)')])
        def a = new ReportedVersions(values: ['FOO': ['tool': ['1.0'] as Set]])
        def b = new ReportedVersions(values: ['FOO': ['tool': ['2.0'] as Set]])
        diff.reportedVersions = ReportedVersionComparison.compare(a, b, [:], ProcessFilter.of([], []))

        when:
        def html = new HtmlReportRenderer().render(diff)

        then:
        html.contains('Reported tool versions')
        html.contains('<td>FOO</td><td>tool</td><td>1.0</td><td>2.0</td><td>changed</td>')
        html.contains('reported tool versions changed')
        !diff.identical
    }

    def 'incomplete reported versions qualify the HTML headline and topbar'() {
        given:
        def diff = diffOf([], [])
        def versionsA = new ReportedVersions(complete: true)
        def versionsB = new ReportedVersions(complete: false, warnings: ['missing versions.yml'])
        diff.reportedVersions = ReportedVersionComparison.compare(versionsA, versionsB, [:], ProcessFilter.of([], []))

        when:
        def html = new HtmlReportRenderer().render(diff)

        then:
        diff.identical
        html.contains('No confirmed differences; reported version comparison incomplete')
        html.contains('>versions incomplete</span>')
        !html.contains('These runs are identical')
    }

    // --------------------------------------------------------- regressions

    def 'renders a regressions section with a nav entry and the flagged metric'() {
        given: 'a task that ran 3x slower between runs'
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', hash: 'h',
                        display: [status: 'COMPLETED', realtime: '10s'], raw: [realtime: 10_000L])],
                [task(process: 'FOO', name: 'FOO (1)', hash: 'h',
                        display: [status: 'COMPLETED', realtime: '30s'], raw: [realtime: 30_000L])] )

        expect: 'a nav link and section anchor exist'
        html.contains('href="#regressions"')
        html.contains('id="regressions"')

        and: 'the regression row surfaces the metric and signed delta'
        html.contains('<h2>Performance')
        html.contains('+200.0%')

        and: 'an A-to-B dumbbell plot leads the section, labelled with the fold change in words'
        html.contains('class="rp-plot"')
        html.contains('class="rp-svg"')
        html.contains('rp-row worse')
        html.contains('3.0× slower')
        html.contains('class="rp-legend"')

        and: 'the threshold and slower/faster colours are never red/green run colours'
        !html.contains('rp-bar')
    }

    def 'a metric that grows from zero is still plotted and labelled (#8)'() {
        given: 'FOO peak RSS grows from 0 (+Infinity) and BAR runs 4x slower (+300%)'
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', hash: 'h1', raw: [peak_rss: 0L]),
                 task(process: 'BAR', name: 'BAR (1)', hash: 'h2', raw: [realtime: 1_000L])],
                [task(process: 'FOO', name: 'FOO (1)', hash: 'h1', raw: [peak_rss: 1024L]),
                 task(process: 'BAR', name: 'BAR (1)', hash: 'h2', raw: [realtime: 4_000L])] )

        expect: 'one plot per metric, each with its own row'
        (html =~ /class="rp-plot"/).size() == 2
        (html =~ /<g class="rp-row /).size() == 2

        and: 'the finite change reads as a fold, the unbounded one in words and as +∞% in the table'
        html.contains('4.0× slower')
        html.contains('heavier, from zero')
        html.contains('+∞%')
    }

    def 'the label always sits next to B, on the side B lands'() {
        given: 'BAR gets 4x slower, BAZ gets 2x faster'
        def html = render(
                [task(process: 'BAR', name: 'BAR (1)', hash: 'h2', raw: [realtime: 1_000L]),
                 task(process: 'BAZ', name: 'BAZ (1)', hash: 'h3', raw: [realtime: 4_000L])],
                [task(process: 'BAR', name: 'BAR (1)', hash: 'h2', raw: [realtime: 4_000L]),
                 task(process: 'BAZ', name: 'BAZ (1)', hash: 'h3', raw: [realtime: 2_000L])] )
        def rows = (html =~ /<g class="rp-row (\w+)">.*?<circle class="rp-b" cx="([\d.]+)".*?<text class="rp-val" x="([\d.]+)"/).collect { [it[1], it[2] as double, it[3] as double] }

        expect: 'slower rows label to the right of B, faster rows to the left'
        rows.size() == 2
        rows.find { it[0] == 'worse' }.with { it[2] > it[1] }
        rows.find { it[0] == 'better' }.with { it[2] < it[1] }
        html.contains('2.0× faster')
    }

    def 'regressions plot is absent when no metric crosses the threshold'() {
        given:
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'x'])],
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'y'])] )

        expect: 'the empty note shows and no plot is emitted'
        html.contains('No task metric')
        !html.contains('class="rp-plot"')
    }

    def 'regressions section shows an empty note when nothing crosses the threshold'() {
        given:
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'x'])],
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'y'])] )

        expect:
        html.contains('id="regressions"')
        html.contains('No task metric')
    }

    // --------------------------------------------------------- nav alerts

    def 'a changed section shows its difference count in the nav'() {
        given: 'two runs whose only task differs in its script (a meaningful change)'
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', hash: 'h1', display: [status: 'COMPLETED', script: 'x'])],
                [task(process: 'FOO', name: 'FOO (1)', hash: 'h2', display: [status: 'COMPLETED', script: 'y'])] )

        expect: 'the Tasks nav link carries its count'
        html.contains('href="#tasks"><span class="nav-label">Tasks</span><span class="nav-count" title="1 difference"><svg class="warn-ico"')

        and: 'sections without differences are grouped at the bottom, without a count'
        html.contains('<div class="sidenav-title">No differences</div>')
        html.contains('href="#metadata" class="same"><span class="nav-label">Metadata</span></a>')

        and: 'Summary (overview) never alerts'
        html.contains('href="#summary" class="active"><span class="nav-label">Summary</span></a>')
    }

    def 'identical runs produce no nav counts'() {
        given: 'two byte-identical tasks (only the always-changing hash differs)'
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', hash: 'h1', display: [status: 'COMPLETED', script: 'x'])],
                [task(process: 'FOO', name: 'FOO (1)', hash: 'h2', display: [status: 'COMPLETED', script: 'x'])] )

        expect: 'no section is flagged'
        !html.contains('class="nav-count"')
    }

    // --------------------------------------------------------- run chips

    def 'run chips carry the run start time, and the Nextflow version when recorded'() {
        given: 'run A recorded a Nextflow version via its lineage store; run B did not'
        def runA = new RunSnapshot(
                requestedId: 'runA', runName: 'runA',
                sessionId: UUID.randomUUID(), status: 'OK',
                timestamp: new Date(1_757_000_000_000L),
                nextflowVersion: '25.04.2', durationMillis: 1000L, tasks: [] )
        def runB = new RunSnapshot(
                requestedId: 'runB', runName: 'runB',
                sessionId: UUID.randomUUID(), status: 'OK',
                timestamp: new Date(1_757_600_000_000L),
                durationMillis: 1000L, tasks: [] )
        def diff = new RunComparator(new CompareOptions()).compare(runA, runB)

        when:
        def html = new HtmlReportRenderer().render(diff)

        then: 'both chips show a formatted start date/time'
        html.contains('<dt>Started</dt>')
        html.count('<dt>Started</dt>') == 2
        html.contains(Format.datetime(runA.timestamp))
        html.contains(Format.datetime(runB.timestamp))

        and: 'the Nextflow row appears only for the run that recorded a version'
        html.contains('<dt>Nextflow</dt>')
        html.count('<dt>Nextflow</dt>') == 1
        html.contains('25.04.2')
    }

    // --------------------------------------------------------- self-contained

    def 'report references no external network assets other than its fonts'() {
        given:
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'echo hi'])],
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'echo bye'])] )

        expect: 'no external scripts, and no stylesheets beyond the font hosts'
        // The footer carries a clickable <a href> to the project repo — that is
        // a link the user chooses to follow, not an asset the browser auto-loads.
        // Strip anchor hrefs before asserting so this guard stays focused on its
        // stated intent: nothing is fetched over the network to render the report.
        // The favicon is likewise embedded as a data: URI, so it is not fetched.
        // The only allowed fetches are the font stylesheets, from the font hosts.
        def fontLinks = (html =~ /<link rel="(?:preconnect|stylesheet)" href="([^"]*)"[^>]*>/).collect { it[1] }
        def assets = html.replaceAll(/<a\b[^>]*>/, '<a>')
                .replaceAll(/<link rel="icon" type="image\/svg\+xml" href="data:[^"]*">/, '')
                .replaceAll(/<link rel="(?:preconnect|stylesheet)" href="[^"]*"[^>]*>/, '')
        !fontLinks.isEmpty()
        fontLinks.every { url -> HtmlReportRenderer.FONT_HOSTS.any { host -> url.startsWith(host + '/') || url == host } }
        !assets.contains('<script src')
        !assets.contains('<link ')
        !assets.contains('http://')
        !assets.contains('https://')
        !assets.contains('@import')

        and: 'CSS and JS are inlined'
        html.contains('<style>')
        html.contains('</style>')
        html.contains('<script>')
    }

    def 'report keeps a system font fallback behind its web fonts'() {
        given:
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED'])],
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED'])] )

        expect: 'the design fonts are named first, the system stacks behind them'
        html.contains('"Mona Sans"')
        html.contains('"Monaspace Argon"')
        html.contains('-apple-system')
        html.contains('ui-monospace')

        and: 'no fonts are embedded in the file itself'
        !html.contains('@font-face')
    }

    // --------------------------------------------------------------- palette

    def 'report defines the brand palette and both themes'() {
        given:
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED'])],
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED'])] )

        expect: 'a --brand accent plus the A/B accent variables exist'
        html.contains('--brand:')
        html.contains('--a:')
        html.contains('--b:')
        html.contains('--a2:')
        html.contains('--b2:')

        and: 'both a dark (default) and a light theme are present'
        html.contains(':root{')
        html.contains('html[data-theme="light"]')

        and: 'the theme toggle control is rendered'
        html.contains('id="theme-toggle"')

        and: 'run colours are always the colour-blind-safe pair, so there is no palette toggle'
        !html.contains('id="cvd-toggle"')
        !html.contains('data-cvd')
    }

    // ----------------------------------------------------------- attribution

    def 'footer carries the Nextflow attribution line'() {
        given:
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED'])],
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED'])] )

        expect:
        html.contains('Generated by')
        html.contains('foot-sub')
        html.contains('Compares run history and cache produced by')
        html.contains('<strong>Nextflow</strong>')
    }

    // ------------------------------------------------------------- structure

    def 'report renders the full section and nav skeleton'() {
        given:
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'echo hi'])],
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'echo hi'])] )

        expect: 'valid document shell'
        html.startsWith('<!DOCTYPE html>')
        html.trim().endsWith('</html>')

        and: 'each section and its matching nav anchor exist'
        ['summary', 'metadata', 'params', 'processes', 'tasks'].every { id ->
            html.contains("id=\"${id}\"") && html.contains("href=\"#${id}\"")
        }
    }

    // ------------------------------------------------------ per-task content

    def 'changed task renders a script diff in both layouts with word-level marks'() {
        given:
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'echo hi'])],
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'echo bye'])] )

        expect: 'inline and side-by-side panes, and the layout switch'
        html.contains('class="dv-inline code"')
        html.contains('class="dv-split code"')
        html.contains('data-layout="split"')
        html.contains('class="pill changed"')

        and: 'only the changed word is marked'
        html.contains('echo <mark>hi</mark>')
        html.contains('echo <mark>bye</mark>')
    }

    def 'only-in-A and only-in-B tasks render solo notes'() {
        given:
        def html = render(
                [task(process: 'GONE', name: 'GONE (1)', display: [status: 'COMPLETED'])],
                [task(process: 'NEW', name: 'NEW (1)', display: [status: 'COMPLETED'])] )

        expect:
        html.contains('Only present in Run A')
        html.contains('Only present in Run B')
        html.contains('class="pill removed"')
        html.contains('class="pill added"')
    }

    def 'identical runs render the identical verdict'() {
        given:
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'echo hi'])],
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'echo hi'])] )

        expect:
        html.contains('verdict same')
        html.contains('identical')
    }

    def 'default mode shows the meaningful-only mode note; verbose omits it'() {
        given: 'tasks differing only in always-changing fields'
        def a = [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', realtime: '10s', workdir: '/w/a'])]
        def b = [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', realtime: '99s', workdir: '/w/b'])]

        expect: 'default mode explains the meaningful-only filtering'
        render(a, b, false).contains('Fields that always change')

        and: 'verbose mode drops the note and flags the change'
        !render(a, b, true).contains('Fields that always change')
    }

    // ------------------------------------------------------------------ dag

    private DiffResult.DagEdgeDiff edge(String from, String to, DiffResult.Kind kind) {
        return new DiffResult.DagEdgeDiff(
                edge: new DiffResult.DagEdge(from: from, to: to), kind: kind )
    }

    def 'dag diagram renders a colour-coded, self-contained node-link SVG'() {
        given: 'a union DAG where ALIGN->QC was rerouted through a new MARKDUP'
        def edges = [
                edge('INDEX', 'ALIGN',   DiffResult.Kind.UNCHANGED),
                edge('ALIGN', 'MARKDUP', DiffResult.Kind.ADDED),
                edge('MARKDUP', 'QC',    DiffResult.Kind.ADDED),
                edge('ALIGN', 'QC',      DiffResult.Kind.REMOVED) ]

        when:
        def svg = new HtmlReportRenderer().dagSvg(edges)

        then: 'an inline SVG with a legend is produced (no external assets)'
        svg.contains('<svg')
        svg.contains('class="dag-graph"')
        svg.contains('dag-legend')
        !svg.contains('http://')
        !svg.contains('https://')

        and: 'every node appears, with the new process outlined as added'
        ['INDEX', 'ALIGN', 'MARKDUP', 'QC'].every { svg.contains(">${it}<") }
        svg.contains('class="dag-node add"')

        and: 'edges are classed by status, added solid / removed dashed'
        svg.contains('class="dag-edge add"')
        svg.contains('class="dag-edge rem"')
        svg.contains('class="dag-edge eq"')
    }

    def 'dag diagram is empty when there are no edges'() {
        expect:
        new HtmlReportRenderer().dagSvg([]) == ''
    }

    def 'per-run dag view omits the added/removed diff legend'() {
        given: 'a small union DAG'
        def edges = [
                edge('INDEX', 'ALIGN', DiffResult.Kind.UNCHANGED),
                edge('ALIGN', 'QC',    DiffResult.Kind.UNCHANGED) ]

        when: 'rendered as a neutral single-run view (diffLegend = false)'
        def svg = new HtmlReportRenderer().dagSvg(edges, false)

        then: 'the graph and nodes are still drawn'
        svg.contains('<svg')
        svg.contains('class="dag-graph"')
        ['INDEX', 'ALIGN', 'QC'].every { svg.contains(">${it}<") }

        and: 'but the before/after diff legend is dropped'
        !svg.contains('dag-legend')
        !svg.contains('Added in B')
        !svg.contains('Removed (only in A)')

        and: 'the union view keeps the legend'
        new HtmlReportRenderer().dagSvg(edges).contains('dag-legend')
    }

    def 'dag nodes are labelled by short name, with the scope below the shared prefix'() {
        given: 'nf-core style names that all share the NFCORE_X prefix'
        def edges = [
                edge('NFCORE_X:PREP:GUNZIP', 'NFCORE_X:MAIN:ALIGN:STAR_ALIGN', DiffResult.Kind.UNCHANGED),
                edge('NFCORE_X:MAIN:ALIGN:STAR_ALIGN', 'NFCORE_X:MAIN:MULTIQC', DiffResult.Kind.ADDED) ]

        when:
        def svg = new HtmlReportRenderer().dagSvg(edges)

        then: 'the short names are the node labels'
        ['GUNZIP', 'STAR_ALIGN', 'MULTIQC'].every { svg.contains(">${it}<") }

        and: 'the scope goes on a second line, without the shared prefix'
        svg.contains('class="dag-scope"')
        svg.contains('>MAIN:ALIGN<')
        svg.contains('>PREP<')
        !(svg =~ /<text[^>]*>NFCORE_X/)

        and: 'the full name stays in the tooltip'
        svg.contains('<title>NFCORE_X:MAIN:ALIGN:STAR_ALIGN</title>')
    }

    def 'scope helpers keep at least the process name'() {
        expect:
        HtmlReportRenderer.shortName('A:B:C') == 'C'
        HtmlReportRenderer.shortName('C') == 'C'
        HtmlReportRenderer.commonScopeDepth(['W:S:P', 'W:S:Q']) == 2
        HtmlReportRenderer.commonScopeDepth(['W:S:P', 'W:T:Q']) == 1
        HtmlReportRenderer.commonScopeDepth(['P', 'W:Q']) == 1
        HtmlReportRenderer.commonScopeDepth(['P', 'Q']) == 0
        HtmlReportRenderer.scopeOf('W:S:P', 1) == 'S'
        HtmlReportRenderer.scopeOf('W:P', 1) == ''
    }

    def 'dag svg is drawn at its natural size, with zoom controls and trace hooks'() {
        given:
        def edges = [
                edge('INDEX', 'ALIGN', DiffResult.Kind.UNCHANGED),
                edge('ALIGN', 'QC',    DiffResult.Kind.ADDED) ]

        when:
        def svg = new HtmlReportRenderer().dagSvg(edges)

        then: 'the toolbar is hidden until the script reveals it'
        svg.contains('<div class="dag-tools" hidden>')
        svg.contains('data-z="fit"')

        and: 'nodes and edges carry the indices the trace script reads'
        svg.contains('class="dag-node eq" data-n="0"')
        svg =~ /class="dag-edge add" data-f="\d+" data-t="\d+"/

        and: 'a small graph has no changes-only view'
        !svg.contains('data-v="focus"')
    }

    def 'changes-only view keeps changed wiring and folds runs of unchanged processes'() {
        given: 'a long unchanged chain P1..P8, a changed edge at its end, and an unrelated pair'
        def edges = (1..7).collect { edge("P${it}".toString(), "P${it + 1}".toString(), DiffResult.Kind.UNCHANGED) }
        edges << edge('P8', 'NEW', DiffResult.Kind.ADDED)
        edges << edge('P7', 'P9', DiffResult.Kind.REMOVED)
        edges << edge('X1', 'X2', DiffResult.Kind.UNCHANGED)

        when:
        def focus = HtmlReportRenderer.focusView(edges)

        then: 'the endpoints of changed edges are kept and P1..P6 fold into one node'
        def folds = focus.folds as Map<String, List<String>>
        folds.size() == 1
        folds.values().first().toSet() == ['P1', 'P2', 'P3', 'P4', 'P5', 'P6'].toSet()
        def names = (focus.edges as List<DiffResult.DagEdgeDiff>).collectMany { [it.from(), it.to()] }.toSet()
        names.containsAll(['P7', 'P8', 'P9', 'NEW'])
        !names.contains('P3')

        and: 'the fold is wired into the kept process it feeds'
        (focus.edges as List<DiffResult.DagEdgeDiff>).any { it.from() == folds.keySet().first() && it.to() == 'P7' }

        and: 'the unrelated pair is dropped and counted'
        !names.contains('X1')
        focus.hidden == 2

        when: 'the union view is rendered'
        def svg = new HtmlReportRenderer().dagSvg(edges)

        then: 'both views are present; only the full one shows without JS'
        svg.contains('data-view="full" viewBox')
        svg.contains('data-view="focus" hidden')
        svg.contains('class="dag-node eq fold"')
        svg.contains('>6 unchanged<')
        svg.contains('2 processes not connected to a change are hidden')
    }

    def 'changes-only view never folds two processes joined through a changed one'() {
        given: 'U1 feeds U2 directly and also through the changed K'
        def edges = [
                edge('U0', 'U1', DiffResult.Kind.UNCHANGED),
                edge('U1', 'K',  DiffResult.Kind.UNCHANGED),
                edge('K',  'U2', DiffResult.Kind.UNCHANGED),
                edge('U1', 'U2', DiffResult.Kind.UNCHANGED),
                edge('K',  'N',  DiffResult.Kind.ADDED) ] +
                (2..6).collect { edge("U${it}".toString(), "U${it + 1}".toString(), DiffResult.Kind.UNCHANGED) }

        when:
        def focus = HtmlReportRenderer.focusView(edges)

        then: 'U1 and U2 land in different folds, so no fold both feeds and follows K'
        def folds = focus.folds as Map<String, List<String>>
        !folds.values().any { it.containsAll(['U1', 'U2']) }
        folds.values().any { it.toSet() == ['U0', 'U1'].toSet() }
        folds.values().any { it.toSet() == ['U2', 'U3', 'U4', 'U5', 'U6', 'U7'].toSet() }
    }

    // -------------------------------------------------------------- config

    private DiffResult.FieldDiff cfg(String key, String a, String b) {
        return new DiffResult.FieldDiff(field: key, valueA: a, valueB: b)
    }

    private List<DiffResult.FieldDiff> sampleConfig() {
        return [
                cfg('process.cpus',    '1',   '1'),      // unchanged (context)
                cfg('process.memory',  '1.GB', '2.GB'),  // changed both sides
                cfg('docker.enabled',  'true', null),    // only in Run A
                cfg('conda.enabled',   null,  'true') ]  // only in Run B
    }

    def 'resolved-config section shows changed keys as a diff and folds identical keys'() {
        given: 'a diff whose config layer carries changed and side-only keys'
        def t = task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'x'])
        def diff = new RunComparator().compare(snap('runA', [t]), snap('runB', [t]))
        diff.config = sampleConfig()

        when:
        def html = new HtmlReportRenderer().render(diff)

        then: 'the config section offers the inline / side-by-side switch'
        def section = html.substring(html.indexOf('id="config"'), html.indexOf('id="processes"'))
        section.contains('data-layout="inline"')
        section.contains('class="dv"')

        and: 'changed keys are diffed with the changed word marked'
        section.contains('process.memory = <mark>1</mark>.GB')
        section.contains('process.memory = <mark>2</mark>.GB')

        and: 'identical keys are folded underneath'
        section.contains('1 identical key')
    }

    def 'full config diff keeps unchanged keys as context; changed-only drops them'() {
        given:
        def renderer = new HtmlReportRenderer()
        def config = sampleConfig()

        when: 'the full unified diff (context on)'
        def full = renderer.configDiffPanel(config, false)

        then: 'unchanged keys appear as context (eq) lines'
        full.contains('class="cl eq"')
        full.contains('process.cpus = 1')

        and: 'changed keys produce a - (Run A) then + (Run B) pair'
        full.contains('class="cl del"')
        full.contains('process.memory = <mark>1</mark>.GB')
        full.contains('class="cl ins"')
        full.contains('process.memory = <mark>2</mark>.GB')

        and: 'side-only keys produce a lone -/+ line'
        full.contains('docker.enabled = true')
        full.contains('conda.enabled = true')

        when: 'the changed-only view (context off)'
        def changed = renderer.configDiffPanel(config, true)

        then: 'the changes remain but the unchanged context is gone'
        changed.contains('process.memory = <mark>2</mark>.GB')
        !changed.contains('class="cl eq"')
        !changed.contains('process.cpus = 1')
    }

    def 'config diff shows an empty note when nothing changed'() {
        given:
        def renderer = new HtmlReportRenderer()
        def config = [cfg('process.cpus', '1', '1')]

        expect: 'the changed-only view reports no differences'
        renderer.configDiffPanel(config, true).contains('No configuration differences')
    }

    // --------------------------------------------------------------- params

    def 'params section renders flags parsed from the launch command'() {
        given:
        def t = task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED', script: 'x'])
        def diff = new RunComparator().compare(
                snap('runA', [t], 'nextflow run main.nf -profile docker --genome GRCh38'),
                snap('runB', [t], 'nextflow run main.nf -profile test --genome GRCh38') )

        when:
        def html = new HtmlReportRenderer().render(diff)

        then: 'both flags are listed with their per-run values'
        html.contains('-profile')
        html.contains('docker')
        html.contains('test')
        html.contains('--genome')
    }

    def 'params section shows an explicit note when no command was recorded'() {
        given:
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED'])],
                [task(process: 'FOO', name: 'FOO (1)', display: [status: 'COMPLETED'])] )

        expect:
        html.contains('No command-line parameters were recorded')
    }

    // -------------------------------------------------------------- escaping

    def 'task values are HTML-escaped'() {
        given:
        def html = render(
                [task(process: '<script>', name: 'X (1)', display: [status: 'COMPLETED', script: 'a'])],
                [task(process: '<script>', name: 'X (1)', display: [status: 'COMPLETED', script: 'b'])] )

        expect: 'the injected markup is escaped, not emitted raw'
        html.contains('&lt;script&gt;')
        !html.contains('<script>a')
    }

    // ------------------------------------------------- review fixes (PR 60)

    private static String plain(String html) { html.replaceAll(/<[^>]+>/, '') }

    def 'markPair does not repeat a value that is the other one\'s prefix or suffix'() {
        expect:
        plain(HtmlReportRenderer.markPair(a, b)[0]) == a
        plain(HtmlReportRenderer.markPair(a, b)[1]) == b

        where:
        a          | b
        'results/' | 'results/run2'
        '/x'       | 'y/x'
        'a:1'      | 'a:2'
    }

    def 'md keeps ** inside code spans and still renders bold outside them'() {
        when:
        def out = HtmlReportRenderer.md('matching `**/tmp`, `**/cache` never count, see **identical**')

        then:
        out == 'matching <code>**/tmp</code>, <code>**/cache</code> never count, see <strong>identical</strong>'
    }

    def 'in a resumed session the summary says how many tasks were recomputed'() {
        given:
        def diff = diffOf([task(process: 'FOO', name: 'FOO (1)', hash: 'h1', display: [status: 'COMPLETED'])],
                [task(process: 'FOO', name: 'FOO (1)', hash: 'h2', display: [status: 'COMPLETED'])])
        diff.runB.sessionId = diff.runA.sessionId
        diff.tasksRecomputed = 1

        when:
        def html = new HtmlReportRenderer().render(diff)

        then:
        html.contains('recompute-note')
        html.contains('<strong>1</strong> of 1 matched task was recomputed')
    }

    def 'between separate sessions the recompute count is left out, since every hash differs'() {
        given:
        def diff = diffOf([task(process: 'FOO', name: 'FOO (1)', hash: 'h1', display: [status: 'COMPLETED'])],
                [task(process: 'FOO', name: 'FOO (1)', hash: 'h2', display: [status: 'COMPLETED'])])
        diff.tasksRecomputed = 1

        expect:
        !new HtmlReportRenderer().render(diff).contains('recompute-note')
    }

    def 'failure examples and rows use tasks of the same process, status and exit'() {
        given:
        def diff = new DiffResult(runA: snap('runA', []), runB: snap('runB', []))
        diff.failuresA = [new DiffResult.TaskFailure(taskKey: 'ALIGN (s1)', process: 'ALIGN', status: 'FAILED', exit: '1')]
        diff.failuresB = [new DiffResult.TaskFailure(taskKey: 'ALIGN (s1)', process: 'ALIGN', status: 'FAILED', exit: '1'),
                          new DiffResult.TaskFailure(taskKey: 'ALIGN (s2)', process: 'ALIGN', status: 'FAILED', exit: '137'),
                          new DiffResult.TaskFailure(taskKey: 'ALIGN (s3)', process: 'ALIGN', status: 'ABORTED', exit: '137')]
        diff.failureGroups = [new DiffResult.FailureGroup(process: 'ALIGN', status: 'FAILED', exit: '137', countA: 0, countB: 1),
                              new DiffResult.FailureGroup(process: 'ALIGN', status: 'ABORTED', exit: '137', countA: 0, countB: 1),
                              new DiffResult.FailureGroup(process: 'ALIGN', status: 'FAILED', exit: '1', countA: 1, countB: 1)]
        def r = new HtmlReportRenderer()

        when:
        def example = plain(r.changeRows(diff).find { it.id == 'failures' }.example)
        def sb = new StringBuilder()
        r.renderFailures(sb, diff)
        def rows = sb.toString().split('<tr>').drop(2).collect { plain(it) }

        then:
        example.startsWith('ALIGN (s2) failed in B (exit 137)')
        rows[0].contains('ALIGN (s2)') && !rows[0].contains('ALIGN (s3)')
        rows[1].contains('ALIGN (s3)') && !rows[1].contains('ALIGN (s2)')
    }

    def 'a tailed log diff shows no line numbers, a whole one does'() {
        given:
        def ops = [new LineDiff.Op(LineDiff.Type.EQUAL, 'ctx'),
                   new LineDiff.Op(LineDiff.Type.DELETE, 'old'),
                   new LineDiff.Op(LineDiff.Type.INSERT, 'new')]
        def r = new HtmlReportRenderer()

        expect:
        !(r.diffView([ops], false) =~ /<span class="ln">\d+<\/span>/)
        r.diffView([ops], false).contains('no-ln')
        r.diffView([ops]) =~ /<span class="ln">1<\/span>/
        r.diffView([ops]).contains('<div class="dv">')
    }

    def 'zero values read "from zero" or "to zero", never a ratio word'() {
        expect:
        HtmlReportRenderer.pillLabel(new DiffResult.RegressionDiff(metric: 'peak_vmem', valueA: a, valueB: b, pctDelta: pct)) == label

        and:
        plain(HtmlReportRenderer.ratioText(0L, 5000L)) == '▲B slower, from zero'
        plain(HtmlReportRenderer.ratioText(5000L, 0L)) == '▼B faster, to zero'

        where:
        a      | b      | pct                       || label
        0L     | 2000L  | Double.POSITIVE_INFINITY  || 'B heavier, from zero'
        2000L  | 0L     | -100d                     || 'B lighter, to zero'
        1000L  | 3000L  | 200d                      || 'B 3.0× heavier'
    }

    def 'each performance plot has its own arrow marker id'() {
        given:
        def html = render(
                [task(process: 'FOO', name: 'FOO (1)', hash: 'h', display: [status: 'COMPLETED', realtime: '10s', peak_rss: '100 MB'],
                        raw: [realtime: 10_000L, peak_rss: 100_000_000L])],
                [task(process: 'FOO', name: 'FOO (1)', hash: 'h', display: [status: 'COMPLETED', realtime: '30s', peak_rss: '300 MB'],
                        raw: [realtime: 30_000L, peak_rss: 300_000_000L])])
        def ids = html.findAll(/<marker id="([^"]+)"/) { all, id -> id }

        expect:
        ids.size() >= 2
        ids.unique(false).size() == ids.size()
        ids.every { html.contains("url(#${it})") }
    }
}
