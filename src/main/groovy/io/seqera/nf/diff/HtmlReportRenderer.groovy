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

import java.util.regex.Matcher
import java.util.regex.Pattern

import groovy.transform.CompileStatic
import io.seqera.nf.diff.DiffResult.FieldDiff
import io.seqera.nf.diff.DiffResult.Kind
import io.seqera.nf.diff.DiffResult.ProcessDiff
import io.seqera.nf.diff.DiffResult.RegressionDiff
import io.seqera.nf.diff.DiffResult.TaskDiff

/**
 * Renders a {@link DiffResult} into a single, self-contained HTML document
 * (inline CSS, JS and SVG; the only network requests are the font stylesheets).
 *
 * <p>Visual language, used the same way in every section:
 * <ul>
 *   <li>Each run owns one hue: Run A is blue, Run B is orange. Badges, bars,
 *       chart marks, "only in A/B" pills, DAG edges and text-diff lines use
 *       them. Blue/orange stays distinct under the common colour-vision
 *       deficiencies. Green/red appear only where they carry their usual
 *       meaning next to a word (succeeded / failed).</li>
 *   <li>Comparisons read A &rarr; B, and identical items are folded away
 *       under an expandable "N identical" row.</li>
 *   <li>The report is one long page with a sticky section nav.</li>
 * </ul>
 */
@CompileStatic
class HtmlReportRenderer {

    /** Trace fields (raw) rendered as comparison bars for changed tasks. */
    private static final List<List<String>> METRICS = [
            ['realtime',  'Realtime',   'time'],
            ['peak_rss',  'Peak RSS',   'mem'],
            ['%cpu',      'CPU',        'perc'],
            ['rchar',     'Read',       'mem'],
            ['wchar',     'Write',      'mem'],
    ]

    /** Run names, captured per render so every run mention can carry its badge. */
    private String nameA = 'A'
    private String nameB = 'B'
    /** Counter for unique SVG marker ids across the wiring diagrams. */
    private int dagSeq = 0

    String render(DiffResult diff) {
        nameA = diff.runA.runName ?: diff.runA.requestedId ?: 'A'
        nameB = diff.runB.runName ?: diff.runB.requestedId ?: 'B'
        final sb = new StringBuilder(64 * 1024)
        sb << '<!DOCTYPE html>\n<html lang="en">\n<head>\n'
        sb << '<meta charset="utf-8">\n'
        sb << '<meta name="viewport" content="width=device-width, initial-scale=1">\n'
        sb << "<title>nf-diff · ${esc(diff.runA.label())} vs ${esc(diff.runB.label())}</title>\n"
        final icon = resourceText('icon.svg')
        if( icon )
            sb << '<link rel="icon" type="image/svg+xml" href="data:image/svg+xml;base64,' << icon.bytes.encodeBase64().toString() << '">\n'
        // Set the theme and diff layout before first paint to avoid a flash.
        sb << '<script>(function(){try{var d=document.documentElement,k="nf-diff-theme",s=localStorage.getItem(k),' +
                't=s||((window.matchMedia&&matchMedia("(prefers-color-scheme: light)").matches)?"light":"dark");' +
                'd.setAttribute("data-theme",t);d.setAttribute("data-diff",localStorage.getItem("nf-diff-layout")||"inline");}catch(e){}})();</script>\n'
        sb << FONT_LINKS
        sb << '<style>\n' << css() << '\n</style>\n'
        sb << '</head>\n<body>\n'

        renderTopbar(sb, diff)
        sb << '<div class="layout">\n'
        renderNav(sb, diff)
        sb << '<div class="main">\n<main class="wrap">\n'
        renderSummary(sb, diff)
        renderWarnings(sb, diff)
        renderFailures(sb, diff)
        renderMetadata(sb, diff)
        renderParams(sb, diff)
        renderConfig(sb, diff)
        renderProcesses(sb, diff)
        renderRegressions(sb, diff)
        renderEfficiency(sb, diff)
        renderTasks(sb, diff)
        renderOutputs(sb, diff)
        renderInputs(sb, diff)
        renderPublished(sb, diff)
        renderLogs(sb, diff)
        renderDag(sb, diff)
        sb << '</main>\n'
        renderFooter(sb, diff)
        sb << '</div>\n</div>\n'

        sb << '<script>\n' << js() << '\n</script>\n'
        sb << '</body>\n</html>\n'
        return sb.toString()
    }

    // ------------------------------------------------------------- run identity

    /** The run badge: a small square in the run's colour. */
    private String tag(String side) {
        final name = side == 'a' ? nameA : nameB
        return "<span class=\"rt ${side}\" title=\"Run ${side.toUpperCase()} · ${esc(name)}\">${side.toUpperCase()}</span>"
    }

    /** A table header cell naming a run: badge plus run name. */
    private String runTh(String side) {
        final name = side == 'a' ? nameA : nameB
        return "<th class=\"run-th\">${tag(side)} <span class=\"rn\">${esc(name)}</span></th>"
    }

    /** The nf-diff logo: the Nextflow icon and the wordmark, one SVG. */
    private static String brandMark(String cls) {
        return "<span class=\"${cls}\">${inlineLogo() ?: '<span>nf-diff</span>'}</span>"
    }

    /** "8 changed, 3 new in B, 1 removed in B", leaving out zero counts. */
    private String taskCountText(DiffResult diff) {
        final parts = new ArrayList<String>()
        if( diff.tasksChanged ) parts << "${diff.tasksChanged} changed".toString()
        if( diff.tasksAdded ) parts << "${diff.tasksAdded} new in ${tag('b')}".toString()
        if( diff.tasksRemoved ) parts << "${diff.tasksRemoved} removed in ${tag('b')}".toString()
        return parts.join(', ')
    }

    /** Stable in-page anchor for a task or process name, e.g. "task-1x9k2". */
    private static String anchor(String prefix, String name) {
        return "${prefix}-${Integer.toUnsignedString((name ?: '').hashCode(), 36)}".toString()
    }

    /** Short "11 tasks differ" / "identical" verdict for the top bar. */
    private static String shortVerdict(DiffResult diff) {
        if( diff.identical )
            return diff.reportedVersions != null && !diff.reportedVersions.complete ? 'versions incomplete' : 'identical'
        final total = diff.tasksChanged + diff.tasksAdded + diff.tasksRemoved
        return total ? "${total} task${total == 1 ? '' : 's'} differ".toString() : 'runs differ'
    }

    // ------------------------------------------------------------------ topbar

    private void renderTopbar(StringBuilder sb, DiffResult diff) {
        final vcls = diff.identical && (diff.reportedVersions == null || diff.reportedVersions.complete) ? 'same' : 'diff'
        sb << '<header class="topbar">\n'
        sb << '  <a class="brand" href="#summary" aria-label="nf-diff: back to summary">' << brandMark('brand-mark') << '</a>\n'
        sb << '  <div class="runkey">'
        sb << "${tag('a')}<span class=\"mono rk-name\">${esc(nameA)}</span><span class=\"arrow\">&rarr;</span>${tag('b')}<span class=\"mono rk-name\">${esc(nameB)}</span>"
        sb << "<span class=\"verdict ${vcls}\" title=\"Comparison result\">${esc(shortVerdict(diff))}</span></div>\n"
        sb << '  <div class="tb-actions">\n'
        // Narrow screens only: opens the section menu (the sidebar becomes a dropdown).
        sb << '  <button class="menu-toggle" id="menu-toggle" type="button" aria-controls="nav" aria-expanded="false" aria-label="Sections">' << ICON_MENU << '</button>\n'
        sb << '  </div>\n'
        sb << '</header>\n'
    }

    // ---------------------------------------------------------------- run cards

    private String runCard(DiffResult diff, RunSnapshot run, String side) {
        final other = side == 'a' ? diff.runB : diff.runA
        final status = (run.status ?: 'UNKNOWN').toUpperCase()
        // The pill is what Nextflow says about the run as a whole. A task that
        // failed under errorStrategy 'ignore' does not fail the run.
        String pill
        if( isFailed(status) )
            pill = "<span class=\"pill status-err\">✕ ${esc(statusLabel(run.status).toLowerCase())}</span>"
        else if( isSucceeded(status) )
            pill = "<span class=\"pill status-ok\">✓ ${esc(statusLabel(run.status).toLowerCase())}</span>"
        else
            pill = "<span class=\"pill status-unknown\">${esc(statusLabel(run.status).toLowerCase())}</span>"

        final procs = run.tasks.collect { TaskInfo t -> t.process }.unique().size()
        final otherProcs = other.tasks.collect { TaskInfo t -> t.process }.unique().size()
        final failedTasks = side == 'a' ? diff.failedCountA() : diff.failedCountB()
        final anyFailed = diff.failedCountA() > 0 || diff.failedCountB() > 0
        final details = new StringBuilder()
        details << fact('Tasks', "<strong>${run.tasks.size()}</strong>${side == 'b' ? countDelta(other.tasks.size(), run.tasks.size()) : ''}".toString())
        details << fact('Processes', "<strong>${procs}</strong>${side == 'b' ? countDelta(otherProcs, procs) : ''}".toString())
        if( anyFailed ) {
            final note = failedTasks > 0 && isSucceeded(status) ? '<span class="mu fact-note">(run still succeeded)</span>' : ''
            details << fact('Failed tasks', failedTasks > 0 ? "<span class=\"pill status-err\">${failedTasks}</span>${note}".toString() : '0')
        }
        String wall = "<span class=\"mono\">${Format.duration(run.durationMillis)}</span>"
        if( side == 'b' && run.durationMillis != null && other.durationMillis != null )
            wall += ' ' + ratioText(other.durationMillis, run.durationMillis)
        details << fact('Wall-clock duration', wall)
        final profile = paramValue(diff, '-profile', side)
        if( profile != null ) {
            final otherProfile = paramValue(diff, '-profile', side == 'a' ? 'b' : 'a')
            final val = profile != otherProfile ? "<mark class=\"m${side}\">${esc(profile)}</mark>" : esc(profile)
            details << fact('Profile', "<span class=\"mono\">${val}</span>".toString())
        }
        details << fact('Started', esc(Format.datetime(run.timestamp)))
        if( run.pipeline ) {
            final pathLine = run.pipelinePath ? "<div class=\"run-fact-path\">${esc(run.pipelinePath)}</div>" : ''
            details << fact('Pipeline', "<span class=\"mono\">${esc(run.pipeline)}</span>${pathLine}".toString())
        }
        if( run.nextflowVersion )
            details << fact('Nextflow', "<span class=\"mono\">${esc(run.nextflowVersion)}</span>".toString())
        final session = run.sessionId ? run.sessionId.toString().substring(0, 8) : '????????'
        return """\
    <div class="run-chip run-${side}">
      <div class="run-head">${tag(side)}<span class="run-name">${esc(run.runName ?: run.requestedId)}</span><span class="run-role">${side == 'a' ? 'before' : 'after'}</span>${pill}</div>
      <div class="run-sub mono" title="Session id">session ${esc(session)}</div>
      <dl class="run-facts">
${details}      </dl>
    </div>
"""
    }

    private static String fact(String label, String html) {
        return "        <div class=\"run-fact\" data-row=\"${label}\"><dt>${label}</dt><dd>${html}</dd></div>\n".toString()
    }

    /** A neutral "▲ 3 more" / "▼ 2 fewer" pill comparing B's count to A's. */
    private static String countDelta(int a, int b) {
        if( a == b )
            return ''
        final more = b > a
        return " <span class=\"dp\">${more ? '▲' : '▼'} ${Math.abs(b - a)} ${more ? 'more' : 'fewer'}</span>".toString()
    }

    private static String metaValue(DiffResult diff, String field, String side) {
        final fd = diff.metadata.find { FieldDiff f -> f.field == field }
        return fd == null ? null : (side == 'a' ? fd.valueA : fd.valueB)
    }

    private static String paramValue(DiffResult diff, String flag, String side) {
        final fd = diff.params.find { FieldDiff f -> f.field == flag }
        return fd == null ? null : (side == 'a' ? fd.valueA : fd.valueB)
    }

    // --------------------------------------------------------------------- nav

    /** One entry in the sidebar: its anchor, label and how many differences it holds. */
    private static class NavItem {
        String id
        String label
        /** Number of differences, or null for a purely informational section. */
        Integer count
    }

    private List<NavItem> navItems(DiffResult diff) {
        final ob = diff.showObvious
        final items = new ArrayList<NavItem>()
        if( diff.hasFailures() )
            items << new NavItem(id: 'failures', label: 'Failures', count: diff.failureGroups.count { DiffResult.FailureGroup g -> g.isNew() || g.isResolved() } as Integer)
        items << new NavItem(id: 'metadata', label: 'Metadata', count: diff.metadata.count { FieldDiff fd -> fd.isHighlighted(ob) } as Integer)
        items << new NavItem(id: 'params', label: 'Parameters', count: diff.params.count { FieldDiff fd -> fd.isHighlighted(ob) } as Integer)
        items << new NavItem(id: 'config', label: 'Configuration', count: diff.config.count { FieldDiff fd -> fd.isHighlighted(ob) } as Integer)
        items << new NavItem(id: 'processes', label: 'Processes', count: processRows(diff).count { ProcRow r -> r.changed } as Integer)
        items << new NavItem(id: 'regressions', label: 'Performance', count: diff.regressions.size())
        if( diff.hasEfficiency() )
            items << new NavItem(id: 'efficiency', label: 'Efficiency', count: null)
        items << new NavItem(id: 'tasks', label: 'Tasks', count: diff.tasksChanged + diff.tasksAdded + diff.tasksRemoved)
        if( diff.diffOutputs )
            items << new NavItem(id: 'outputs', label: 'Outputs', count: diff.outputsChangedCount())
        if( diff.diffInputs )
            items << new NavItem(id: 'inputs', label: 'Inputs', count: diff.inputsChangedCount())
        if( diff.diffPublished )
            items << new NavItem(id: 'published', label: 'Published', count: diff.publishedChangedCount())
        if( diff.diffLogs )
            items << new NavItem(id: 'logs', label: 'Logs', count: diff.logsChangedCount())
        if( diff.diffDag )
            items << new NavItem(id: 'dag', label: 'Wiring', count: diff.dagEdgesAdded() + diff.dagEdgesRemoved())
        return items
    }

    private void renderNav(StringBuilder sb, DiffResult diff) {
        // Sections with differences first (with how many), then sections with
        // none grouped at the bottom so they take no attention.
        final items = navItems(diff)
        final changed = items.findAll { NavItem n -> n.count == null || n.count > 0 }
        final same = items.findAll { NavItem n -> n.count != null && n.count == 0 }
        sb << '<nav class="sidenav" id="nav" aria-label="Report sections">\n'
        navLink(sb, '#summary', 'Summary', null, true, false)
        changed.each { NavItem n -> navLink(sb, "#${n.id}", n.label, n.count, false, false) }
        if( same ) {
            sb << '  <div class="sidenav-title">No differences</div>\n'
            same.each { NavItem n -> navLink(sb, "#${n.id}", n.label, null, false, true) }
        }
        sb << '  <div class="nav-foot"><button class="theme-switch" id="theme-toggle" type="button" role="switch" aria-checked="false" aria-label="Dark theme" title="Light / dark theme">'
        sb << '<span class="ts-ico ts-sun">' << ICON_SUN << '</span><span class="ts-track"><span class="ts-knob"></span></span><span class="ts-ico ts-moon">' << ICON_MOON << '</span></button>'
        final ver = pluginVersion()
        sb << '<a class="nav-ver" href="' << HOMEPAGE << '" target="_blank" rel="noopener noreferrer">nf-diff' << (ver ? " v${esc(ver)}" : '') << '</a></div>\n'
        sb << '</nav>\n'
    }

    /**
     * A single sidebar nav link. {@code count} is the number of differences
     * the section holds, shown right-aligned in amber with a warning mark.
     */
    private void navLink(StringBuilder sb, String href, String label, Integer count, boolean active, boolean same) {
        final cls = [active ? 'active' : null, same ? 'same' : null].findAll().join(' ')
        sb << "  <a href=\"${href}\"${cls ? " class=\"${cls}\"" : ''}><span class=\"nav-label\">${label}</span>"
        if( count != null && count > 0 )
            sb << "<span class=\"nav-count\" title=\"${count} difference${count == 1 ? '' : 's'}\">${ICON_WARN}${count}</span>"
        sb << '</a>\n'
    }

    /**
     * Section heading row: title and count on the left; on the right the
     * diff-layout switch (for sections that show text diffs) and an "About"
     * toggle that slides open a full-width box explaining the section.
     */
    private static String heading(String title, String count, String about, boolean diffSwitch = false) {
        final h = new StringBuilder()
        h << '  <div class="sec-head">\n'
        h << "    <h2>${title}${count ? " <span class=\"h-count\">${count}</span>" : ''}</h2>\n"
        if( diffSwitch || about ) {
            h << '    <div class="sec-tools">'
            if( diffSwitch ) h << DIFF_SWITCH
            if( about ) h << '<button type="button" class="about-btn" aria-expanded="false">About <span class="about-chev">▾</span></button>'
            h << '</div>\n'
        }
        h << '  </div>\n'
        if( about )
            h << "  <div class=\"about\"><div class=\"about-in\"><div class=\"about-box\">${about}</div></div></div>\n"
        return h.toString()
    }

    private static final String ICON_WARN_BIG =
            '<svg class="h-ico warn" viewBox="0 0 24 24" width="0.8em" height="0.8em" aria-hidden="true"><path d="M12 3 2 21h20L12 3Z" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linejoin="round"/><path d="M12 10v5" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"/><circle cx="12" cy="18" r="1.4" fill="currentColor"/></svg>'
    private static final String ICON_OK_BIG =
            '<svg class="h-ico ok" viewBox="0 0 24 24" width="0.8em" height="0.8em" aria-hidden="true"><circle cx="12" cy="12" r="10" fill="none" stroke="currentColor" stroke-width="2.4"/><path d="m7.5 12.5 3 3 6-6.5" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/></svg>'

    private static final String DIFF_SWITCH =
            '<div class="seg" role="group" aria-label="Diff layout">' +
            '<button type="button" class="seg-btn" data-layout="inline">Unified</button>' +
            '<button type="button" class="seg-btn" data-layout="split">Split</button></div>'

    /** Summary line of a collapsed fold: chevron, label and a Show/Hide cue. */
    private static String foldSummary(String label) {
        return "<summary><span class=\"fold-chev\">▸</span><span class=\"fold-lbl\">${label}</span><span class=\"fold-act\"></span></summary>".toString()
    }

    // --------------------------------------------------------------- summary

    private void renderSummary(StringBuilder sb, DiffResult diff) {
        sb << '<section id="summary" class="section">\n'
        // Hero: the take-home only.
        sb << '  <div class="hero">\n'
        sb << '    <div class="hero-text">\n'
        final incomplete = diff.reportedVersions != null && !diff.reportedVersions.complete
        final headline = !diff.identical ? "These runs differ ${ICON_WARN_BIG}" :
                (incomplete ? "No confirmed differences; reported version comparison incomplete ${ICON_WARN_BIG}" :
                        "These runs are identical ${ICON_OK_BIG}")
        sb << "      <h1 class=\"takehome ${diff.identical && !incomplete ? 'same' : 'diff'}\">${headline}</h1>\n"
        sb << '    </div>\n'
        sb << '    <a class="hero-logo" href="' << HOMEPAGE << '" target="_blank" rel="noopener noreferrer" title="nf-diff homepage">' << brandMark('hero-mark') << '</a>\n'
        sb << '  </div>\n'

        sb << '  <div class="runs">\n'
        sb << runCard(diff, diff.runA, 'a')
        sb << runCard(diff, diff.runB, 'b')
        sb << '  </div>\n'

        sb << taskGrid(diff)
        // Counted over every task present in both runs, not only the changed ones.
        // Nextflow mixes the session id into the cache hash, so between two
        // separate sessions every hash differs and the count says nothing.
        if( diff.tasksRecomputed > 0 && sameSession(diff) )
            sb << "  <p class=\"mode-note recompute-note\"><strong>${diff.tasksRecomputed}</strong> of ${plural(diff.tasksChanged + diff.tasksUnchanged, 'matched task', 'matched tasks')} ${diff.tasksRecomputed == 1 ? 'was' : 'were'} recomputed rather than resumed (their cache hash differs).</p>\n"

        final rows = changeRows(diff)
        final changedRows = rows.findAll { ChangeRow r -> r.count > 0 }
        final sameRows = rows.findAll { ChangeRow r -> r.count == 0 }
        if( changedRows ) {
            sb << '  <h3 class="sub-h">What changed</h3>\n'
            sb << '  <table class="changes">\n'
            sb << '    <thead><tr><th class="c-area">Area</th><th class="c-count">Count</th><th>Details</th><th class="c-go"></th></tr></thead>\n  <tbody>\n'
            changedRows.each { ChangeRow r ->
                sb << "    <tr><th>${esc(r.label)}</th><td class=\"mono\">${r.count}</td>"
                sb << "<td>${r.example ?: ''}</td><td class=\"go\"><a href=\"#${r.id}\">view &rarr;</a></td></tr>\n"
            }
            sb << '  </tbody>\n  </table>\n'
        }
        if( sameRows )
            sb << "  <div class=\"fold-line\">No differences in: ${esc(sameRows.collect { ChangeRow r -> r.label.toLowerCase() }.join(', '))}</div>\n"
        sb << '</section>\n'
    }

    /** True when run B resumed run A's session (or the reverse), so cache hashes are comparable. */
    private static boolean sameSession(DiffResult diff) {
        return diff.runA.sessionId != null && diff.runA.sessionId == diff.runB.sessionId
    }

    private static String plural(int n, String one, String many) {
        return "${n} ${n == 1 ? one : many}".toString()
    }

    /** One row of the summary's "what changed" table. */
    private static class ChangeRow {
        String id
        String label
        int count
        String example
    }

    private List<ChangeRow> changeRows(DiffResult diff) {
        final ob = diff.showObvious
        final rows = new ArrayList<ChangeRow>()

        if( diff.hasFailures() ) {
            final groups = diff.failureGroups.findAll { DiffResult.FailureGroup g -> g.isNew() || g.isResolved() }
            String ex = null
            if( groups ) {
                final g = groups.first()
                final side = g.isNew() ? 'b' : 'a'
                final f = tasksFor(g, side == 'b' ? diff.failuresB : diff.failuresA).find()
                final what = f ? "<span class=\"mono\">${esc(f.taskKey)}</span>" : "<span class=\"mono\">${esc(g.process)}</span>"
                ex = g.isNew()
                        ? "${what} failed in ${tag('b')} (exit ${esc(g.exit)}), passed in ${tag('a')}."
                        : "${what} failed in ${tag('a')}, fixed in ${tag('b')}."
                final err = f ? lastErrorLine(diff, f.taskKey) : null
                if( err )
                    ex += " <span class=\"mu mono small\">${esc(err)}</span>"
                if( groups.size() > 1 )
                    ex += " <span class=\"mu\">+${groups.size() - 1} more</span>"
            }
            rows << new ChangeRow(id: 'failures', label: 'Failures', count: groups.size(), example: ex)
        }

        final procRows = processRows(diff).findAll { ProcRow r -> r.changed }
        final pex = procRows.take(2).collect { ProcRow r -> r.summary(this) }.join(' · ') +
                (procRows.size() > 2 ? " <span class=\"mu\">+${procRows.size() - 2} more</span>" : '')
        rows << new ChangeRow(id: 'processes', label: 'Processes', count: procRows.size(), example: pex)

        final regs = diff.regressions.findAll { RegressionDiff r -> r.pctDelta != null }
        final slower = regs.findAll { RegressionDiff r -> r.regression }
        final faster = regs.findAll { RegressionDiff r -> !r.regression }
        final rex = new ArrayList<String>()
        if( slower ) {
            final r = slower.first()
            rex << "<span class=\"mono\">${esc(r.taskKey)}</span> ${verdictPill(r)}${slower.size() > 1 ? " <span class=\"mu\">+${slower.size() - 1} more slower</span>" : ''}".toString()
        }
        if( faster ) {
            final r = faster.first()
            rex << "<span class=\"mono\">${esc(r.taskKey)}</span> ${verdictPill(r)}${faster.size() > 1 ? " <span class=\"mu\">+${faster.size() - 1} more faster</span>" : ''}".toString()
        }
        rows << new ChangeRow(id: 'regressions', label: 'Performance', count: regs.size(), example: rex.join('<br>'))

        final cfg = diff.config.findAll { FieldDiff fd -> fd.isHighlighted(ob) }
        rows << new ChangeRow(id: 'config', label: 'Configuration', count: cfg.size(),
                example: cfg ? "<span class=\"mono\">${esc(cfg.first().field)}</span>${cfg.size() > 1 ? " <span class=\"mu\">and ${cfg.size() - 1} more</span>" : ''}".toString() : null)

        final prm = diff.params.findAll { FieldDiff fd -> fd.isHighlighted(ob) }
        rows << new ChangeRow(id: 'params', label: 'Parameters', count: prm.size(),
                example: prm ? "<span class=\"mono\">${esc(prm.first().field)}</span> ${shortVal(prm.first().valueA, 'a')} &rarr; ${shortVal(prm.first().valueB, 'b')}${prm.size() > 1 ? " <span class=\"mu\">and ${prm.size() - 1} more</span>" : ''}".toString() : null)

        final md = diff.metadata.findAll { FieldDiff fd -> fd.isHighlighted(ob) }
        rows << new ChangeRow(id: 'metadata', label: 'Metadata', count: md.size(),
                example: md ? esc(md.collect { FieldDiff fd -> fd.field }.join(', ')) : null)

        final total = diff.tasksChanged + diff.tasksAdded + diff.tasksRemoved
        rows << new ChangeRow(id: 'tasks', label: 'Tasks', count: total,
                example: total ? taskCountText(diff) : null)

        if( diff.diffOutputs ) {
            final ch = diff.outputs.findAll { DiffResult.OutputDiff od -> od.hasChanges() }
            final files = ch.sum(0) { DiffResult.OutputDiff od -> od.files.count { it.kind != Kind.UNCHANGED } } as int
            rows << new ChangeRow(id: 'outputs', label: 'Outputs', count: ch.size(),
                    example: ch ? "${plural(files, 'file differs', 'files differ')} across ${plural(ch.size(), 'task', 'tasks')}".toString() : null)
        }
        if( diff.diffInputs ) {
            final ch = diff.inputs.findAll { DiffResult.OutputDiff od -> od.hasChanges() }
            rows << new ChangeRow(id: 'inputs', label: 'Inputs', count: ch.size(),
                    example: ch ? "staged inputs differ in ${plural(ch.size(), 'task', 'tasks')}".toString() : null)
        }
        if( diff.diffPublished ) {
            final n = diff.publishedChangedCount()
            rows << new ChangeRow(id: 'published', label: 'Published', count: n,
                    example: n ? plural(n, 'published file differs', 'published files differ') : null)
        }
        if( diff.diffLogs ) {
            final n = diff.logsChangedCount()
            rows << new ChangeRow(id: 'logs', label: 'Logs', count: n,
                    example: n ? "task logs differ in ${plural(n, 'task', 'tasks')}".toString() : null)
        }
        if( diff.diffDag ) {
            final ad = diff.dag.findAll { DiffResult.DagEdgeDiff d -> d.isAdded() }
            final rm = diff.dag.findAll { DiffResult.DagEdgeDiff d -> d.isRemoved() }
            final exs = new ArrayList<String>()
            if( ad ) exs << "${plural(ad.size(), 'edge', 'edges')} only in ${tag('b')}".toString()
            if( rm ) exs << "${plural(rm.size(), 'edge', 'edges')} only in ${tag('a')}".toString()
            rows << new ChangeRow(id: 'dag', label: 'Wiring', count: ad.size() + rm.size(), example: exs.join(' · '))
        }
        return rows
    }

    /** A value shown inline in run colour, truncated for the summary. */
    private static String shortVal(String v, String side) {
        if( v == null || v.isEmpty() )
            return '<span class="mu">not set</span>'
        final s = v.length() > 40 ? v.substring(0, 39) + '…' : v
        return "<mark class=\"m${side}\">${esc(s)}</mark>".toString()
    }

    /** The last line a failed task added to its .command.err (from the log layer), or null. */
    private static String lastErrorLine(DiffResult diff, String taskKey) {
        final ld = diff.logs.find { DiffResult.LogDiff l -> l.taskKey == taskKey }
        if( ld == null )
            return null
        final lines = errorLines(ld, 1)
        return lines ? lines.last() : null
    }

    /** Up to {@code max} trailing lines a failed task wrote to stderr, newest last. */
    private static List<String> errorLines(DiffResult.LogDiff ld, int max) {
        final err = ld.logs.find { DiffResult.LogFileDiff f -> f.name == '.command.err' && f.kind != Kind.UNCHANGED } ?:
                ld.logs.find { DiffResult.LogFileDiff f -> f.kind != Kind.UNCHANGED }
        if( err == null )
            return []
        final failedSide = DiffResult.failedExit(ld.exitB) ? LineDiff.Type.INSERT : LineDiff.Type.DELETE
        final lines = err.ops.findAll { LineDiff.Op op -> op.type == failedSide && op.text?.trim() }
                .collect { LineDiff.Op op -> op.text }
        return lines.size() > max ? lines.subList(lines.size() - max, lines.size()) : lines
    }

    /**
     * One square per task, one row per process: changed (ink), only in A
     * (blue), only in B (orange), identical (grey), failed in B (red ✕).
     * Processes whose tasks are all identical are hidden behind a button, and
     * the grid is capped to a few rows with a "show all" button (see JS).
     */
    private String taskGrid(DiffResult diff) {
        if( diff.tasks.isEmpty() )
            return ''
        final byProc = new LinkedHashMap<String, List<TaskDiff>>()
        diff.tasks.each { TaskDiff td ->
            List<TaskDiff> l = byProc.get(td.process())
            if( l == null ) { l = new ArrayList<TaskDiff>(); byProc.put(td.process(), l) }
            l.add(td)
        }
        final MAX = 120
        final body = new StringBuilder()
        int nSame = 0
        byProc.each { String proc, List<TaskDiff> tds ->
            final sq = new StringBuilder()
            tds.take(MAX).each { TaskDiff td ->
                final failed = td.b != null && isFailed((td.b.status ?: td.b.display.get('status') ?: '').toUpperCase())
                final cls = failed ? 'f' : (td.kind == Kind.CHANGED ? 'c' : (td.kind == Kind.ADDED ? 'b' : (td.kind == Kind.REMOVED ? 'a' : 's')))
                final glyph = failed ? '✕' : (td.kind == Kind.ADDED ? 'B' : (td.kind == Kind.REMOVED ? 'A' : ''))
                sq << "<a class=\"sq ${cls}\" href=\"#${anchor('task', td.key)}\" title=\"${esc(td.key)}\">${glyph}</a>"
            }
            if( tds.size() > MAX )
                sq << "<span class=\"mu\">+${tds.size() - MAX}</span>"
            final counts = new ArrayList<String>()
            final c = tds.count { TaskDiff t -> t.kind == Kind.CHANGED } as int
            final a = tds.count { TaskDiff t -> t.kind == Kind.REMOVED } as int
            final b = tds.count { TaskDiff t -> t.kind == Kind.ADDED } as int
            final s = tds.count { TaskDiff t -> t.kind == Kind.UNCHANGED } as int
            if( c ) counts << "${c} changed".toString()
            if( a ) counts << "${a} A only".toString()
            if( b ) counts << "${b} B only".toString()
            if( s ) counts << "${s} identical".toString()
            final allSame = s == tds.size()
            if( allSame ) nSame++
            body << "      <div class=\"tg-row${allSame ? ' same' : ''}\"><a class=\"mono tg-proc\" href=\"#${anchor('proc', proc)}\" title=\"Go to ${esc(proc)} in Processes\">${esc(proc)}</a><span class=\"sqs\">${sq}</span><span class=\"mono mu tg-n\">${counts.join(' · ')}</span></div>\n"
        }
        final btns = new StringBuilder()
        btns << '<button type="button" class="link-btn tg-more" hidden>Show all processes</button>'
        if( nSame )
            btns << "<button type=\"button\" class=\"link-btn tg-same\" data-n=\"${nSame}\">Show ${nSame} identical process${nSame == 1 ? '' : 'es'}</button>"
        return """\
  <div class="card grid-card" id="task-grid">
    <div class="card-head"><h3>Tasks by process</h3><span class="mu">one square per task</span></div>
    <div class="task-grid">
${body}    </div>
    <div class="grid-foot"><div class="legend"><span><i class="sq c"></i>changed</span><span><i class="sq a">A</i>only in A</span><span><i class="sq b">B</i>only in B</span><span><i class="sq f">✕</i>failed in B</span><span><i class="sq s"></i>identical</span></div><div class="grid-btns">${btns}</div></div>
  </div>
"""
    }

    // -------------------------------------------------------------- failures

    private void renderWarnings(StringBuilder sb, DiffResult diff) {
        diff.warnings.each { String w ->
            sb << "  <p class=\"warn-note\"><strong>⚠</strong> ${md(w)}</p>\n"
        }
    }

    private void renderFailures(StringBuilder sb, DiffResult diff) {
        if( !diff.hasFailures() )
            return
        sb << '<section id="failures" class="section">\n'
        final nf = diff.newFailureCount()
        final rowKeys = diff.tasks.findAll { TaskDiff td -> td.kind != Kind.UNCHANGED }.collect { TaskDiff td -> td.key } as Set<String>
        sb << heading('Failures', nf ? "${nf} new" : null,
                '<ul><li>Failed tasks, grouped by process, status and exit code.</li><li><strong>new in B</strong>: fails only in Run B.</li><li><strong>fixed in B</strong>: failed in Run A, not in Run B.</li><li>A run can succeed with failed tasks (<code>errorStrategy \'ignore\'</code>).</li></ul>')

        if( DiffResult.runFailed(diff.runA) )
            sb << "  <p class=\"warn-note\"><strong>⚠</strong> ${tag('a')} finished in status <span class=\"mono\">${esc(statusLabel(diff.runA.status))}</span>.</p>\n"
        if( DiffResult.runFailed(diff.runB) )
            sb << "  <p class=\"warn-note\"><strong>⚠</strong> ${tag('b')} finished in status <span class=\"mono\">${esc(statusLabel(diff.runB.status))}</span>.</p>\n"

        if( diff.failureGroups.isEmpty() ) {
            sb << '  <p class="mode-note">No task-level failures were recorded in either run cache.</p>\n'
            sb << '</section>\n'
            return
        }
        sb << '  <table class="proc">\n'
        sb << "    <thead><tr><th>Task</th><th class=\"narrow\">${tag('a')}</th><th class=\"narrow\">${tag('b')}</th><th>Status</th><th>Exit · last error line</th></tr></thead>\n  <tbody>\n"
        diff.failureGroups.each { DiffResult.FailureGroup g ->
            final pill = g.isNew() ? "<span class=\"pill added\">new in <strong>B</strong></span>"
                    : (g.isResolved() ? "<span class=\"pill removed\">fixed in <strong>B</strong></span>" : '<span class="pill">in both</span>')
            // Name the failing tasks themselves where the cache recorded them.
            final tasks = tasksFor(g, g.countB > 0 ? diff.failuresB : diff.failuresA)
            final names = tasks.take(3).collect { DiffResult.TaskFailure t ->
                rowKeys.contains(t.taskKey) ? "<a href=\"#${anchor('task', t.taskKey)}\">${esc(t.taskKey)}</a>".toString() : esc(t.taskKey)
            }.join('<br>')
            final more = tasks.size() > 3 ? "<br><span class=\"mu\">+${tasks.size() - 3} more</span>" : ''
            final err = tasks ? lastErrorLine(diff, tasks.first().taskKey) : null
            sb << "    <tr><th class=\"mono\">${names ?: esc(g.process)}${more}</th>"
            sb << "<td>${failMark(g.countA)}</td><td>${failMark(g.countB)}</td>"
            sb << "<td>${pill}</td>"
            sb << "<td class=\"mono small\">${esc(g.status)} · exit ${esc(g.exit)}${err ? " · <span class=\"mu\">${esc(err)}</span>" : ''}</td></tr>\n"
        }
        sb << '  </tbody>\n  </table>\n'
        sb << '</section>\n'
    }

    /** The failed tasks that make up a failure group: same process, status and exit code. */
    private static List<DiffResult.TaskFailure> tasksFor(DiffResult.FailureGroup g, List<DiffResult.TaskFailure> failures) {
        return failures.findAll { DiffResult.TaskFailure t -> t.process == g.process && t.status == g.status && t.exit == g.exit }
    }

    /** Red ✕ (with a count when more than one) for failed, grey ✓ "ok" otherwise. */
    private static String failMark(int n) {
        if( n == 0 )
            return '<span class="ok-mark" title="Did not fail">✓ ok</span>'
        return "<span class=\"fail-mark\" title=\"Failed\">✕ failed${n > 1 ? " ×${n}" : ''}</span>".toString()
    }

    // -------------------------------------------------------------- metadata

    private void renderMetadata(StringBuilder sb, DiffResult diff) {
        final ob = diff.showObvious
        final shown = diff.metadata.findAll { FieldDiff fd -> fd.isHighlighted(ob) }
        final always = diff.metadata.findAll { FieldDiff fd -> fd.changed && !fd.isHighlighted(ob) }
        final same = diff.metadata.findAll { FieldDiff fd -> !fd.changed }
        sb << '<section id="metadata" class="section">\n'
        sb << heading('Run metadata', shown ? "${shown.size()} differ" : null,
                '<ul><li>Nextflow version, build and runtime (container engine, Wave, Fusion).</li><li>Source: the lineage store (<code>lineage.enabled=true</code>), else <code>.nextflow.log*</code>. Nextflow keeps only the 10 most recent log files of a launch folder, so an older run can show no version.</li><li>Plugin versions are not compared.</li><li>Fields that always differ (run name, session id, launch time, durations, command, build, cached tasks) are folded.</li></ul>')
        if( shown ) {
            sb << '  <table class="kv">\n'
            sb << "    <thead><tr><th>Field</th>${runTh('a')}${runTh('b')}</tr></thead>\n  <tbody>\n"
            shown.each { FieldDiff fd -> sb << diffRow(fd) }
            sb << '  </tbody>\n  </table>\n'
        }
        else {
            sb << '  <p class="mode-note">No meaningful metadata differences.</p>\n'
        }
        if( always )
            sb << foldTable("${always.size()} always differ between runs", always, true)
        if( same )
            sb << foldTable("${same.size()} identical", same, false)
        sb << '</section>\n'
    }

    /** A collapsed fold holding a key/A/B table of rows that need no attention. */
    private String foldTable(String summary, List<FieldDiff> rows, boolean changed) {
        final t = new StringBuilder()
        t << "  <details class=\"fold\">${foldSummary(esc(summary))}\n"
        t << '    <table class="kv">\n'
        t << "      <thead><tr><th>Field</th>${runTh('a')}${runTh('b')}</tr></thead>\n    <tbody>\n"
        rows.each { FieldDiff fd ->
            t << "        <tr class=\"${changed ? 'row-obvious' : ''}\"><th>${esc(fd.field)}</th><td>${esc(Format.orNa(fd.valueA))}</td><td>${esc(Format.orNa(fd.valueB))}</td></tr>\n"
        }
        t << '    </tbody>\n    </table>\n  </details>\n'
        return t.toString()
    }

    /** A changed key/A/B row, with the differing part of each value marked in its run's colour. */
    private static String diffRow(FieldDiff fd) {
        final pair = markPair(fd.valueA, fd.valueB)
        return "        <tr class=\"row-changed\"><th>${esc(fd.field)}</th><td class=\"val\">${pair[0]}</td><td class=\"val\">${pair[1]}</td></tr>\n"
    }

    // ----------------------------------------------------------------- params

    private void renderParams(StringBuilder sb, DiffResult diff) {
        final ob = diff.showObvious
        sb << '<section id="params" class="section">\n'
        final changed = diff.params.findAll { FieldDiff fd -> fd.isHighlighted(ob) }
        sb << heading('Parameters &amp; options', diff.params ? "${changed.size()} differ" : null,
                '<ul><li>Params (<code>--foo</code>) and options (<code>-profile</code>, <code>-r</code>) from the launch command and <code>-params-file</code>.</li><li><strong>Source</strong>: command line, params file or both. The command line wins.</li><li>Param values set in config files, including pipeline defaults, are not compared.</li></ul>')
        if( diff.params.isEmpty() ) {
            sb << '  <p class="mode-note">No command-line parameters were recorded for these runs.</p>\n'
            sb << '</section>\n'
            return
        }
        final rest = diff.params.findAll { FieldDiff fd -> !fd.isHighlighted(ob) }
        if( changed ) {
            sb << '  <table class="kv">\n'
            sb << "    <thead><tr><th>Flag</th>${runTh('a')}${runTh('b')}<th>Source</th></tr></thead>\n  <tbody>\n"
            changed.each { FieldDiff fd ->
                final pair = markPair(fd.valueA, fd.valueB)
                sb << "        <tr class=\"row-changed\"><th>${esc(fd.field)}</th><td class=\"val\">${pair[0]}</td><td class=\"val\">${pair[1]}</td><td>${sourceCell(fd)}</td></tr>\n"
            }
            sb << '  </tbody>\n  </table>\n'
        }
        else {
            sb << '  <p class="mode-note">No launch parameters differ.</p>\n'
        }
        if( rest ) {
            sb << "  <details class=\"fold\">${foldSummary("${rest.size()} identical")}\n"
            sb << '    <table class="kv">\n'
            sb << "      <thead><tr><th>Flag</th>${runTh('a')}${runTh('b')}<th>Source</th></tr></thead>\n    <tbody>\n"
            rest.each { FieldDiff fd ->
                sb << "        <tr><th>${esc(fd.field)}</th><td>${esc(Format.orNa(fd.valueA))}</td><td>${esc(Format.orNa(fd.valueB))}</td><td>${sourceCell(fd)}</td></tr>\n"
            }
            sb << '    </tbody>\n    </table>\n  </details>\n'
        }
        sb << '</section>\n'
    }

    /** Provenance as plain text, "A → B" with the B side bold when it differs. */
    private static String sourceCell(FieldDiff fd) {
        if( fd.sourceA == fd.sourceB )
            return fd.sourceA ? "<span class=\"src\">${esc(fd.sourceA)}</span>" : '<span class="src-na">—</span>'
        final a = fd.sourceA ? esc(fd.sourceA) : '—'
        final b = fd.sourceB ? esc(fd.sourceB) : '—'
        return "<span class=\"src\">${a} &rarr; <strong>${b}</strong></span>".toString()
    }

    // --------------------------------------------------------------- config

    private void renderConfig(StringBuilder sb, DiffResult diff) {
        final ob = diff.showObvious
        final changed = diff.config.findAll { FieldDiff fd -> fd.isHighlighted(ob) }
        sb << '<section id="config" class="section">\n'
        final about = '<ul><li>The resolved config of each run, as <code>key = value</code> lines.</li><li>Changed words are highlighted.</li><li>Identical keys are folded.</li></ul>' +
                aboutNote(diff.configNote)
        sb << heading('Resolved configuration', diff.config ? "${changed.size()} differ" : null, about, !diff.config.isEmpty())
        final provWarning = diff.configProvenance?.warning()
        if( provWarning ) {
            sb << '  <details class="caveat"><summary><strong>⚠</strong> Rebuilt from the current checkout, not a snapshot from launch time. Differences caused by code changes may be missing.</summary>\n'
            sb << "    <p>${md(provWarning)}</p>\n  </details>\n"
        }
        if( diff.config.isEmpty() ) {
            if( diff.configNote )
                sb << "  <p class=\"mode-note\">${md(diff.configNote)}</p>\n"
            sb << '</section>\n'
            return
        }
        sb << configDiffPanel(diff.config, true)
        final same = diff.config.findAll { FieldDiff fd -> !fd.changed }
        if( same ) {
            sb << "  <details class=\"fold\">${foldSummary("${same.size()} identical key${same.size() == 1 ? '' : 's'}")}\n"
            final pos = new HashMap<String, int[]>()
            int pa = 0, pb = 0
            diff.config.each { FieldDiff fd -> if( fd.valueA != null ) pa++; if( fd.valueB != null ) pb++; pos.put(fd.field, [pa, pb] as int[]) }
            sb << diffView([same.collect { FieldDiff fd -> new LineDiff.Op(LineDiff.Type.EQUAL, "${fd.field} = ${fd.valueA ?: fd.valueB}".toString(), pos.get(fd.field)[0], pos.get(fd.field)[1]) }])
            sb << '  </details>\n'
        }
        sb << '</section>\n'
    }

    /**
     * Render the resolved config as a diff. Each key becomes {@code key = value}
     * lines: a changed key is a Run A line then a Run B line (one hunk per key,
     * so the words that changed are highlighted within the pair), and a key on
     * one side only is a lone line for that run. Unchanged keys are context
     * lines unless {@code changedOnly} is set.
     */
    private String configDiffPanel(List<FieldDiff> config, boolean changedOnly) {
        final hunks = new ArrayList<List<LineDiff.Op>>()
        final ctx = new ArrayList<LineDiff.Op>()
        // Line numbers are each key's position in that run's flattened config.
        int na = 0
        int nb = 0
        config.each { FieldDiff fd ->
            if( fd.valueA != null ) na++
            if( fd.valueB != null ) nb++
            if( fd.changed ) {
                if( ctx ) { hunks << new ArrayList<LineDiff.Op>(ctx); ctx.clear() }
                final h = new ArrayList<LineDiff.Op>()
                if( fd.valueA != null ) h << new LineDiff.Op(LineDiff.Type.DELETE, "${fd.field} = ${fd.valueA}".toString(), na, 0)
                if( fd.valueB != null ) h << new LineDiff.Op(LineDiff.Type.INSERT, "${fd.field} = ${fd.valueB}".toString(), 0, nb)
                hunks << h
            }
            else if( !changedOnly ) {
                ctx << new LineDiff.Op(LineDiff.Type.EQUAL, "${fd.field} = ${fd.valueA != null ? fd.valueA : fd.valueB}".toString(), na, nb)
            }
        }
        if( ctx ) hunks << ctx
        if( !hunks.any { List<LineDiff.Op> h -> h.any { LineDiff.Op op -> op.type != LineDiff.Type.EQUAL } } )
            return '      <p class="diff-empty">No configuration differences between the two runs.</p>\n'
        return diffView(hunks)
    }

    // ------------------------------------------------------------- diff view

    private static final Pattern TOKEN = Pattern.compile(/\w+|\s+|[^\w\s]/)

    private static List<String> tokens(String s) {
        final out = new ArrayList<String>()
        final Matcher m = TOKEN.matcher(s ?: '')
        while( m.find() ) out.add(m.group())
        return out
    }

    /**
     * Word-level highlight of a changed line pair: the tokens only in A are
     * marked in A's line, those only in B in B's line. Very long lines fall
     * back to plain text (the whole line is already coloured).
     */
    private static List<String> wordPair(String a, String b) {
        final ta = tokens(a)
        final tb = tokens(b)
        if( ta.size() > 400 || tb.size() > 400 )
            return [esc(a), esc(b)]
        final ops = LineDiff.diff(ta, tb)
        final sa = new StringBuilder()
        final sbb = new StringBuilder()
        ops.each { LineDiff.Op op ->
            if( op.type == LineDiff.Type.EQUAL ) { sa << esc(op.text); sbb << esc(op.text) }
            else if( op.type == LineDiff.Type.DELETE ) sa << "<mark>${esc(op.text)}</mark>"
            else sbb << "<mark>${esc(op.text)}</mark>"
        }
        return [sa.toString().replace('</mark><mark>', ''), sbb.toString().replace('</mark><mark>', '')]
    }

    /** One rendered line: gutter letter plus text, laid out so wrapped text stays right of the gutter. */
    /** A unified-diff line: Run A and Run B line numbers, then the A/B mark and text. */
    private static String uline(String cls, Integer na, Integer nb, String gutter, String html) {
        return "<div class=\"cl ${cls}\"><span class=\"ln\">${na ?: ''}</span><span class=\"ln\">${nb ?: ''}</span><span class=\"gutter\">${gutter}</span><span class=\"lt\">${html}</span></div>".toString()
    }

    /** A split-diff line: one side's line number, then the A/B mark and text. */
    private static String line(String cls, Integer n, String gutter, String html) {
        return "<div class=\"cl ${cls}\"><span class=\"ln\">${n ?: ''}</span><span class=\"gutter\">${gutter}</span><span class=\"lt\">${html}</span></div>".toString()
    }

    /**
     * Render line-diff hunks in both layouts at once: an inline (unified) pane
     * and a side-by-side pane; the page's layout switch shows one of them.
     * Within each hunk a run of Run A lines followed by a run of Run B lines is
     * paired line by line, and each pair gets word-level highlighting.
     * With {@code numbered} false (a tailed log, whose real line numbers are
     * unknown) no line numbers or hunk headers are shown.
     */
    private String diffView(List<List<LineDiff.Op>> hunks, boolean numbered = true) {
        final uni = new StringBuilder()
        final left = new StringBuilder()
        final right = new StringBuilder()
        // Line numbers count from 1 through all hunks, unless an op carries
        // its own (a config key's position in the run's resolved config).
        int ca = 0
        int cb = 0
        // GitHub-style "@@ -a,n +b,m @@" headers, worked out in a first pass;
        // shown when there are several hunks or the first starts past line 1.
        final headers = new ArrayList<String>()
        int pa = 0
        int pb = 0
        hunks.each { List<LineDiff.Op> ops ->
            int sa = 0, sb = 0, na = 0, nb = 0
            ops.each { LineDiff.Op op ->
                if( op.type != LineDiff.Type.INSERT ) { pa = op.lineA ?: pa + 1; if( !sa ) sa = pa; na++ }
                if( op.type != LineDiff.Type.DELETE ) { pb = op.lineB ?: pb + 1; if( !sb ) sb = pb; nb++ }
            }
            headers << "@@ -${sa ?: pa},${na} +${sb ?: pb},${nb} @@".toString()
        }
        final firstAt = hunks ? (hunks[0].find { LineDiff.Op op -> op.lineA || op.lineB }) : null
        final showHeaders = numbered && (hunks.size() > 1 || (firstAt != null && (firstAt.lineA > 1 || firstAt.lineB > 1)))
        hunks.eachWithIndex { List<LineDiff.Op> ops, int hi ->
            if( showHeaders ) {
                final hh = "<div class=\"hunk-sep\">${esc(headers[hi])}</div>"
                uni << hh; left << hh; right << '<div class="hunk-sep"></div>'
            }
            int i = 0
            while( i < ops.size() ) {
                final op = ops[i]
                if( op.type == LineDiff.Type.EQUAL ) {
                    ca = op.lineA ?: ca + 1
                    cb = op.lineB ?: cb + 1
                    final t = esc(op.text)
                    uni << uline('eq', numbered ? ca : null, numbered ? cb : null, '', t)
                    left << line('eq', numbered ? ca : null, '', t)
                    right << line('eq', numbered ? cb : null, '', t)
                    i++
                    continue
                }
                final dels = new ArrayList<String>()
                final ins = new ArrayList<String>()
                final nas = new ArrayList<Integer>()
                final nbs = new ArrayList<Integer>()
                while( i < ops.size() && ops[i].type == LineDiff.Type.DELETE ) { ca = ops[i].lineA ?: ca + 1; nas << ca; dels << ops[i++].text }
                while( i < ops.size() && ops[i].type == LineDiff.Type.INSERT ) { cb = ops[i].lineB ?: cb + 1; nbs << cb; ins << ops[i++].text }
                final n = Math.max(dels.size(), ins.size())
                final ha = new ArrayList<String>()
                final hb = new ArrayList<String>()
                for( int k = 0; k < n; k++ ) {
                    if( k < dels.size() && k < ins.size() ) {
                        final w = wordPair(dels[k], ins[k])
                        ha << w[0]; hb << w[1]
                    }
                    else {
                        if( k < dels.size() ) ha << esc(dels[k])
                        if( k < ins.size() ) hb << esc(ins[k])
                    }
                }
                ha.eachWithIndex { String h, int k -> uni << uline('del', numbered ? nas[k] : null, null, 'A', h) }
                hb.eachWithIndex { String h, int k -> uni << uline('ins', null, numbered ? nbs[k] : null, 'B', h) }
                for( int k = 0; k < n; k++ ) {
                    left << (k < ha.size() ? line('del', numbered ? nas[k] : null, 'A', ha[k]) : line('empty', null, '', ''))
                    right << (k < hb.size() ? line('ins', numbered ? nbs[k] : null, 'B', hb[k]) : line('empty', null, '', ''))
                }
            }
        }
        // The class goes on the panes: withDiffSwitch looks for a bare <div class="dv">.
        final nl = numbered ? '' : ' no-ln'
        return """\
      <div class="dv">
        <div class="dv-inline code${nl}">${uni}</div>
        <div class="dv-split code${nl}"><div class="sr sr-head"><div>${tag('a')} ${esc(nameA)}</div><div>${tag('b')} ${esc(nameB)}</div></div><div class="sr sp"><div class="sp-col"><div class="sp-in">${left}</div></div><div class="sp-col"><div class="sp-in">${right}</div></div></div></div>
      </div>
"""
    }

    // ------------------------------------------------- processes + software

    /** One process, merging its task counts with its software environment. */
    private static class ProcRow {
        ProcessDiff pd
        DiffResult.SoftwareDiff sw
        String versionProcess
        boolean versionsChanged

        String getProcess() { pd?.process ?: sw?.process ?: versionProcess }
        boolean isSoftwareChanged() { sw != null && sw.changed }
        boolean isChanged() { (pd != null && !pd.unchanged) || softwareChanged || versionsChanged }

        /** Compact "MARKDUP only in B (3 tasks)" text for the summary. */
        String summary(HtmlReportRenderer r) {
            final name = "<span class=\"mono\">${esc(process)}</span>"
            if( pd?.added ) return "${name} runs only in ${r.tag('b')} (${pd.countB} task${pd.countB == 1 ? '' : 's'})".toString()
            if( pd?.removed ) return "${name} runs only in ${r.tag('a')} (${pd.countA} task${pd.countA == 1 ? '' : 's'})".toString()
            if( pd?.renamed ) return "${name} was <span class=\"mono\">${esc(pd.renamedFrom)}</span>".toString()
            if( softwareChanged ) return "${name}: ${softwareChange(sw)}".toString()
            if( versionsChanged ) return "${name}: reported tool versions changed".toString()
            return "${name} tasks ${pd.countA} &rarr; ${pd.countB}".toString()
        }
    }

    private static List<ProcRow> processRows(DiffResult diff) {
        final rows = new LinkedHashMap<String, ProcRow>()
        diff.processes.each { ProcessDiff pd -> rows.put(pd.process, new ProcRow(pd: pd)) }
        diff.software.each { DiffResult.SoftwareDiff sd ->
            final r = rows.get(sd.process)
            if( r != null ) r.sw = sd
            else rows.put(sd.process, new ProcRow(sw: sd))
        }
        diff.reportedVersions?.entries?.findAll { ReportedVersionComparison.Entry entry -> entry.status == 'changed' }?.each { ReportedVersionComparison.Entry entry ->
            ProcRow row = rows.get(entry.process)
            if( row == null ) {
                row = new ProcRow(versionProcess: entry.process)
                rows.put(entry.process, row)
            }
            row.versionsChanged = true
        }
        return new ArrayList<ProcRow>(rows.values())
    }

    private void renderProcesses(StringBuilder sb, DiffResult diff) {
        final rows = processRows(diff)
        final changed = rows.findAll { ProcRow r -> r.changed }
        final same = rows.findAll { ProcRow r -> !r.changed }
        sb << '<section id="processes" class="section">\n'
        sb << heading('Processes &amp; software', "${changed.size()} differ",
                '<ul><li>Task count, container and Conda spec for each process.</li><li>The change labels are read from the image names and tags, not from the tools inside the images.</li><li><strong>new tool version</strong>: same tool names, a version in the tag changed.</li><li><strong>image rebuilt</strong>: same tools and versions, new image (for example, a new Wave build).</li><li><strong>different tools</strong>: the tool names changed. A tool repackaged under a new image name (for example <code>samtools</code> to <code>htslib_samtools</code>) shows here too.</li><li><strong>conda changed</strong>: same container, different Conda spec.</li><li>Hover a tool name to see the full image.</li></ul>')
        if( changed ) {
            sb << '  <table class="proc">\n'
            sb << '    <thead><tr><th>Process</th><th>Tasks</th><th>Software</th><th>Change</th></tr></thead>\n  <tbody>\n'
            changed.each { ProcRow r -> sb << procRow(r) }
            sb << '  </tbody>\n  </table>\n'
        }
        else {
            sb << '  <p class="mode-note">No process or software differences.</p>\n'
        }
        if( same ) {
            sb << "  <details class=\"fold\">${foldSummary("${same.size()} identical")}\n"
            sb << '    <table class="proc">\n'
            sb << '      <thead><tr><th>Process</th><th>Tasks</th><th>Software</th><th>Change</th></tr></thead>\n    <tbody>\n'
            same.each { ProcRow r -> sb << procRow(r) }
            sb << '    </tbody>\n    </table>\n  </details>\n'
        }
        if( diff.reportedVersions != null )
            renderReportedVersions(sb, diff.reportedVersions)
        sb << '</section>\n'
    }

    private void renderReportedVersions(StringBuilder sb, ReportedVersionComparison comparison) {
        sb << '<h3>Reported tool versions</h3>\n'
        sb << '<p class="mode-note">Reported values are observations, not inferred container contents. Not reported does not mean a tool was added or removed.</p>\n'
        if( !comparison.runA.complete || !comparison.runB.complete )
            sb << '<p class="mode-note">Reported version comparison is incomplete; missing data is not evidence of no change.</p>\n'
        comparison.runA.warnings.each { String warning -> sb << "<p class=\"mode-note\">Run A: ${esc(warning)}</p>\n" }
        comparison.runB.warnings.each { String warning -> sb << "<p class=\"mode-note\">Run B: ${esc(warning)}</p>\n" }
        final entries = comparison.entries.findAll { ReportedVersionComparison.Entry entry -> entry.status != 'unchanged' }
        if( entries.isEmpty() ) {
            sb << '<p class="mode-note">No differences among reported versions.</p>\n'
            return
        }
        sb << '<table><thead><tr><th>Process</th><th>Tool</th><th>Run A</th><th>Run B</th><th>Assessment</th></tr></thead><tbody>\n'
        entries.each { ReportedVersionComparison.Entry entry ->
            final before = entry.versionsA.isEmpty() ? 'Not reported' : entry.versionsA.collect { String v -> esc(v) }.join(', ')
            final after = entry.versionsB.isEmpty() ? 'Not reported' : entry.versionsB.collect { String v -> esc(v) }.join(', ')
            sb << "<tr><td>${esc(entry.process)}</td><td>${esc(entry.tool)}</td><td>${before}</td><td>${after}</td><td>${esc(entry.status)}</td></tr>\n"
        }
        sb << '</tbody></table>\n'
    }

    private String procRow(ProcRow r) {
        final pd = r.pd
        String tasks = '<span class="mu">—</span>'
        String pill = '<span class="pill unchanged">identical</span>'
        if( pd != null ) {
            tasks = pd.countA == pd.countB ? "${pd.countA}".toString()
                    : "${pd.countA} &rarr; <strong>${pd.countB}</strong>".toString()
            if( pd.added ) pill = '<span class="pill added"><strong>B</strong> only</span>'
            else if( pd.removed ) pill = '<span class="pill removed"><strong>A</strong> only</span>'
            else if( pd.renamed ) pill = '<span class="pill renamed">renamed</span>'
            else if( pd.changed ) pill = '<span class="pill changed">task count</span>'
        }
        if( r.softwareChanged && (pd == null || pd.unchanged || pd.changed) ) {
            final what = softwareKind(r.sw)
            pill = pd?.changed ? "<span class=\"pill changed\">task count, ${what}</span>" : "<span class=\"pill changed\">${what}</span>"
        }
        else if( r.versionsChanged && (pd == null || pd.unchanged) )
            pill = '<span class="pill changed">reported version</span>'
        final was = pd?.renamed ? "<span class=\"rename-from\" title=\"${esc(pd.renameEvidence.join('; '))}\">was ${esc(pd.renamedFrom)}</span>" : ''
        return "    <tr id=\"${anchor('proc', r.process)}\"><th class=\"mono\">${esc(r.process)}${was}</th><td class=\"mono\">${tasks}</td><td class=\"mono small\">${softwareCell(r.sw)}</td><td>${pill}</td></tr>\n"
    }

    private static final Pattern VERSION = Pattern.compile(/^v?\d+(\.\d+)+[\w.+-]*$/)

    /**
     * Short tool name for a container image:
     * "quay.io/biocontainers/fastqc:0.12.1--hdfd78af_0" → "fastqc 0.12.1".
     * Tags that are not versions (e.g. a Wave build hash) are dropped.
     */
    static String toolName(String image) {
        if( !image )
            return '—'
        String last = image.contains('/') ? image.substring(image.lastIndexOf('/') + 1) : image
        String name = last
        String version = null
        final colon = last.lastIndexOf(':')
        if( colon > 0 ) {
            name = last.substring(0, colon)
            final t = last.substring(colon + 1)
            final v = t.contains('--') ? t.substring(0, t.indexOf('--')) : t
            if( VERSION.matcher(v).matches() )
                version = v
        }
        // Wave "community" images join their packages with underscores.
        if( image.contains('wave.seqera.io/library/') )
            name = name.replace('_', ' · ')
        return version ? "${name} ${version}".toString() : name
    }

    private static String toolList(List<String> images) {
        return images.collect { String i -> toolName(i) }.join(', ')
    }

    /** Tool names without versions, to tell a version bump from a tool swap. */
    private static String toolBase(List<String> images) {
        return images.collect { String i -> toolName(i).replaceAll(/ v?\d[\w.+-]*$/, '') }.sort().join(',')
    }

    /** What kind of software change: new tool version, image rebuilt, different tools or conda. */
    private static String softwareKind(DiffResult.SoftwareDiff sw) {
        if( sw.containerChanged ) {
            if( !sw.containersA || !sw.containersB ) return 'different tools'
            if( toolList(sw.containersA) == toolList(sw.containersB) ) return 'image rebuilt'
            if( toolBase(sw.containersA) == toolBase(sw.containersB) ) return 'new tool version'
            return 'different tools'
        }
        return 'conda changed'
    }

    private static String softwareChange(DiffResult.SoftwareDiff sw) {
        final kind = softwareKind(sw)
        if( kind == 'image rebuilt' )
            return "${esc(toolList(sw.containersA))} image rebuilt".toString()
        if( sw.containerChanged )
            return "${shortVal(toolList(sw.containersA) ?: null, 'a')} &rarr; ${shortVal(toolList(sw.containersB) ?: null, 'b')}".toString()
        return "${shortVal(sw.condaA.join(', ') ?: null, 'a')} &rarr; ${shortVal(sw.condaB.join(', ') ?: null, 'b')}".toString()
    }

    /** Software cell: tool names (full image on hover); A → B in run colours when the names changed. */
    private static String softwareCell(DiffResult.SoftwareDiff sw) {
        if( sw == null )
            return '<span class="mu">—</span>'
        final parts = new ArrayList<String>()
        if( sw.containersA || sw.containersB ) {
            final la = toolList(sw.containersA)
            final lb = toolList(sw.containersB)
            if( !sw.containerChanged || la == lb ) {
                final String title = sw.containerChanged ? "A: ${sw.containersA.join(', ')}\nB: ${sw.containersB.join(', ')}".toString() : sw.containersA.join(', ')
                parts << "<span title=\"${esc(title)}\">${esc(la ?: lb)}</span>".toString()
            }
            else {
                final a = sw.containersA ? "<mark class=\"ma\" title=\"${esc(sw.containersA.join(', '))}\">${esc(la)}</mark>" : '<span class="mu">—</span>'
                final b = sw.containersB ? "<mark class=\"mb\" title=\"${esc(sw.containersB.join(', '))}\">${esc(lb)}</mark>" : '<span class="mu">—</span>'
                parts << "${a} &rarr; ${b}".toString()
            }
        }
        if( sw.condaA || sw.condaB ) {
            if( !sw.condaChanged )
                parts << "conda: ${esc(sw.condaA.join(', '))}".toString()
            else {
                final a = sw.condaA ? "<mark class=\"ma\">${esc(sw.condaA.join(', '))}</mark>" : '<span class="mu">—</span>'
                final b = sw.condaB ? "<mark class=\"mb\">${esc(sw.condaB.join(', '))}</mark>" : '<span class="mu">—</span>'
                parts << "conda: ${a} &rarr; ${b}".toString()
            }
        }
        return parts ? parts.join('<br>') : '<span class="mu">—</span>'
    }

    // ------------------------------------------------------------ performance

    private void renderRegressions(StringBuilder sb, DiffResult diff) {
        sb << '<section id="regressions" class="section">\n'
        final thr = trim(diff.perfThreshold)
        final slower = diff.regressions.count { RegressionDiff r -> r.regression } as int
        final faster = diff.regressions.size() - slower
        sb << heading('Performance', diff.regressions ? "${slower} slower · ${faster} faster in B" : null,
                "<ul><li>Runtime (<code>realtime</code>) and peak memory (<code>peak_rss</code>, <code>peak_vmem</code>) of matched tasks that changed by &ge; ${esc(thr)}%. Runtime changes under 1 second are ignored.</li><li>Each arrow goes from ${tag('a')} to ${tag('b')} (log scale).</li><li><strong>Same work</strong>: same cache hash, so the change comes from the environment. Nextflow mixes the session id into the hash, so this can only show for runs of one session (<code>-resume</code>), and is usually empty.</li><li>For information only. With <code>--verbose</code>, a change here also breaks the <strong>identical</strong> verdict and triggers <code>--fail-on-change</code>.</li></ul>")
        if( diff.regressions.isEmpty() ) {
            sb << "  <p class=\"mode-note\">No task metric (realtime, peak RSS, peak VMEM) changed by &ge; ${esc(thr)}% between the runs.</p>\n"
            sb << '</section>\n'
            return
        }
        // One dumbbell plot per metric (they have different units), then the
        // exact values as a folded table (open, with the plots hidden, on phones).
        final byMetric = new LinkedHashMap<String, List<RegressionDiff>>()
        diff.regressions.each { RegressionDiff r ->
            List<RegressionDiff> l = byMetric.get(r.metric)
            if( l == null ) { l = new ArrayList<RegressionDiff>(); byMetric.put(r.metric, l) }
            l.add(r)
        }
        byMetric.each { String metric, List<RegressionDiff> rows -> sb << regressionPlot(rows) }
        sb << "  <details class=\"fold values-fold\">${foldSummary('Values table')}\n"
        sb << '  <table class="proc">\n'
        sb << "    <thead><tr><th>Task</th><th>Metric</th>${runTh('a')}${runTh('b')}<th>B compared with A</th><th>Same work</th></tr></thead>\n  <tbody>\n"
        diff.regressions.each { RegressionDiff r ->
            sb << "    <tr><th class=\"mono\">${esc(r.taskKey)}</th>"
            sb << "<td>${esc(r.label)}</td>"
            sb << "<td class=\"mono\">${esc(Format.orNa(r.displayA))}</td>"
            sb << "<td class=\"mono\">${esc(Format.orNa(r.displayB))}</td>"
            sb << "<td>${verdictPill(r)} <span class=\"mu mono small\">${esc(Format.signedPct(r.pctDelta))}</span></td>"
            sb << "<td>${r.sameHash ? '✓' : ''}</td></tr>\n"
        }
        sb << '  </tbody>\n  </table>\n  </details>\n'
        sb << '</section>\n'
    }

    /** Trim a whole-number threshold to an integer string (25.0 -> "25"). */
    private static String trim(double value) {
        return value == Math.floor(value) ? String.valueOf((long) value) : String.valueOf(value)
    }

    private static boolean isTimeMetric(String metric) { metric == 'realtime' }

    /** "2.4×" fold change between two positive values, or null when not computable. */
    private static String foldText(Long a, Long b) {
        if( a == null || b == null )
            return null
        if( a <= 0L || b <= 0L )
            return a == b ? '1.0×' : (b > a ? 'new' : 'gone')
        final r = Math.max(a, b) / (double) Math.min(a, b)
        return (r >= 10 ? String.format(Locale.ROOT, '%.0f', r) : String.format(Locale.ROOT, '%.1f', r)) + '×'
    }

    /** "B 2.4× slower" verdict pill for a regression row. */
    private static String verdictPill(RegressionDiff r) {
        final worse = r.regression
        return "<span class=\"vp ${worse ? 'slow' : 'fast'}\"><i>${worse ? '▲' : '▼'}</i>${esc(pillLabel(r))}</span>".toString()
    }

    /** "▲ B 1.4× slower"-style pill used in the run cards. */
    private static String ratioText(Long a, Long b) {
        final f = foldText(a, b)
        if( f == null || a == b )
            return ''
        final worse = b > a
        return "<span class=\"vp ${worse ? 'slow' : 'fast'} small\"><i>${worse ? '▲' : '▼'}</i>${esc(foldPhrase(f, worse ? 'slower' : 'faster'))}</span>".toString()
    }

    // Geometry for the dumbbell plot (user-space SVG units).
    private static final int RP_W       = 1060
    private static final int RP_LABEL_W = 190
    private static final int RP_TOP     = 30
    private static final int RP_ROW_H   = 30
    private static final int RP_GROUP_H = 26
    private static final double RP_CHAR = 7.3d

    /**
     * Render one metric's flagged rows as an inline-SVG dumbbell plot: an arrow
     * from the Run A value (blue dot) to the Run B value (orange dot) on a
     * shared log scale, grouped by process. The label always sits next to B, on
     * whichever side B lands, and carries the verdict: the values, a ▲/▼ icon
     * and how B compares in words, coloured slower (red) or faster (teal).
     * Like the DAG diagram it needs no JS or external assets.
     */
    private String regressionPlot(List<RegressionDiff> regressions) {
        final rows = regressions.findAll { RegressionDiff r -> r.valueA != null && r.valueB != null }
        if( rows.isEmpty() )
            return ''
        final metric = rows.first().metric
        final time = isTimeMetric(metric)

        // Group rows by process, keeping the comparator's order within a group.
        final byProc = new LinkedHashMap<String, List<RegressionDiff>>()
        rows.each { RegressionDiff r ->
            final p = r.process ?: r.taskKey
            List<RegressionDiff> l = byProc.get(p)
            if( l == null ) { l = new ArrayList<RegressionDiff>(); byProc.put(p, l) }
            l.add(r)
        }

        // Log domain over every positive value; zeros sit at the low edge.
        double lo = Double.MAX_VALUE, hi = 0d
        rows.each { RegressionDiff r ->
            [r.valueA, r.valueB].each { Long v -> if( v != null && v > 0 ) { lo = Math.min(lo, v as double); hi = Math.max(hi, v as double) } }
        }
        if( hi <= 0d ) { lo = 1d; hi = 10d }
        if( lo == hi ) { lo = lo / 2d; hi = hi * 2d }
        final lgLo = Math.log10(lo) - 0.08d
        final lgHi = Math.log10(hi) + 0.08d

        // Reserve room for labels on the side(s) they appear.
        double leftW = 0d, rightW = 0d
        rows.each { RegressionDiff r ->
            final w = labelWidth(r)
            if( (r.valueB ?: 0L) >= (r.valueA ?: 0L) ) rightW = Math.max(rightW, w) else leftW = Math.max(leftW, w)
        }
        final x0 = RP_LABEL_W + (leftW > 0 ? leftW + 26 : 10)
        final x1 = RP_W - (rightW > 0 ? rightW + 26 : 20)
        final scale = { Long v ->
            final lg = (v == null || v <= 0) ? lgLo : Math.log10(v as double)
            return x0 + (x1 - x0) * (lg - lgLo) / (lgHi - lgLo)
        }

        int h = RP_TOP
        byProc.each { String p, List<RegressionDiff> l -> h += RP_GROUP_H + l.size() * RP_ROW_H + 8 }
        h += 6

        final svg = new StringBuilder()
        svg << "  <div class=\"rp-plot\">\n"
        svg << "    <div class=\"rp-title\">${esc(rows.first().label)}</div>\n"
        svg << "    <svg class=\"rp-svg\" viewBox=\"0 0 ${RP_W} ${h}\" width=\"${RP_W}\" height=\"${h}\" role=\"img\" aria-label=\"${esc(rows.first().label)}: Run A to Run B per task\">\n"
        // One marker per plot, so each SVG's id is unique on the page.
        svg << "      <defs><marker id=\"rp-ah-${esc(metric)}\" viewBox=\"0 0 10 10\" refX=\"9\" refY=\"5\" markerWidth=\"7\" markerHeight=\"7\" markerUnits=\"userSpaceOnUse\" orient=\"auto\"><path class=\"rp-ahp\" d=\"M0 0L10 5L0 10z\"/></marker></defs>\n"
        niceTicks(lgLo, lgHi).each { double v ->
            final x = fmt(scale(Math.round(v) as Long) as double)
            svg << "      <line class=\"rp-grid\" x1=\"${x}\" y1=\"${RP_TOP - 8}\" x2=\"${x}\" y2=\"${h - 4}\"/>"
            svg << "<text class=\"rp-tick\" x=\"${x}\" y=\"14\" text-anchor=\"middle\">${esc(time ? Format.duration(Math.round(v) as Long) : Format.bytes(Math.round(v) as Long))}</text>\n"
        }
        int y = RP_TOP
        byProc.each { String proc, List<RegressionDiff> l ->
            y += 14
            svg << "      <a class=\"rp-link\" href=\"#${anchor('proc', proc)}\"><title>Go to ${esc(proc)} in Processes</title><text class=\"rp-grp\" x=\"0\" y=\"${y}\">${esc(proc)}</text></a>\n"
            y += RP_GROUP_H - 14
            l.each { RegressionDiff r ->
                y += RP_ROW_H / 2 as int
                final xa = scale(r.valueA) as double
                final xb = scale(r.valueB) as double
                final d = xb >= xa ? 1 : -1
                final title = "${r.taskKey}, ${r.label}: ${Format.orNa(r.displayA)} → ${Format.orNa(r.displayB)} (${Format.signedPct(r.pctDelta)})${r.sameHash ? ', identical work' : ''}".toString()
                svg << "      <g class=\"rp-row ${r.regression ? 'worse' : 'better'}\"><title>${esc(title)}</title>"
                svg << "<a class=\"rp-link\" href=\"#${anchor('task', r.taskKey)}\"><text class=\"rp-lbl\" x=\"16\" y=\"${y + 4}\">${esc(rowName(r))}</text></a>"
                if( r.sameHash )
                    svg << "<text class=\"rp-same\" x=\"${RP_LABEL_W - 8}\" y=\"${y + 4}\" text-anchor=\"end\">= identical work</text>"
                if( Math.abs(xb - xa) > 12 )
                    svg << "<line class=\"rp-stick\" x1=\"${fmt(xa)}\" y1=\"${y}\" x2=\"${fmt(xb - d * 9)}\" y2=\"${y}\" marker-end=\"url(#rp-ah-${esc(metric)})\"/>"
                svg << "<circle class=\"rp-a\" cx=\"${fmt(xa)}\" cy=\"${y}\" r=\"6\"/><circle class=\"rp-b\" cx=\"${fmt(xb)}\" cy=\"${y}\" r=\"6\"/>"
                // Label next to B: "A → B" times, then the verdict pill.
                final tt = "${Format.orNa(r.displayA)} → ${Format.orNa(r.displayB)}".toString()
                final tw = tt.length() * RP_CHAR
                final pillText = pillLabel(r)
                final pw = pillText.length() * RP_CHAR + 32
                final double tx = d > 0 ? xb + 14 : xb - 14 - tw
                final double px = d > 0 ? tx + tw + 12 : tx - 12 - pw
                svg << "<text class=\"rp-val\" x=\"${fmt(tx)}\" y=\"${y + 4}\">${esc(tt)}</text>"
                final cx = px + 12
                final tri = r.regression
                        ? "M${fmt(cx)} ${y - 3.5} L${fmt(cx + 4)} ${y + 3} L${fmt(cx - 4)} ${y + 3}z"
                        : "M${fmt(cx)} ${y + 3.5} L${fmt(cx + 4)} ${y - 3} L${fmt(cx - 4)} ${y - 3}z"
                svg << "<rect class=\"rp-pill\" x=\"${fmt(px)}\" y=\"${y - 11}\" width=\"${fmt(pw)}\" height=\"22\" rx=\"11\"/>"
                svg << "<circle class=\"rp-ico\" cx=\"${fmt(cx)}\" cy=\"${y}\" r=\"8\"/><path class=\"rp-tri\" d=\"${tri}\"/>"
                svg << "<text class=\"rp-verdict\" x=\"${fmt(px + 25)}\" y=\"${y + 4}\">${esc(pillText)}</text></g>\n"
                y += RP_ROW_H - (RP_ROW_H / 2 as int)
            }
            y += 8
        }
        svg << '    </svg>\n'
        svg << "    <div class=\"rp-legend\"><span>${tag('a')} ${esc(nameA)}</span><span>${tag('b')} ${esc(nameB)}</span><span class=\"mu\">log scale · arrow points from A to B</span></div>\n"
        svg << '  </div>\n'
        return svg.toString()
    }

    /** Row label inside a process group: the task tag, or the whole key when untagged. */
    private static String rowName(RegressionDiff r) {
        final key = r.taskKey ?: ''
        if( r.process && key.startsWith(r.process + ' (') && key.endsWith(')') )
            return key.substring(r.process.length() + 2, key.length() - 1)
        return key.length() > 24 ? key.substring(0, 23) + '…' : key
    }

    /** "B 2.4× slower": always names B, the run being compared with A. */
    private static String pillLabel(RegressionDiff r) {
        final time = isTimeMetric(r.metric)
        final word = r.regression ? (time ? 'slower' : 'heavier') : (time ? 'faster' : 'lighter')
        return foldPhrase(foldText(r.valueA, r.valueB), word)
    }

    /**
     * "B 2.4× slower", or, when one side is zero and no ratio exists,
     * "B slower, from zero" (A was zero) / "B faster, to zero" (B is zero).
     */
    private static String foldPhrase(String fold, String word) {
        if( fold == 'new' ) return "B ${word}, from zero".toString()
        if( fold == 'gone' ) return "B ${word}, to zero".toString()
        return fold == null ? "B ${word}".toString() : "B ${fold} ${word}".toString()
    }

    private static double labelWidth(RegressionDiff r) {
        final tt = "${Format.orNa(r.displayA)} → ${Format.orNa(r.displayB)}".toString()
        return tt.length() * RP_CHAR + 12 + pillLabel(r).length() * RP_CHAR + 32 + 14
    }

    /** 1-2-5 gridline values (in raw units) inside a log10 domain. */
    private static List<Double> niceTicks(double lgLo, double lgHi) {
        final out = new ArrayList<Double>()
        for( int e = (int) Math.floor(lgLo); e <= (int) Math.ceil(lgHi); e++ ) {
            [1d, 2d, 5d].each { double m ->
                final v = m * Math.pow(10, e)
                final lg = Math.log10(v)
                if( lg >= lgLo && lg <= lgHi && v >= 1d )
                    out.add(v)
            }
        }
        // Keep the axis readable: thin out to at most ~7 ticks.
        if( out.size() > 7 )
            return out.findAll { Double v -> Math.abs(Math.log10(v) - Math.round(Math.log10(v))) < 1e-9 }
        return out
    }

    // ------------------------------------------------------------ efficiency

    private void renderEfficiency(StringBuilder sb, DiffResult diff) {
        // No nav entry without data, so no section either.
        if( !diff.hasEfficiency() )
            return
        sb << '<section id="efficiency" class="section">\n'
        sb << heading('Resource efficiency', null,
                '<ul><li>CPU and memory use against the request of each process: the highest average CPU use (<code>%cpu</code>) and the highest peak memory (<code>peak_rss</code>) of its tasks.</li><li><strong>over-provisioned</strong>: used less than 50%.</li><li><strong>tight</strong>: used 90% or more. Risk of OOM kills or throttling.</li><li>For information only. It does not change the verdict.</li></ul>')
        sb << '  <table class="proc">\n'
        sb << "    <thead><tr><th>Process</th><th>CPU eff. ${tag('a')}</th><th>CPU eff. ${tag('b')}</th><th>CPU</th>"
        sb << "<th>Mem eff. ${tag('a')}</th><th>Mem eff. ${tag('b')}</th><th>Mem</th></tr></thead>\n  <tbody>\n"
        diff.efficiency.each { DiffResult.ProcessEfficiency e ->
            sb << "    <tr><th class=\"mono\">${esc(e.process)}</th>"
            sb << "<td class=\"mono\">${esc(Format.pct(e.cpuEffA()))}</td>"
            sb << "<td class=\"mono\">${esc(Format.pct(e.cpuEffB()))}</td>"
            sb << "<td>${effPill(e.cpuClassB() ?: e.cpuClassA())}</td>"
            sb << "<td class=\"mono\">${esc(Format.pct(e.memEffA()))}</td>"
            sb << "<td class=\"mono\">${esc(Format.pct(e.memEffB()))}</td>"
            sb << "<td>${effPill(e.memClassB() ?: e.memClassA())}</td></tr>\n"
        }
        sb << '  </tbody>\n  </table>\n'
        sb << '</section>\n'
    }

    /** Efficiency class pill: tight (amber, a risk), over-provisioned (outlined), right-sized (dashed). */
    private static String effPill(String cls) {
        if( cls == null )
            return '<span class="mono">—</span>'
        if( cls == 'tight' )
            return '<span class="pill warn">tight</span>'
        if( cls == 'over' )
            return '<span class="pill changed">over-provisioned</span>'
        return '<span class="pill unchanged">right-sized</span>'
    }

    // ---------------------------------------------------------------- lists

    /**
     * An expandable row in a list: a chevron, then the given cells, then a
     * hidden body. Used for tasks, output files and logs so they read as one
     * table rather than separate panels.
     */
    private static String listRow(String cls, String cells, String rawBody, String extraAttr = '') {
        final body = withDiffSwitch(rawBody)
        return """\
    <div class="trow ${cls}"${extraAttr}>
      <div class="trow-hdr" role="button" tabindex="0" aria-expanded="false" onclick="toggleTask(this)"><span class="chev">▸</span>${cells}<span class="row-act"></span></div>
      <div class="trow-body">
${body}      </div>
    </div>
"""
    }

    /**
     * Put the Unified / Split switch beside the first diff of an expanded row:
     * at the right of the label line just above it, or on its own line.
     * All switches set the same page-wide layout.
     */
    private static String withDiffSwitch(String body) {
        final dv = body.indexOf('<div class="dv">')
        if( dv < 0 )
            return body
        final lf = body.lastIndexOf('<div class="log-file">', dv)
        if( lf >= 0 ) {
            final end = body.indexOf('</div>', lf)
            if( end > 0 && end < dv && body.substring(end + 6, dv).trim().isEmpty() )
                return body.substring(0, end) + "<span class=\"dv-switch\">${DIFF_SWITCH}</span>" + body.substring(end)
        }
        return body.substring(0, dv) + "<div class=\"log-file dv-bar\"><span class=\"dv-switch\">${DIFF_SWITCH}</span></div>" + body.substring(dv)
    }

    // ------------------------------------------------------------- outputs

    private void renderOutputs(StringBuilder sb, DiffResult diff) {
        if( diff.diffOutputs )
            renderTaskFiles(sb, 'outputs', 'Output files', 'output', diff.outputsNote, diff.outputs)
    }

    private void renderInputs(StringBuilder sb, DiffResult diff) {
        if( diff.diffInputs )
            renderTaskFiles(sb, 'inputs', 'Input files', 'input', diff.inputsNote, diff.inputs)
    }

    /** One section of per-task file comparisons (outputs or staged inputs). */
    private void renderTaskFiles(StringBuilder sb, String id, String title, String noun, String note, List<DiffResult.OutputDiff> diffs) {
        final changed = diffs.findAll { DiffResult.OutputDiff od -> od.hasChanges() }
        final same = diffs.findAll { DiffResult.OutputDiff od -> !od.hasChanges() }
        final nFiles = changed.sum(0) { DiffResult.OutputDiff od -> od.files.count { it.kind != Kind.UNCHANGED } } as int
        sb << "<section id=\"${id}\" class=\"section\">\n"
        final about = "<ul><li>The ${noun} files of each task, matched by path.</li><li>Compared by size and content hash. Changed text files get a diff.</li><li>Click a row to see its files.</li></ul>" + aboutNote(note)
        sb << heading(title, changed ? "${plural(nFiles, 'file differs', 'files differ')} in ${plural(changed.size(), 'task', 'tasks')}" : null, about)
        if( changed.isEmpty() ) {
            sb << "  <p class=\"mode-note\">No ${noun}-file differences were detected across the compared tasks.</p>\n"
            sb << '</section>\n'
            return
        }
        sb << '  <div class="tlist">\n'
        sb << '    <div class="tlist-head"><span></span><span>Task</span><span>Files</span><span>Process</span><span></span></div>\n'
        changed.each { DiffResult.OutputDiff od ->
            final files = od.files.findAll { it.kind != Kind.UNCHANGED }
            final sameFiles = od.files.findAll { it.kind == Kind.UNCHANGED }
            final counts = new ArrayList<String>()
            final c = files.count { it.kind == Kind.CHANGED } as int
            final a = files.count { it.kind == Kind.REMOVED } as int
            final b = files.count { it.kind == Kind.ADDED } as int
            if( c ) counts << "${c} changed".toString()
            if( a ) counts << "${a} only in A".toString()
            if( b ) counts << "${b} only in B".toString()
            if( sameFiles ) counts << "${sameFiles.size()} identical".toString()
            final body = new StringBuilder()
            body << fileTable(files)
            files.findAll { it.kind == Kind.CHANGED && it.hasLineDiff() }.each { DiffResult.OutputFileDiff f ->
                body << fileDiffHead(f)
                body << diffView([f.ops])
            }
            if( sameFiles ) {
                body << "      <details class=\"fold\">${foldSummary("${sameFiles.size()} identical file${sameFiles.size() == 1 ? '' : 's'}")}"
                body << "<ul class=\"plain-list mono\">${sameFiles.collect { "<li>${esc(it.path)}</li>" }.join('')}</ul></details>\n"
            }
            sb << listRow('changed', "<span class=\"task-key mono\">${esc(od.taskKey)}</span><span class=\"task-sum\">${counts.join(' · ')}</span><span class=\"task-proc\">${esc(od.process)}</span>", body.toString())
        }
        sb << '  </div>\n'
        if( same )
            sb << "  <details class=\"fold\">${foldSummary("${same.size()} task${same.size() == 1 ? '' : 's'} with identical ${noun}s")}<ul class=\"plain-list mono\">${same.collect { DiffResult.OutputDiff od -> "<li>${esc(od.taskKey)}</li>" }.join('')}</ul></details>\n"
        sb << '</section>\n'
    }

    /** File rows: path, kind pill, size A → B (and hash when the size is equal). */
    private String fileTable(List<DiffResult.OutputFileDiff> files) {
        final t = new StringBuilder()
        t << "      <table class=\"kv files\"><thead><tr><th>File</th><th>Change</th>${runTh('a')}${runTh('b')}</tr></thead><tbody>\n"
        files.each { DiffResult.OutputFileDiff f ->
            final pill = f.kind == Kind.ADDED ? '<span class="pill added"><strong>B</strong> only</span>'
                    : (f.kind == Kind.REMOVED ? '<span class="pill removed"><strong>A</strong> only</span>'
                    : (f.hasLineDiff() ? "<span class=\"pill changed\">${f.linesRemoved() + f.linesAdded()} lines</span>" : '<span class="pill changed">content</span>'))
            final gz = f.decompressed ? ' <span class="tag-auto" title="Both files are gzip; compared by decompressed content">gunzipped</span>' : ''
            t << "        <tr><th class=\"mono\">${esc(f.path)}${gz}</th><td>${pill}</td>"
            t << "<td class=\"mono small\">${esc(sizeCell(f.sizeA, f.hashA))}</td>"
            t << "<td class=\"mono small\">${esc(sizeCell(f.sizeB, f.hashB))}</td></tr>\n"
        }
        t << '      </tbody></table>\n'
        return t.toString()
    }

    private static String fileDiffHead(DiffResult.OutputFileDiff f) {
        final s = new StringBuilder()
        s << "      <div class=\"log-file\"><span class=\"mono\">${esc(f.path)}</span> "
        s << "<span class=\"mu\">${f.linesRemoved()} line${f.linesRemoved() == 1 ? '' : 's'} A · ${f.linesAdded()} line${f.linesAdded() == 1 ? '' : 's'} B</span>"
        if( f.truncated )
            s << ' <span class="tag-auto" title="Diff capped at the line limit">truncated</span>'
        if( f.approximate )
            s << ' <span class="tag-auto" title="Too many lines differ for a line-by-line match, so the changed block is shown whole">block diff</span>'
        s << "</div>\n"
        return s.toString()
    }

    // ----------------------------------------------------------- published

    /**
     * Published-outputs section: a run-level comparison of the two
     * {@code publishDir}/{@code outdir} trees. Unlike {@link #renderOutputs},
     * published files are not grouped per task (they are not reliably
     * attributable to one), so each changed file is one expandable row.
     */
    private void renderPublished(StringBuilder sb, DiffResult diff) {
        if( !diff.diffPublished )
            return
        final pd = diff.published
        final all = pd == null ? [] as List<DiffResult.OutputFileDiff> : pd.files
        final changed = all.findAll { DiffResult.OutputFileDiff f -> f.kind != Kind.UNCHANGED }
        final same = all.findAll { DiffResult.OutputFileDiff f -> f.kind == Kind.UNCHANGED }
        sb << '<section id="published" class="section">\n'
        sb << heading('Published outputs', changed ? plural(changed.size(), 'file differs', 'files differ') : null,
                '<ul><li>The published output folders of the two runs, compared file by file.</li></ul>' + aboutNote(diff.publishedNote),
                changed.any { it.hasLineDiff() })
        if( changed.isEmpty() ) {
            sb << '  <p class="mode-note">No published-output differences were detected between the two directories.</p>\n'
            sb << '</section>\n'
            return
        }
        sb << fileTable(changed)
        changed.findAll { it.kind == Kind.CHANGED && it.hasLineDiff() }.each { DiffResult.OutputFileDiff f ->
            sb << "  <details class=\"fold\">${foldSummary("Line diff: <span class=\"mono\">${esc(f.path)}</span>")}\n"
            sb << diffView([f.ops])
            sb << '  </details>\n'
        }
        if( same )
            sb << "  <details class=\"fold\">${foldSummary("${same.size()} identical file${same.size() == 1 ? '' : 's'}")}<ul class=\"plain-list mono\">${same.collect { "<li>${esc(it.path)}</li>" }.join('')}</ul></details>\n"
        sb << '</section>\n'
    }

    /** Compact "size · hash" cell for an output file, or an em dash when absent. */
    private static String sizeCell(Long size, String hash) {
        if( size == null )
            return Format.NA
        return hash ? "${size} B · ${hash}".toString() : "${size} B".toString()
    }

    // --------------------------------------------------------------- logs

    private void renderLogs(StringBuilder sb, DiffResult diff) {
        if( !diff.diffLogs )
            return
        // Same order as the comparator (by process, then task), so a process's
        // tasks stay together.
        final changed = diff.logs.findAll { DiffResult.LogDiff ld -> ld.hasChanges() }
        final same = diff.logs.findAll { DiffResult.LogDiff ld -> !ld.hasChanges() }
        sb << '<section id="logs" class="section">\n'
        sb << heading('Task logs', changed ? "${changed.size()} differ" : null,
                '<ul><li><code>.command.out</code>, <code>.command.err</code> and <code>.command.log</code> of each task, with exit code and status.</li><li>Logs often change between runs. For information only.</li><li>Click a row to see its diffs.</li></ul>' + aboutNote(diff.logsNote))
        if( changed.isEmpty() ) {
            sb << '  <p class="mode-note">No task log differences were detected across the compared tasks.</p>\n'
            sb << '</section>\n'
            return
        }
        sb << '  <div class="tlist">\n'
        sb << '    <div class="tlist-head"><span></span><span>Task</span><span>What differs</span><span>Process</span><span></span></div>\n'
        changed.each { DiffResult.LogDiff ld ->
            final failedSide = DiffResult.failedExit(ld.exitB) ? 'b' : (DiffResult.failedExit(ld.exitA) ? 'a' : null)
            final bits = new ArrayList<String>()
            if( failedSide ) bits << "<span class=\"fail-mark\">✕ failed in ${failedSide.toUpperCase()}</span>".toString()
            if( ld.exitChanged ) bits << "exit ${esc(ld.exitA ?: Format.NA)} &rarr; ${esc(ld.exitB ?: Format.NA)}".toString()
            bits << ld.changedLogs().collect { DiffResult.LogFileDiff f -> f.name }.join(', ')
            final body = new StringBuilder()
            ld.changedLogs().each { DiffResult.LogFileDiff f ->
                final label = f.kind == Kind.ADDED ? '<span class="pill added"><strong>B</strong> only</span>'
                        : (f.kind == Kind.REMOVED ? '<span class="pill removed"><strong>A</strong> only</span>' : '<span class="pill changed">changed</span>')
                body << "      <div class=\"log-file\"><span class=\"mono\">${esc(f.name)}</span> ${label}"
                if( f.truncated )
                    body << ' <span class="tag-auto" title="Tailed to the line cap">tailed</span>'
                if( f.approximate )
                    body << ' <span class="tag-auto" title="Too many lines differ for a line-by-line match, so the changed block is shown whole">block diff</span>'
                body << "</div>\n"
                // A tailed log starts part-way through the file, so its line numbers are unknown.
                body << diffView([f.ops], !f.truncated)
            }
            if( ld.statusChanged )
                body << "      <p class=\"mu small\">Status ${esc(ld.statusA ?: Format.NA)} &rarr; ${esc(ld.statusB ?: Format.NA)}</p>\n"
            sb << listRow(ld.failure ? 'failure' : 'changed',
                    "<span class=\"task-key mono\">${esc(ld.taskKey)}</span><span class=\"task-sum\">${bits.findAll().join(' · ')}</span><span class=\"task-proc\">${esc(ld.process)}</span>",
                    body.toString())
        }
        sb << '  </div>\n'
        if( same )
            sb << "  <details class=\"fold\">${foldSummary("${same.size()} task${same.size() == 1 ? '' : 's'} with identical logs")}<ul class=\"plain-list mono\">${same.collect { DiffResult.LogDiff ld -> "<li>${esc(ld.taskKey)}</li>" }.join('')}</ul></details>\n"
        sb << '</section>\n'
    }

    // ----------------------------------------------------------------- dag

    private void renderDag(StringBuilder sb, DiffResult diff) {
        if( !diff.diffDag )
            return
        final changed = diff.dag.findAll { DiffResult.DagEdgeDiff d -> d.isAdded() || d.isRemoved() }
        sb << '<section id="dag" class="section">\n'
        sb << heading('Process wiring', changed ? plural(changed.size(), 'edge differs', 'edges differ') : null,
                '<ul><li>Which process feeds which. Read from the lineage store when there is one, otherwise from the input files linked into each task\'s work directory.</li><li><strong>Changes</strong>: both runs in one graph. Solid orange is only in Run B. Dashed blue is only in Run A. On a large graph, <strong>Changes only</strong> keeps the changed wiring and its neighbours and folds the rest.</li><li>The other tabs show the graph of each run.</li><li>Click a process to trace what feeds it and what it feeds. Ctrl/&#8984; + scroll zooms.</li></ul>' + aboutNote(diff.dagNote))
        if( changed.isEmpty() ) {
            sb << '  <p class="mode-note">No process&rarr;process wiring differences were detected.</p>\n'
            sb << '</section>\n'
            return
        }
        final edgesA = runEdges(diff.dag, 'a')
        final edgesB = runEdges(diff.dag, 'b')
        sb << '  <div class="tabset">\n'
        sb << '    <div class="tabs" role="tablist">\n'
        sb << '      <button type="button" class="tab active" data-tab="union" role="tab" aria-selected="true">Changes</button>\n'
        sb << "      <button type=\"button\" class=\"tab\" data-tab=\"a\" role=\"tab\" aria-selected=\"false\">${tag('a')} ${esc(nameA)}</button>\n"
        sb << "      <button type=\"button\" class=\"tab\" data-tab=\"b\" role=\"tab\" aria-selected=\"false\">${tag('b')} ${esc(nameB)}</button>\n"
        sb << '    </div>\n'
        sb << '    <div class="tab-panel is-active" data-tab="union">\n'
        sb << dagSvg(diff.dag)
        sb << '    </div>\n'
        sb << '    <div class="tab-panel" data-tab="a">\n'
        sb << dagPanel(edgesA, 'Run A')
        sb << '    </div>\n'
        sb << '    <div class="tab-panel" data-tab="b">\n'
        sb << dagPanel(edgesB, 'Run B')
        sb << '    </div>\n'
        sb << '  </div>\n'
        sb << "  <details class=\"fold\">${foldSummary("Edge list (${changed.size()} changed)")}\n"
        sb << '  <table class="proc">\n'
        sb << '    <thead><tr><th>Producer</th><th>Consumer</th><th>Change</th></tr></thead>\n  <tbody>\n'
        changed.each { DiffResult.DagEdgeDiff d ->
            final pill = d.isAdded() ? '<span class="pill added"><strong>B</strong> only</span>' : '<span class="pill removed"><strong>A</strong> only</span>'
            sb << "    <tr><th class=\"mono\">${esc(d.from())}</th>"
            sb << "<td class=\"mono\">${esc(d.to())}</td>"
            sb << "<td>${pill}</td></tr>\n"
        }
        sb << '  </tbody>\n  </table>\n  </details>\n'
        sb << '</section>\n'
    }

    /**
     * Project the union DAG down to a single run's own wiring: keep the edges
     * that existed in that run ({@code a} → unchanged + removed; {@code b} →
     * unchanged + added) and re-tag them all as {@link Kind#UNCHANGED} so the
     * per-run view renders neutrally.
     */
    private static List<DiffResult.DagEdgeDiff> runEdges(List<DiffResult.DagEdgeDiff> all, String side) {
        final keep = side == 'a' ? [Kind.UNCHANGED, Kind.REMOVED] : [Kind.UNCHANGED, Kind.ADDED]
        return all.findAll { DiffResult.DagEdgeDiff d -> keep.contains(d.kind) }
                .collect { DiffResult.DagEdgeDiff d ->
                    new DiffResult.DagEdgeDiff(
                            edge: new DiffResult.DagEdge(from: d.from(), to: d.to()),
                            kind: Kind.UNCHANGED)
                }
    }

    /** A single-run DAG panel: its neutral node-link diagram, or an empty note. */
    private String dagPanel(List<DiffResult.DagEdgeDiff> edges, String label) {
        if( edges.isEmpty() )
            return "    <p class=\"mode-note\">No process&rarr;process wiring was recorded for ${esc(label)}.</p>\n"
        return dagSvg(edges, false)
    }

    // Geometry for the DAG node-link diagram (user-space SVG units). The node
    // width grows with the longest label, up to DAG_NODE_W_MAX.
    private static final int DAG_NODE_W     = 148
    private static final int DAG_NODE_W_MAX = 250
    private static final int DAG_NODE_H     = 32
    private static final int DAG_NODE_H2    = 42
    private static final int DAG_COL_GAP    = 62
    private static final int DAG_ROW_GAP    = 32
    private static final int DAG_MARGIN     = 22
    /** Approximate advance of one character of the 11px / 9.5px mono labels. */
    private static final double DAG_CH      = 7.0d
    private static final double DAG_CH_SM   = 6.1d
    /** Name prefix of a folded run of unchanged processes in the changes-only view. */
    private static final String DAG_FOLD    = '#fold-'

    /**
     * Render the union DAG (edges present in either run) as a self-contained
     * node-link diagram: an inline SVG plus a toolbar (zoom, and for the union
     * view a "Changes only" / "Full graph" switch) that the report's script
     * reveals. Without JS the SVG is shown at its natural size and scrolls.
     *
     * <p>Edges and nodes that exist in only one run take that run's colour:
     * Run B only is solid orange, Run A only is dashed blue, and nodes are
     * labelled "A only" / "B only".
     *
     * <p>When {@code diffLegend} is false the legend, labels and the changes-only
     * view are omitted — used by the per-run views, which render every edge
     * neutrally.
     */
    String dagSvg(List<DiffResult.DagEdgeDiff> edges, boolean diffLegend = true) {
        final names = dagNodes(edges)
        if( names.isEmpty() )
            return ''
        final depth = commonScopeDepth(names)
        final focus = diffLegend ? focusView(edges) : null
        final sb = new StringBuilder()
        sb << "  <div class=\"dag-graph\">\n"
        sb << '    <div class="dag-tools" hidden>\n'
        if( focus ) {
            sb << '      <div class="seg" role="group" aria-label="Graph view">'
            sb << '<button type="button" class="dag-v on" data-v="focus" aria-pressed="true">Changes only</button>'
            sb << '<button type="button" class="dag-v" data-v="full" aria-pressed="false">Full graph</button></div>\n'
        }
        sb << '      <div class="seg" role="group" aria-label="Zoom">'
        sb << '<button type="button" class="dag-z" data-z="out" title="Zoom out" aria-label="Zoom out">&minus;</button>'
        sb << '<span class="dag-pct" aria-live="polite">100%</span>'
        sb << '<button type="button" class="dag-z" data-z="in" title="Zoom in" aria-label="Zoom in">+</button>'
        sb << '<button type="button" class="dag-z" data-z="fit" title="Fit the width">Fit</button>'
        sb << '<button type="button" class="dag-z" data-z="one" title="Actual size">1:1</button></div>\n'
        sb << '      <span class="dag-hint">Ctrl/&#8984; + scroll to zoom &middot; drag to pan &middot; click a process to trace it</span>\n'
        sb << '    </div>\n'
        sb << '    <div class="dag-view">\n'
        // Without JS only the full graph shows; the script switches to the
        // changes-only view when there is one.
        sb << dagSvgElement(edges, diffLegend, [:], depth, 'full', false)
        if( focus )
            sb << dagSvgElement(focus.edges as List<DiffResult.DagEdgeDiff>, true, focus.folds as Map<String, List<String>>, depth, 'focus', true)
        sb << '    </div>\n'
        if( diffLegend ) {
            sb << '    <div class="dag-legend">\n'
            sb << '      <span class="lg"><span class="ln eq"></span>Both runs</span>\n'
            sb << "      <span class=\"lg\"><span class=\"ln rem\"></span>${tag('a')} only (dashed)</span>\n"
            sb << "      <span class=\"lg\"><span class=\"ln add\"></span>${tag('b')} only</span>\n"
            if( focus ) {
                sb << '      <span class="lg" data-view="focus" hidden><span class="bx fold"></span>Unchanged processes, folded (click to show them)</span>\n'
                final hiddenCount = focus.hidden as int
                if( hiddenCount )
                    sb << "      <span class=\"lg\" data-view=\"focus\" hidden>${plural(hiddenCount, 'process', 'processes')} not connected to a change are hidden</span>\n"
            }
            sb << '    </div>\n'
        }
        sb << '  </div>\n'
        return sb.toString()
    }

    /** The node names of an edge list, in first-seen order. */
    private static Set<String> dagNodes(List<DiffResult.DagEdgeDiff> edges) {
        final nodes = new LinkedHashSet<String>()
        edges.each { DiffResult.DagEdgeDiff d ->
            if( d.from() != null && d.to() != null ) { nodes.add(d.from()); nodes.add(d.to()) }
        }
        return nodes
    }

    /** The process's own name: the last segment of its fully qualified name. */
    static String shortName(String name) {
        final i = name.lastIndexOf(':')
        return i < 0 ? name : name.substring(i + 1)
    }

    /**
     * How many leading scope segments every scoped node shares (e.g. 1 for
     * {@code NFCORE_RNAVAR:...}). Top-level processes (no scope, such as a
     * pipeline's final {@code MULTIQC}) do not count. Never the process's own
     * name, so each node keeps at least its short name.
     */
    static int commonScopeDepth(Collection<String> names) {
        List<String> common = null
        for( String n : names ) {
            final segs = n.tokenize(':')
            if( segs.size() < 2 )
                continue
            final scope = segs.subList(0, segs.size() - 1)
            if( common == null ) { common = new ArrayList<String>(scope); continue }
            int i = 0
            while( i < common.size() && i < scope.size() && common[i] == scope[i] ) i++
            common = common.subList(0, i)
        }
        return common?.size() ?: 0
    }

    /** The node's scope (subworkflow path) once the shared prefix is dropped, or ''. */
    static String scopeOf(String name, int depth) {
        final segs = name.tokenize(':')
        if( segs.size() - 1 <= depth )
            return ''
        return segs.subList(depth, segs.size() - 1).join(':')
    }

    /**
     * The "Changes only" view of the union DAG: the endpoints of every changed
     * edge are kept; runs of the remaining (unchanged) processes are folded
     * into one node each, so a changed process still shows what feeds it and
     * what it feeds. Folding never introduces a cycle. A run of one process is
     * kept as itself. Processes not connected to any kept node are dropped. Returns {@code null} when this
     * would not make the graph noticeably smaller.
     *
     * @return {@code [edges: List<DagEdgeDiff>, folds: Map<String, List<String>>, hidden: int]}
     */
    static Map<String, Object> focusView(List<DiffResult.DagEdgeDiff> edges) {
        final valid = edges.findAll { DiffResult.DagEdgeDiff d -> d.from() != null && d.to() != null }
        final all = dagNodes(valid)
        final keep = new LinkedHashSet<String>()
        valid.each { DiffResult.DagEdgeDiff d -> if( d.isAdded() || d.isRemoved() ) { keep.add(d.from()); keep.add(d.to()) } }
        if( keep.isEmpty() )
            return null
        // Undirected adjacency among the processes that are not kept.
        final adj = new LinkedHashMap<String, List<String>>()
        all.each { String n -> if( !keep.contains(n) ) adj.put(n, new ArrayList<String>()) }
        valid.each { DiffResult.DagEdgeDiff d ->
            if( adj.containsKey(d.from()) && adj.containsKey(d.to()) ) {
                adj.get(d.from()).add(d.to())
                adj.get(d.to()).add(d.from())
            }
        }
        final rep = new HashMap<String, String>()
        final folds = new LinkedHashMap<String, List<String>>()
        int hidden = 0
        int next = 1
        final seen = new HashSet<String>()
        final foldable = new HashSet<String>()
        adj.keySet().each { String start ->
            if( seen.contains(start) )
                return
            final comp = new ArrayList<String>()
            final stack = new ArrayDeque<String>([start])
            seen.add(start)
            while( !stack.isEmpty() ) {
                final u = stack.pop()
                comp.add(u)
                adj.get(u).each { String v -> if( seen.add(v) ) stack.push(v) }
            }
            final compSet = new HashSet<String>(comp)
            final touches = valid.any { DiffResult.DagEdgeDiff d ->
                (compSet.contains(d.from()) && keep.contains(d.to())) || (compSet.contains(d.to()) && keep.contains(d.from()))
            }
            if( !touches ) {
                hidden += comp.size()
                comp.each { String n -> rep.put(n, null) }
            }
            else
                foldable.addAll(comp)
        }
        // Fold by contracting edges between unchanged processes, one at a time,
        // and only when no other path joins the two ends: contracting such an
        // edge can never close a cycle, so the folded graph stays a DAG and
        // lays out left to right like the full one. Paths through kept
        // (changed) processes count too.
        final succ = new LinkedHashMap<String, Set<String>>()
        final pred = new HashMap<String, Set<String>>()
        final members = new LinkedHashMap<String, List<String>>()
        all.each { String n ->
            if( rep.containsKey(n) && rep.get(n) == null )
                return
            succ.put(n, new LinkedHashSet<String>())
            pred.put(n, new LinkedHashSet<String>())
            if( foldable.contains(n) )
                members.put(n, new ArrayList<String>([n]))
        }
        valid.each { DiffResult.DagEdgeDiff d ->
            if( succ.containsKey(d.from()) && succ.containsKey(d.to()) && d.from() != d.to() ) {
                succ.get(d.from()).add(d.to())
                pred.get(d.to()).add(d.from())
            }
        }
        boolean merged = true
        while( merged ) {
            merged = false
            outer:
            for( String a : new ArrayList<String>(members.keySet()) ) {
                for( String b : new ArrayList<String>(succ.get(a)) ) {
                    if( !members.containsKey(b) || otherPath(succ, a, b) )
                        continue
                    // Merge b into a.
                    succ.get(b).each { String x -> pred.get(x).remove(b); if( x != a ) { pred.get(x).add(a); succ.get(a).add(x) } }
                    pred.get(b).each { String x -> succ.get(x).remove(b); if( x != a ) { succ.get(x).add(a); pred.get(a).add(x) } }
                    succ.get(a).remove(b)
                    pred.get(a).remove(b)
                    succ.remove(b); pred.remove(b)
                    members.get(a).addAll(members.remove(b))
                    merged = true
                    break outer
                }
            }
        }
        members.each { String root, List<String> ms ->
            if( ms.size() == 1 ) {
                rep.put(root, root)
            }
            else {
                final id = DAG_FOLD + (next++)
                folds.put(id, ms)
                ms.each { String n -> rep.put(n, id) }
            }
        }
        final out = new ArrayList<DiffResult.DagEdgeDiff>()
        final dedup = new HashSet<String>()
        valid.each { DiffResult.DagEdgeDiff d ->
            final f = keep.contains(d.from()) ? d.from() : rep.get(d.from())
            final t = keep.contains(d.to()) ? d.to() : rep.get(d.to())
            if( f == null || t == null || f == t )
                return
            if( !dedup.add("${f}\n${t}\n${d.kind}".toString()) )
                return
            out.add(f == d.from() && t == d.to() ? d
                    : new DiffResult.DagEdgeDiff(edge: new DiffResult.DagEdge(from: f, to: t), kind: d.kind))
        }
        final shown = dagNodes(out).size()
        if( shown > all.size() - 2 )
            return null
        return [edges: out, folds: folds, hidden: hidden] as Map<String, Object>
    }

    /** Whether {@code b} can be reached from {@code a} other than by the direct edge. */
    private static boolean otherPath(Map<String, Set<String>> succ, String a, String b) {
        final seen = new HashSet<String>()
        final stack = new ArrayDeque<String>()
        succ.get(a).each { String s -> if( s != b && seen.add(s) ) stack.push(s) }
        while( !stack.isEmpty() ) {
            final u = stack.pop()
            if( u == b )
                return true
            succ.get(u).each { String v -> if( seen.add(v) ) stack.push(v) }
        }
        return false
    }

    /**
     * One SVG node-link diagram. Nodes found only in Run B are laid out in a
     * band below the shared graph, so the B-only wiring loops down to them and
     * never hides a dashed A-only edge. Layout is a longest-path layering
     * (columns = topological depth), computed here so the SVG needs no JS or
     * external libs. Nodes and edges carry {@code data-n} / {@code data-f} /
     * {@code data-t} indices so the report's script can trace a process's
     * upstream and downstream wiring.
     */
    private String dagSvgElement(List<DiffResult.DagEdgeDiff> edges, boolean diffLegend,
                                 Map<String, List<String>> folds, int depth, String view, boolean hidden) {
        final nodes = new LinkedHashSet<String>()
        final succ = new LinkedHashMap<String, List<String>>()
        final indeg = new HashMap<String, Integer>()
        final inA = new HashSet<String>()
        final inB = new HashSet<String>()
        edges.each { DiffResult.DagEdgeDiff d ->
            final f = d.from()
            final t = d.to()
            if( f == null || t == null )
                return
            nodes.add(f)
            nodes.add(t)
            List<String> lst = succ.get(f)
            if( lst == null ) { lst = new ArrayList<String>(); succ.put(f, lst) }
            lst.add(t)
            indeg.put(f, indeg.getOrDefault(f, 0))
            indeg.put(t, indeg.getOrDefault(t, 0) + 1)
            if( d.kind == Kind.UNCHANGED || d.kind == Kind.REMOVED ) { inA.add(f); inA.add(t) }
            if( d.kind == Kind.UNCHANGED || d.kind == Kind.ADDED )   { inB.add(f); inB.add(t) }
        }
        if( nodes.isEmpty() )
            return ''
        final statusOf = { String n -> (inA.contains(n) && inB.contains(n)) ? 'eq' : (inB.contains(n) ? 'add' : 'rem') }

        // Labels: the short name, with the scope (subworkflow) on a second line.
        final title = new HashMap<String, String>()
        final scope = new HashMap<String, String>()
        nodes.each { String n ->
            if( folds.containsKey(n) ) {
                final members = folds.get(n)
                title.put(n, "${members.size()} unchanged".toString())
                scope.put(n, 'processes')
            }
            else {
                title.put(n, shortName(n))
                scope.put(n, scopeOf(n, depth))
            }
        }
        final longest = (title.values().collect { String s -> s.length() }.max() ?: 0) as int
        final nodeW = Math.max(DAG_NODE_W, Math.min(DAG_NODE_W_MAX, (Math.ceil(longest * DAG_CH) as int) + 22))
        final twoLines = scope.values().any { String s -> s }
        final nodeH = twoLines ? DAG_NODE_H2 : DAG_NODE_H
        final colW = nodeW + DAG_COL_GAP
        final rowH = nodeH + DAG_ROW_GAP
        final maxCh = ((nodeW - 14) / DAG_CH) as int
        final maxChSm = ((nodeW - 14) / DAG_CH_SM) as int

        // Longest-path layering (Kahn). Nodes left by a stray cycle keep layer 0.
        final layer = new HashMap<String, Integer>()
        nodes.each { String n -> layer.put(n, 0) }
        final deg = new HashMap<String, Integer>(indeg)
        final queue = new ArrayDeque<String>()
        nodes.each { String n -> if( deg.get(n) == 0 ) queue.add(n) }
        while( !queue.isEmpty() ) {
            final u = queue.poll()
            (succ.get(u) ?: new ArrayList<String>()).each { String v ->
                if( layer.get(v) < layer.get(u) + 1 )
                    layer.put(v, layer.get(u) + 1)
                deg.put(v, deg.get(v) - 1)
                if( deg.get(v) == 0 )
                    queue.add(v)
            }
        }

        // Rows: shared and A-only nodes fill the main band (shared first);
        // B-only nodes go in a band below it, so B's new wiring loops down.
        final mainBy = new LinkedHashMap<Integer, List<String>>()
        final lowBy = new LinkedHashMap<Integer, List<String>>()
        final ordered = new ArrayList<String>(nodes.findAll { String n -> statusOf(n) == 'eq' })
        ordered.addAll(nodes.findAll { String n -> statusOf(n) == 'rem' })
        ordered.addAll(nodes.findAll { String n -> statusOf(n) == 'add' })
        ordered.each { String n ->
            final band = diffLegend && statusOf(n) == 'add' ? lowBy : mainBy
            final l = layer.get(n)
            List<String> col = band.get(l)
            if( col == null ) { col = new ArrayList<String>(); band.put(l, col) }
            col.add(n)
        }
        final mainRows = mainBy.values().collect { List<String> c -> c.size() }.max() ?: 0
        final lowRows = lowBy.values().collect { List<String> c -> c.size() }.max() ?: 0
        final maxLayer = layer.values().max()
        final pos = new HashMap<String, int[]>()
        mainBy.each { Integer l, List<String> ns ->
            ns.eachWithIndex { String n, Integer r -> pos.put(n, [DAG_MARGIN + l * colW, DAG_MARGIN + r * rowH] as int[]) }
        }
        final lowTop = DAG_MARGIN + mainRows * rowH + (mainRows ? 12 : 0)
        lowBy.each { Integer l, List<String> ns ->
            ns.eachWithIndex { String n, Integer r -> pos.put(n, [DAG_MARGIN + l * colW, lowTop + r * rowH] as int[]) }
        }
        final totalRows = mainRows + lowRows
        final w = DAG_MARGIN + maxLayer * colW + nodeW + DAG_MARGIN
        final h = DAG_MARGIN * 2 + Math.max(0, totalRows - 1) * rowH + nodeH + (lowRows && mainRows ? 12 : 0)
        final idx = new HashMap<String, Integer>()
        nodes.eachWithIndex { String n, int i -> idx.put(n, i) }
        // Marker ids must be unique in the page: a marker inside a hidden SVG
        // does not paint, so one shared id would drop the other views' arrows.
        final mid = "dag${++dagSeq}"

        final svg = new StringBuilder()
        svg << "    <svg class=\"dag-svg\" data-view=\"${view}\"${hidden ? ' hidden' : ''} viewBox=\"0 0 ${w} ${h}\" width=\"${w}\" height=\"${h}\" role=\"img\" aria-label=\"Process wiring diagram\">\n"
        svg << '      <defs>\n'
        ['eq', 'add', 'rem'].each { String c ->
            svg << "        <marker id=\"${mid}-${c}\" markerWidth=\"9\" markerHeight=\"9\" refX=\"7\" refY=\"3\" orient=\"auto\" markerUnits=\"userSpaceOnUse\"><path class=\"dag-ah ${c}\" d=\"M0,0 L7,3 L0,6 Z\"/></marker>\n"
        }
        svg << '      </defs>\n'

        // Edges first, so nodes paint on top. B-only edges last, so a dashed
        // A-only edge is never painted over. Straight between nodes on one row;
        // between rows an S-bend next to the lower node's side, then a straight
        // run, so B's new wiring visibly loops down.
        final edgeLabels = new StringBuilder()
        final ordEdges = new ArrayList<DiffResult.DagEdgeDiff>(edges.findAll { DiffResult.DagEdgeDiff d -> !d.isAdded() })
        ordEdges.addAll(edges.findAll { DiffResult.DagEdgeDiff d -> d.isAdded() })
        ordEdges.each { DiffResult.DagEdgeDiff d ->
            final pf = pos.get(d.from())
            final pt = pos.get(d.to())
            if( pf == null || pt == null )
                return
            final cls = d.isAdded() ? 'add' : (d.isRemoved() ? 'rem' : 'eq')
            final ft = "data-f=\"${idx.get(d.from())}\" data-t=\"${idx.get(d.to())}\""
            final int x1 = pf[0] + nodeW
            final int x2 = pt[0] - 2
            final int m1 = pf[1] + (nodeH / 2 as int)
            final int m2 = pt[1] + (nodeH / 2 as int)
            String path
            if( x2 <= x1 + 8 ) {
                // Backward or overlapping (a stray cycle): a plain curve.
                path = "M${x1},${m1} C${x1 + 60},${m1} ${x2 - 60},${m2} ${x2},${m2}"
            }
            else if( m1 == m2 ) {
                path = "M${x1},${m1} L${x2},${m2}"
                if( diffLegend && cls == 'rem' && x2 - x1 > 70 )
                    edgeLabels << "      <text class=\"dag-elbl rem\" ${ft} x=\"${(x1 + x2) / 2 as int}\" y=\"${m1 - 8}\" text-anchor=\"middle\">A only</text>\n"
            }
            else {
                final int off = 9
                final int cw = Math.min(56, x2 - x1 - 8)
                final int hw = (cw / 2) as int
                if( m2 > m1 ) {
                    // Down: bend right after the source, then run along the lower row.
                    final int y1 = m1 + off
                    path = "M${x1},${y1} C${x1 + hw},${y1} ${x1 + hw},${m2} ${x1 + cw},${m2} L${x2},${m2}"
                }
                else {
                    // Up: run along the lower row, then bend into the target.
                    final int y2 = m2 + off
                    path = "M${x1},${m1} L${x2 - cw},${m1} C${x2 - hw},${m1} ${x2 - hw},${y2} ${x2},${y2}"
                }
            }
            svg << "      <path class=\"dag-edge ${cls}\" ${ft} d=\"${path}\" marker-end=\"url(#${mid}-${cls})\"/>\n"
        }
        svg << edgeLabels

        nodes.each { String n ->
            final p = pos.get(n)
            final fold = folds.containsKey(n)
            final status = statusOf(n)
            final i = idx.get(n)
            final cx = p[0] + (nodeW / 2 as int)
            final main = clipEnd(title.get(n), maxCh)
            final sub = clipStart(scope.get(n), maxChSm)
            final String tip = fold ? "${folds.get(n).size()} unchanged processes (click to show them):\n".toString() + folds.get(n).join("\n") : n
            svg << "      <g class=\"dag-node ${status}${fold ? ' fold' : ''}\" data-n=\"${i}\" tabindex=\"0\">"
            svg << "<title>${esc(tip)}</title>"
            svg << "<rect x=\"${p[0]}\" y=\"${p[1]}\" width=\"${nodeW}\" height=\"${nodeH}\" rx=\"7\"/>"
            if( sub ) {
                svg << "<text x=\"${cx}\" y=\"${p[1] + 18}\" text-anchor=\"middle\">${esc(main)}</text>"
                svg << "<text class=\"dag-scope\" x=\"${cx}\" y=\"${p[1] + 32}\" text-anchor=\"middle\">${esc(sub)}</text></g>\n"
            }
            else {
                svg << "<text x=\"${cx}\" y=\"${p[1] + (nodeH / 2 as int) + 4}\" text-anchor=\"middle\">${esc(main)}</text></g>\n"
            }
            if( diffLegend && status != 'eq' )
                svg << "      <text class=\"dag-elbl ${status}\" data-n=\"${i}\" x=\"${cx}\" y=\"${p[1] - 6}\" text-anchor=\"middle\">${status == 'add' ? 'B only' : 'A only'}</text>\n"
        }
        svg << '    </svg>\n'
        return svg.toString()
    }

    /** {@code s}, cut to {@code max} characters with a trailing ellipsis. */
    private static String clipEnd(String s, int max) {
        return s.length() <= max ? s : s.substring(0, Math.max(1, max - 1)) + '…'
    }

    /** {@code s}, cut to its last {@code max} characters with a leading ellipsis. */
    private static String clipStart(String s, int max) {
        return s.length() <= max ? s : '…' + s.substring(s.length() - Math.max(1, max - 1))
    }

    // ----------------------------------------------------------------- tasks

    private void renderTasks(StringBuilder sb, DiffResult diff) {
        final total = diff.tasksChanged + diff.tasksAdded + diff.tasksRemoved
        final shown = diff.tasks.findAll { TaskDiff td -> td.kind != Kind.UNCHANGED }
        final same = diff.tasks.findAll { TaskDiff td -> td.kind == Kind.UNCHANGED }
        sb << '<section id="tasks" class="section">\n'
        final about = '<ul><li>Tasks are matched by name (process and tag). Untagged tasks of one process are matched by submission order, which can differ between runs; set a <code>tag</code> for reliable matching.</li><li>Click a row to see resource use, changed fields and script or container diffs.</li>' +
                (diff.showObvious ? '' : '<li>Fields that always change (work dir, cache hash, host, timing and resource use) are not flagged. Use <code>--verbose</code> to flag them. Changes to requested resources (<code>cpus</code>, <code>memory</code>) are always flagged.</li>') + '</ul>'
        sb << heading('Tasks', total ? "${total} differ" : null, about)
        if( shown ) {
            sb << '  <div class="tlist">\n'
            sb << '    <div class="tlist-head"><span></span><span>Task</span><span>What changed</span><span>Process</span><span></span></div>\n'
            shown.each { TaskDiff td -> sb << taskRow(td, diff.showObvious) }
            sb << '  </div>\n'
        }
        else {
            sb << '  <p class="mode-note">No task differences.</p>\n'
        }
        if( same ) {
            sb << "  <details class=\"fold\">${foldSummary("${same.size()} identical task${same.size() == 1 ? '' : 's'}")}\n"
            sb << '  <div class="tlist">\n'
            same.each { TaskDiff td -> sb << taskRow(td, diff.showObvious) }
            sb << '  </div>\n  </details>\n'
        }
        sb << '</section>\n'
    }

    private static String kindPill(Kind kind) {
        switch( kind ) {
            case Kind.CHANGED: return '<span class="pill changed">changed</span>'
            case Kind.ADDED: return '<span class="pill added"><strong>B</strong> only</span>'
            case Kind.REMOVED: return '<span class="pill removed"><strong>A</strong> only</span>'
            default: return '<span class="pill unchanged">identical</span>'
        }
    }

    private String taskRow(TaskDiff td, boolean showObvious) {
        final kind = td.kind.name().toLowerCase()
        final sum = new StringBuilder()
        sum << kindPill(td.kind)
        if( td.kind == Kind.CHANGED ) {
            // Name what changed, so the row need not be opened to find out.
            td.fieldDiffs.findAll { FieldDiff fd -> fd.isHighlighted(showObvious) }
                    .each { FieldDiff fd -> sum << "<span class=\"chip\">${esc(fd.field)}</span>" }
            final rt = timeChip(td)
            if( rt ) sum << rt
        }
        final body = new StringBuilder()
        if( td.kind == Kind.ADDED || td.kind == Kind.REMOVED )
            renderSoloTask(body, td)
        else
            renderChangedTask(body, td, showObvious)
        final attr = " id=\"${anchor('task', td.key)}\"" + (td.kind == Kind.UNCHANGED ? ' data-unchanged="1"' : '')
        return listRow("task ${kind}", "<span class=\"task-key mono\">${esc(td.key)}</span><span class=\"task-sum chips\">${sum}</span><span class=\"task-proc\">${esc(td.process())}</span>", body.toString(), attr)
    }

    /** A "▲ B 2.2× slower" chip when the task's realtime moved by at least 25%. */
    private static String timeChip(TaskDiff td) {
        final a = td.a?.numeric('realtime')
        final b = td.b?.numeric('realtime')
        if( a == null || b == null || a <= 0 || b <= 0 )
            return null
        final r = Math.max(a, b) / (double) Math.min(a, b)
        if( r < 1.25d )
            return null
        return "<span class=\"vp ${b > a ? 'slow' : 'fast'} small\"><i>${b > a ? '▲' : '▼'}</i>B ${esc(foldText(a, b))} ${b > a ? 'slower' : 'faster'}</span>".toString()
    }

    private void renderSoloTask(StringBuilder sb, TaskDiff td) {
        final t = td.a ?: td.b
        final where = td.kind == Kind.REMOVED ? "Only present in Run A" : "Only present in Run B"
        sb << "      <p class=\"solo-note\">${tag(td.kind == Kind.REMOVED ? 'a' : 'b')} ${esc(where)}</p>\n"
        sb << '      <table class="kv"><tbody>\n'
        RunComparator.TASK_FIELDS.each { String f ->
            final v = t.display.get(f)
            if( v != null && !v.isEmpty() )
                sb << "        <tr><th>${esc(f)}</th><td colspan=\"2\">${esc(v)}</td></tr>\n"
        }
        sb << '      </tbody></table>\n'
    }

    private void renderChangedTask(StringBuilder sb, TaskDiff td, boolean showObvious) {
        final metrics = new StringBuilder()
        METRICS.each { List<String> m ->
            final rawField = m[0]
            final label = m[1]
            final da = td.a.numericDouble(rawField)
            final db = td.b.numericDouble(rawField)
            if( da != null || db != null ) {
                final fa = Format.orNa(td.a.display.get(rawField))
                final fb = Format.orNa(td.b.display.get(rawField))
                metrics << "        <div class=\"metric\"><div class=\"metric-label\">${esc(label)}</div>\n"
                metrics << metricBars(da ?: 0.0d, db ?: 0.0d, fa, fb)
                metrics << '        </div>\n'
            }
        }
        if( metrics.length() )
            sb << '      <div class="metrics">\n' << metrics << '      </div>\n'

        // Changed fields first; identical, always-differing and unrecorded
        // fields are folded into one row underneath.
        final shown = td.fieldDiffs.findAll { FieldDiff fd -> fd.isHighlighted(showObvious) }
        final always = td.fieldDiffs.findAll { FieldDiff fd -> fd.changed && !fd.isHighlighted(showObvious) }
        final blank = td.fieldDiffs.findAll { FieldDiff fd -> !fd.changed && !fd.valueA }
        final same = td.fieldDiffs.findAll { FieldDiff fd -> !fd.changed && fd.valueA }
        final texts = shown.findAll { FieldDiff fd -> fd.field == 'script' || fd.field == 'container' }
        final plain = shown.findAll { FieldDiff fd -> !(fd.field == 'script' || fd.field == 'container') }
        if( plain ) {
            sb << "      <table class=\"kv diff-table\"><thead><tr><th>Field</th>${runTh('a')}${runTh('b')}</tr></thead><tbody>\n"
            plain.each { FieldDiff fd -> sb << diffRow(fd) }
            sb << '      </tbody></table>\n'
        }
        texts.each { FieldDiff fd ->
            final ops = LineDiff.diff((fd.valueA ?: '').split('\n', -1) as List<String>, (fd.valueB ?: '').split('\n', -1) as List<String>)
            final n = ops.count { LineDiff.Op op -> op.type != LineDiff.Type.EQUAL } as int
            sb << "      <div class=\"log-file\"><span class=\"mono\">${esc(fd.field)}</span> <span class=\"mu\">${n} line${n == 1 ? '' : 's'} differ</span></div>\n"
            sb << diffView([ops])
        }
        final folded = new ArrayList<FieldDiff>()
        folded.addAll(same); folded.addAll(always)
        if( folded ) {
            final bits = new ArrayList<String>()
            if( same ) bits << "${same.size()} identical".toString()
            if( always ) bits << "${always.size()} always differ".toString()
            if( blank ) bits << "${blank.size()} not recorded".toString()
            sb << "      <details class=\"fold\">${foldSummary(bits.join(' · '))}\n"
            sb << "      <table class=\"kv diff-table\"><thead><tr><th>Field</th>${runTh('a')}${runTh('b')}</tr></thead><tbody>\n"
            folded.each { FieldDiff fd -> sb << fieldRow(fd, showObvious) }
            sb << '      </tbody></table>\n      </details>\n'
        }
    }

    // ------------------------------------------------------------ bars / svg

    private String metricBars(double a, double b, String fa, String fb) {
        final max = Math.max(a, b)
        final wa = max > 0 ? (a / max) * 100.0d : 0.0d
        final wb = max > 0 ? (b / max) * 100.0d : 0.0d
        return """\
        <div class="bars">
          <div class="bar-row">${tag('a')}<div class="bar-track"><div class="bar-fill a" style="width:${fmt(wa)}%"></div></div><span class="bar-val">${esc(fa)}</span></div>
          <div class="bar-row">${tag('b')}<div class="bar-track"><div class="bar-fill b" style="width:${fmt(wb)}%"></div></div><span class="bar-val">${esc(fb)}</span></div>
        </div>
"""
    }

    private void renderFooter(StringBuilder sb, DiffResult diff) {
        sb << '<footer class="foot">\n'
        final when = new java.text.SimpleDateFormat("d MMMM yyyy 'at' HH:mm z", Locale.ENGLISH).format(diff.generatedAt)
        sb << "  Generated by <a href=\"https://github.com/mribeirodantas/nf-diff\" target=\"_blank\" rel=\"noopener noreferrer\"><strong>nf-diff</strong></a>${pluginVersion() ? " v${esc(pluginVersion())}" : ''} on ${esc(when)}\n"
        sb << '  <div class="foot-sub">Compares run history and cache produced by <a href="https://www.nextflow.io" target="_blank" rel="noopener noreferrer"><strong>Nextflow</strong></a>.</div>\n'
        sb << '</footer>\n'
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Render a key/value comparison row. Rows are only highlighted as changed
     * when the change is meaningful for the current view. An "obvious" field
     * that differs is shown muted with an "auto" tag (unless verbose).
     */
    private static String fieldRow(FieldDiff fd, boolean showObvious) {
        final highlighted = fd.isHighlighted(showObvious)
        if( highlighted )
            return diffRow(fd)
        final softChange = fd.changed && fd.obvious && !showObvious
        final cls = softChange ? ' class="row-obvious"' : ''
        final tag = softChange ? ' <span class="tag-auto" title="Always differs between runs">auto</span>' : ''
        return "        <tr${cls}><th>${esc(fd.field)}${tag}</th><td>${esc(Format.orNa(fd.valueA))}</td><td>${esc(Format.orNa(fd.valueB))}</td></tr>\n"
    }

    /**
     * Render two differing values with their shared prefix and suffix dimmed
     * and the part that differs marked in each run's colour. The split snaps to
     * token boundaries ({@code / : . _ - =} and space), so a container image
     * reads as "…/library/<mark>bbmap_pigz:0741…</mark>". A missing value reads
     * "not set".
     */
    static List<String> markPair(String a, String b) {
        if( a == null || a.isEmpty() || b == null || b.isEmpty() || a == b ) {
            final ma = (a == null || a.isEmpty()) ? '<span class="na">not set</span>' : (a == b ? esc(a) : "<mark class=\"ma\">${esc(a)}</mark>".toString())
            final mb = (b == null || b.isEmpty()) ? '<span class="na">not set</span>' : (a == b ? esc(b) : "<mark class=\"mb\">${esc(b)}</mark>".toString())
            return [ma, mb]
        }
        final n = Math.min(a.length(), b.length())
        int p = 0
        while( p < n && a.charAt(p) == b.charAt(p) ) p++
        while( p > 0 && !isSep(a.charAt(p - 1)) ) p--
        int s = 0
        while( s < n - p && a.charAt(a.length() - 1 - s) == b.charAt(b.length() - 1 - s) ) s++
        while( s > 0 && !isSep(a.charAt(a.length() - s)) ) s--
        return [markOne(a, p, s, 'ma'), markOne(b, p, s, 'mb')]
    }

    private static boolean isSep(char c) {
        return c == '/' as char || c == ':' as char || c == '.' as char || c == '_' as char || c == '-' as char || c == '=' as char || c == ' ' as char || c == ',' as char
    }

    private static String markOne(String v, int p, int s, String cls) {
        final pre = v.substring(0, p)
        final mid = v.substring(p, v.length() - s)
        final suf = v.substring(v.length() - s)
        final out = new StringBuilder()
        if( pre ) out << "<span class=\"dim\">${esc(pre)}</span>"
        // Empty when this value is the other one's prefix or suffix: nothing to mark.
        if( mid ) out << "<mark class=\"${cls}\">${esc(mid)}</mark>"
        if( suf ) out << "<span class=\"dim\">${esc(suf)}</span>"
        return out.toString()
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, '%.2f', v)
    }

    private static boolean isSucceeded(String status) {
        return status.startsWith('OK') || status == 'COMPLETED' || status == 'SUCCEEDED'
    }

    private static boolean isFailed(String status) {
        return status.startsWith('ERR') || status == 'FAILED'
    }

    /**
     * Map a run's raw history-file status token to the workflow-status
     * vocabulary used across Nextflow / Seqera Platform (SUCCEEDED/FAILED).
     */
    private static String statusLabel(String raw) {
        return RunSnapshot.statusLabel(raw)
    }

    private static final Pattern MD_CODE = Pattern.compile(/`([^`]+)`/)
    private static final Pattern MD_SLOT = Pattern.compile(/\u0000(\d+)\u0000/)

    /**
     * Escape a note, then render its `code` and **bold** spans. Code spans are
     * set aside first so a {@code **} inside one (a glob such as {@code **}/tmp)
     * is never read as bold.
     */
    private static String md(String s) {
        final codes = new ArrayList<String>()
        final m = MD_CODE.matcher(esc(s))
        final sb = new StringBuffer()
        while( m.find() ) {
            codes.add(m.group(1))
            m.appendReplacement(sb, Matcher.quoteReplacement("\u0000${codes.size() - 1}\u0000".toString()))
        }
        m.appendTail(sb)
        final bolded = sb.toString().replaceAll(/\*\*([^*]+)\*\*/, '<strong>$1</strong>')
        final r = MD_SLOT.matcher(bolded)
        final out = new StringBuffer()
        while( r.find() )
            r.appendReplacement(out, Matcher.quoteReplacement("<code>${codes[Integer.parseInt(r.group(1))]}</code>".toString()))
        r.appendTail(out)
        return out.toString()
    }

    /** A note appended to an about panel, as its own paragraph. */
    private static String aboutNote(String s) {
        return s ? "<p>${md(s)}</p>".toString() : ''
    }

    /** HTML-escape text for safe embedding. */
    private static String esc(String s) {
        if( s == null )
            return ''
        return s.replace('&', '&amp;')
                .replace('<', '&lt;')
                .replace('>', '&gt;')
                .replace('"', '&quot;')
                .replace("'", '&#39;')
    }

    // ------------------------------------------------------------- css / js

    private static String css() {
        return CSS
    }

    // The logo (Nextflow icon plus the wordmark outlined from Mona Sans 600, so it
    // needs no web font) and the Nextflow icon (favicon) are bundled resources,
    // inlined so the report stays a single self-contained file. Returns null if
    // the resource is missing.
    private static String resourceText(String name) {
        return HtmlReportRenderer.getResourceAsStream(name)?.getText('UTF-8')?.trim()
    }

    // Inline SVG in HTML needs no namespace declaration; dropping it keeps
    // the report free of any http(s) URL that is not a user-followed link.
    /** The nf-diff version stamped in at build time, or null when unknown. */
    static String pluginVersion() {
        final text = resourceText('build.properties')
        if( !text )
            return null
        final props = new Properties()
        props.load(new StringReader(text))
        final v = props.getProperty('version')
        return v && !v.contains('$') ? v : null
    }

    private static final String HOMEPAGE = 'https://mribeirodantas.github.io/nf-diff/'

    private static String inlineLogo() {
        return resourceText('logo.svg')?.replace(' xmlns="http://www.w3.org/2000/svg"', '')
    }

    private static String js() {
        return JS
    }

    // The design system's fonts, loaded as stylesheets: Mona Sans from Google
    // Fonts and Monaspace Argon from jsDelivr (it is not on Google Fonts). They
    // are the only network requests the report makes; offline, or if they are
    // blocked, the CSS falls back to the system font stacks and nothing else
    // changes. Versions are pinned so a report renders the same over time.
    static final List<String> FONT_HOSTS = ['https://fonts.googleapis.com', 'https://fonts.gstatic.com', 'https://cdn.jsdelivr.net']
    private static final String FONT_LINKS =
            '<link rel="preconnect" href="https://fonts.googleapis.com">\n' +
            '<link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>\n' +
            '<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=Mona+Sans:wdth,wght@75..125,400..800&amp;display=swap">\n' +
            ['400', '500', '700'].collect { w ->
                "<link rel=\"stylesheet\" href=\"https://cdn.jsdelivr.net/npm/@fontsource/monaspace-argon@5.3.0/${w}.css\">\n"
            }.join('')

    // Stroke icons (inherit currentColor). The theme toggle shows the theme it
    // switches to: a sun in dark mode, a moon in light.
    private static final String ICON_SUN = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/></svg>'
    private static final String ICON_MENU = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M4 6h16M4 12h16M4 18h16"/></svg>'
    private static final String ICON_MOON = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z"/></svg>'
    private static final String ICON_WARN = '<svg class="warn-ico" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 3 2 20h20L12 3z"/><path d="M12 10v4M12 17.5v.01"/></svg>'

    private static final String CSS = '''
:root{
  /* "Phosphor" (dark). Each run owns one hue: Run A blue, Run B orange. The
     pair stays distinct under protan, deutan and tritan vision. Green and red
     are used only next to the words they mean (succeeded / failed). */
  --bg:#0b0e11; --bg2:#12161b; --panel:#12161b; --panel2:#1a1f26;
  --txt:#dfe5ec; --muted:#8b95a5; --line:#252c36; --line2:#38414d;
  --a:#6ab0f5; --a2:#11233a; --a3:#1e4a7a; --a-ink:#9ccbff;
  --b:#ff9452; --b2:#33190c; --b3:#71330f; --b-ink:#ffb685;
  --slow:#ff8a80; --slow-bg:#3a1512; --fast:#5fd4dc; --fast-bg:#0c2a2d;
  --ok:#4ac26b; --ok-bg:#0f2a18; --bad:#ff7b72; --bad-bg:#3a1512;
  --warn:#e3b341;
  --brand:var(--txt);
  --shadow:rgba(0,0,0,.35);
  --radius:8px;
  --top:56px; --nav:236px;
  /* Mona Sans and Monaspace Argon (GitHub, SIL OFL), loaded from Google Fonts
     and jsDelivr (see FONT_LINKS). Offline, the system stacks take over. */
  --sans:"Mona Sans","Mona Sans VF",ui-sans-serif,system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Helvetica,Arial,sans-serif;
  --mono:"Monaspace Argon","Monaspace Argon Var",ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;
}
html[data-theme="light"]{
  /* "Unified" (light): white ground, cool greys; run inks pass 4.5:1. */
  --bg:#ffffff; --bg2:#f6f7f9; --panel:#ffffff; --panel2:#f6f7f9;
  --txt:#0e1116; --muted:#586070; --line:#e1e4ea; --line2:#cdd2db;
  --a:#0f6cbd; --a2:#e7f0fa; --a3:#bcd6f2; --a-ink:#0b5394;
  --b:#c2410c; --b2:#fcede5; --b3:#f6c9b0; --b-ink:#a3360a;
  --slow:#b42318; --slow-bg:#fdecea; --fast:#0b6e79; --fast-bg:#e2f3f4;
  --ok:#1a7f37; --ok-bg:#e6f4ea; --bad:#cf222e; --bad-bg:#fdecea;
  --warn:#9a6700;
  --shadow:rgba(14,17,22,.08);
}
*{box-sizing:border-box}
html{scroll-behavior:smooth}
@media (prefers-reduced-motion:reduce){html{scroll-behavior:auto}}
body{margin:0;font-family:var(--sans);font-size:15px;
  background:var(--bg);color:var(--txt);line-height:1.55;
  transition:background-color .2s ease,color .2s ease}
h1,h2,h3{font-stretch:87.5%;letter-spacing:-.015em}
a{color:var(--txt);text-decoration:underline;text-decoration-color:var(--line2);text-underline-offset:2px}
a:hover{text-decoration-color:var(--txt)}
.mono{font-family:var(--mono)}
.mu{color:var(--muted)}
.small{font-size:12.5px}
.bad{color:var(--bad);font-weight:700}
strong{font-weight:700}
code{font-family:var(--mono);background:var(--bg2);border:1px solid var(--line);border-radius:4px;padding:1px 6px;font-size:.86em}
/* run badges and run-coloured marks */
.rt{display:inline-flex;align-items:center;justify-content:center;flex:none;width:18px;height:18px;border-radius:4px;
  font:700 11px/1 var(--mono);color:var(--bg);vertical-align:baseline;font-style:normal;margin:0 1px}
.rt.a{background:var(--a)} .rt.b{background:var(--b)}
/* In running text, centre the badge on the capital height rather than the
   x-height (its letter is a capital, so x-height centring reads as low). */
p .rt,td .rt,th .rt,li .rt,.task-sum .rt,.rp-legend .rt,.fold-line .rt{position:relative;top:-.12em}
mark{background:none;color:inherit;border-radius:3px;padding:0 2px}
mark.ma{background:var(--a2);color:var(--a-ink)}
mark.mb{background:var(--b2);color:var(--b-ink)}
.dim{color:var(--muted)}
.na{color:var(--muted);font-style:italic}
/* top bar: brand left, the two runs and the verdict centred, controls right */
.topbar{position:sticky;top:0;z-index:30;display:grid;grid-template-columns:1fr auto 1fr;align-items:center;gap:18px;height:var(--top);padding:0 20px;
  background:var(--bg);border-bottom:1px solid var(--line)}
.brand{display:flex;align-items:center;text-decoration:none;justify-self:start}
.brand-mark,.hero-mark{display:inline-flex;align-items:center;gap:10px}
.brand-mark .nfdl{display:block;height:26px;width:auto;color:var(--txt)}
.runkey{display:flex;align-items:center;gap:6px;font-size:13.5px;min-width:0;justify-self:center}
.runkey .rk-name{overflow:hidden;text-overflow:ellipsis;white-space:nowrap;max-width:22ch}
.runkey .arrow{color:var(--muted);margin:0 2px}
.verdict{display:inline-flex;align-items:center;height:24px;padding:0 10px;margin-left:10px;border-radius:12px;
  font:600 12.5px var(--sans);white-space:nowrap;border:1px solid var(--line2);color:var(--txt);background:var(--panel2)}
.verdict.same{color:var(--muted)}
.tb-actions{display:flex;gap:8px;justify-self:end}
.menu-toggle{display:inline-grid;place-items:center;flex:none;width:36px;height:36px;border-radius:6px;cursor:pointer;line-height:1;
  background:var(--panel);border:1px solid var(--line);color:var(--txt)}
.menu-toggle:hover{border-color:var(--txt)}
.menu-toggle{display:none}
.nav-foot{margin-top:auto;padding:14px 12px 6px;border-top:1px solid var(--line);display:flex;flex-direction:column;align-items:center;gap:6px}\n.nav-ver{font:500 11.5px var(--mono);color:var(--muted);text-decoration:none}\n.nav-ver:hover{color:var(--txt);text-decoration:underline}
.theme-switch{display:inline-flex;align-items:center;gap:8px;background:none;border:0;padding:4px;cursor:pointer;color:var(--muted)}
.ts-ico{display:inline-flex}
.ts-ico svg{width:16px;height:16px;display:block}
.ts-track{position:relative;width:36px;height:20px;border-radius:10px;background:var(--line2);transition:background .2s}
.ts-knob{position:absolute;top:2px;left:2px;width:16px;height:16px;border-radius:50%;background:var(--panel);box-shadow:0 1px 2px rgba(0,0,0,.3);transition:transform .2s ease}
html[data-theme="dark"] .ts-knob{transform:translateX(16px)}
html[data-theme="dark"] .ts-track{background:var(--muted)}
html[data-theme="light"] .ts-sun,html[data-theme="dark"] .ts-moon{color:var(--txt)}
.theme-switch:focus-visible{outline:2px solid var(--txt);outline-offset:2px;border-radius:6px}
/* layout: full-height sticky nav flush left, content to its right */
.layout{display:flex;align-items:stretch;min-height:calc(100vh - var(--top))}
.sidenav{position:sticky;top:var(--top);align-self:flex-start;flex:0 0 var(--nav);height:calc(100vh - var(--top));display:flex;flex-direction:column;gap:1px;
  padding:20px 12px;overflow-y:auto;border-right:1px solid var(--line);background:var(--bg)}
.sidenav-title{color:var(--muted);font-size:11px;font-weight:600;letter-spacing:.06em;text-transform:uppercase;padding:16px 12px 6px}
.sidenav a{display:flex;align-items:center;justify-content:space-between;gap:8px;
  color:var(--txt);text-decoration:none;padding:7px 12px;font-weight:500;font-size:14px;border-left:3px solid transparent}
.sidenav a:hover{background:var(--panel2)}
.sidenav a.active{background:var(--panel2);border-left-color:var(--txt);font-weight:700}
.sidenav a.same{color:var(--muted);font-weight:400;padding-top:4px;padding-bottom:4px;font-size:13px}
.sidenav a .nav-count{display:inline-flex;align-items:center;justify-content:flex-start;gap:5px;flex:none;width:40px;font:600 12.5px var(--mono);color:var(--warn)}
.warn-ico{flex:none}
.main{flex:1;min-width:0;display:flex;flex-direction:column}
.wrap{width:100%;max-width:1180px;padding:28px 36px 20px;flex:1}
.section{margin:0 0 168px;scroll-margin-top:calc(var(--top) + 12px)}
.sec-head{display:flex;align-items:center;justify-content:space-between;gap:16px;flex-wrap:wrap;margin:0 0 24px}
.sec-head h2{font-size:52px;font-weight:800;line-height:1.05;letter-spacing:-.01em;margin:0;display:flex;align-items:center;gap:6px 22px;flex-wrap:wrap}
.h-count{margin-top:15px;font:500 20px var(--mono);color:var(--muted);letter-spacing:0}
.sec-tools{display:flex;align-items:center;gap:10px;margin-left:auto}
.about-btn{cursor:pointer;font:500 13px var(--sans);color:var(--muted);background:none;border:1px solid var(--line);border-radius:6px;height:30px;padding:0 10px;display:inline-flex;align-items:center;gap:6px}
.about-btn:hover,.about-btn[aria-expanded="true"]{color:var(--txt);border-color:var(--line2)}
.about-chev{display:inline-block;transition:transform .25s ease;font-size:10px}
.about-btn[aria-expanded="true"] .about-chev{transform:rotate(180deg)}
.about{display:grid;grid-template-rows:0fr;transition:grid-template-rows .28s ease}
.about.open{grid-template-rows:1fr}
.about-in{overflow:hidden;min-height:0}
.about-box{margin:0 0 16px;padding:12px 16px;border:1px solid var(--line);border-radius:var(--radius);background:var(--bg2);color:var(--muted);font-size:14px;line-height:1.6}
.about-box a{color:var(--txt)}
.about-box ul{margin:0;padding-left:18px}
.about-box li{margin:2px 0}
.about-box p{margin:8px 0 0}
.seg{display:inline-flex;border:1px solid var(--line);border-radius:6px;overflow:hidden;height:30px}
.seg-btn{cursor:pointer;font:500 13px var(--sans);color:var(--muted);background:var(--panel);border:none;padding:0 10px}
.seg-btn+.seg-btn{border-left:1px solid var(--line)}
.seg-btn:hover{color:var(--txt)}
html[data-diff="inline"] .seg-btn[data-layout="inline"],html[data-diff="split"] .seg-btn[data-layout="split"]{background:var(--panel2);color:var(--txt);font-weight:600}
.sub-h{font-size:17px;font-weight:800;margin:26px 0 10px}
/* hero */
.hero{display:flex;align-items:center;justify-content:space-between;gap:30px;margin:4px 0 32px}
.hero-text{min-width:0;flex:1}
.takehome{font-size:52px;font-weight:800;line-height:1.05;margin:0;display:flex;align-items:center;gap:16px}
.h-ico.warn{color:var(--warn)}
.h-ico.ok{color:var(--ok)}
.fact-note{margin-left:10px}
.hero-logo{flex:none;color:inherit;text-decoration:none}
.hero-mark .nfdl{display:block;height:52px;width:auto;color:var(--txt)}
/* run cards */
.runs{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));border:1px solid var(--line);border-radius:10px;overflow:hidden;background:var(--panel);margin-bottom:18px}
.run-chip{padding:14px 20px 16px;min-width:0}
.run-chip.run-a{border-top:4px solid var(--a)}
.run-chip.run-b{border-top:4px solid var(--b);border-left:1px solid var(--line)}
.run-head{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.run-name{font:700 16px var(--mono);overflow-wrap:anywhere}
.run-role{font-size:11px;font-weight:600;letter-spacing:.06em;text-transform:uppercase;color:var(--muted)}
.run-head .pill{margin-left:auto}
.run-sub{color:var(--muted);font-size:12px;margin-top:2px}
.run-facts{margin:10px -20px 0}
.run-fact{display:grid;grid-template-columns:136px minmax(0,1fr);gap:16px;padding:2px 20px;align-items:baseline;min-height:26px;box-sizing:border-box}
.run-fact.hl{background:var(--panel2)}
.run-fact dt{color:var(--muted);font-size:13px}
.run-fact dd{margin:0;font-size:13.5px;color:var(--txt);min-width:0;overflow-wrap:anywhere}
.run-fact-path{color:var(--muted);font-size:11.5px;word-break:break-all;margin-top:2px;font-family:var(--mono)}
.dp{display:inline-flex;align-items:center;height:20px;padding:0 8px;margin-left:6px;border-radius:10px;border:1px solid var(--line2);font:600 11.5px var(--sans);color:var(--txt);vertical-align:middle}
/* summary */
table.changes th.c-area{width:150px}
table.changes th.c-count{width:84px}
table.changes th.c-go{width:80px}
table.changes td.go{text-align:right;white-space:nowrap}
.fold-line{color:var(--muted);font-size:13px;padding:9px 14px;background:var(--bg2);border:1px solid var(--line);border-radius:var(--radius);margin-top:10px}
.card{background:var(--panel);border:1px solid var(--line);border-radius:var(--radius)}
.card-head{display:flex;align-items:baseline;gap:12px;padding:12px 16px;border-bottom:1px solid var(--line);font-size:13px}
.card-head h3{margin:0;font-size:17px;font-weight:800}
.card-head .mu{margin-left:auto}
.grid-card{overflow:hidden}
.task-grid{padding:8px 16px;font-size:13px;position:relative}
.task-grid.capped{max-height:178px;overflow:hidden}
.task-grid.capped::after{content:"";position:absolute;left:0;right:0;bottom:0;height:40px;background:linear-gradient(transparent,var(--panel))}
.tg-row{display:grid;grid-template-columns:minmax(120px,190px) 1fr auto;gap:18px;align-items:center;padding:5px 0}
.tg-row.same{display:none}
.grid-card.show-same .tg-row.same{display:grid}
.tg-proc{overflow:hidden;text-overflow:ellipsis;white-space:nowrap;color:var(--txt);text-decoration:none}
.tg-proc:hover{text-decoration:underline}
a.sq{text-decoration:none;cursor:pointer}
a.sq:hover{outline:2px solid var(--line2);outline-offset:1px}
.trow[id],tr[id]{scroll-margin-top:calc(var(--top) + 16px)}
@keyframes flash{from{background:var(--warn-bg,rgba(234,179,8,.25))}}
.flash,.flash>th,.flash>td,.flash>.trow-hdr{animation:flash 1.6s ease-out}
.sqs{display:flex;flex-wrap:wrap;gap:4px}
.sq{display:inline-flex;align-items:center;justify-content:center;width:18px;height:18px;border-radius:3px;
  font:700 10px/1 var(--mono);font-style:normal;color:var(--bg)}
.sq.c{background:var(--txt)} .sq.s{background:var(--line)}
.sq.a{background:var(--a)} .sq.b{background:var(--b)}
.sq.f{background:var(--bad-bg);border:2px solid var(--bad);color:var(--bad);font-size:11px}
.grid-foot{display:flex;flex-wrap:wrap;justify-content:space-between;align-items:center;gap:10px 18px;padding:9px 16px;border-top:1px solid var(--line);background:var(--bg2);font-size:13px;color:var(--muted)}
.legend{display:flex;flex-wrap:wrap;gap:6px 18px}
.legend span{display:inline-flex;align-items:center;gap:6px}
.grid-btns{display:flex;gap:16px}
.link-btn{cursor:pointer;background:none;border:none;padding:0;font:600 13px var(--sans);color:var(--txt);text-decoration:underline;text-decoration-color:var(--line2);text-underline-offset:2px}
.link-btn:hover{text-decoration-color:var(--txt)}
.link-btn[hidden]{display:none}
/* pills */
.pill{display:inline-flex;align-items:center;gap:4px;white-space:nowrap;height:22px;padding:0 8px;border-radius:5px;
  font:500 12px var(--sans);border:1px solid var(--line2);color:var(--txt);background:var(--panel)}
.pill.changed,.pill.renamed{border-color:var(--txt)}
.pill.added{border-color:var(--b);color:var(--b-ink);background:var(--b2)}
.pill.removed{border-color:var(--a);color:var(--a-ink);background:var(--a2)}
.pill.unchanged{border-style:dashed;color:var(--muted)}
.pill.warn{border-color:var(--warn);color:var(--warn)}
.pill.status-ok{border-color:var(--ok);color:var(--ok);background:var(--ok-bg);font-weight:600}
.pill.status-err{border-color:var(--bad);color:var(--bad);background:var(--bad-bg);font-weight:600}
.pill.status-unknown{border-style:dashed;color:var(--muted)}
.fail-mark{color:var(--bad);font-weight:700;white-space:nowrap}
.ok-mark{color:var(--muted);white-space:nowrap}
.chip{display:inline-flex;align-items:center;height:20px;padding:0 7px;border-radius:4px;font:500 11.5px var(--mono);
  border:1px solid var(--line2);color:var(--muted)}
.chips{display:flex;flex-wrap:wrap;align-items:center;gap:5px;min-width:0}
/* slower / faster verdict */
.vp{display:inline-flex;align-items:center;gap:5px;height:22px;padding:0 9px 0 3px;border-radius:11px;font:700 12px var(--mono);white-space:nowrap;vertical-align:middle}
.vp i{display:inline-flex;align-items:center;justify-content:center;width:16px;height:16px;border-radius:50%;font-style:normal;font-size:8px;color:#fff}
.vp.slow{background:var(--slow-bg);color:var(--slow)} .vp.slow i{background:var(--slow)}
.vp.fast{background:var(--fast-bg);color:var(--fast)} .vp.fast i{background:var(--fast)}
html:not([data-theme="light"]) .vp i{color:var(--bg)}
.vp.small{height:20px;font-size:11.5px}
/* folds: an obvious, clickable "N identical  Show" row */
details.fold{margin-top:10px;border:1px solid var(--line);border-radius:var(--radius);background:var(--bg2)}
details.fold>summary{cursor:pointer;list-style:none;display:flex;align-items:center;gap:10px;padding:9px 14px;color:var(--txt);font-size:13.5px;font-weight:500;border-radius:var(--radius)}
details.fold>summary:hover{background:var(--panel2)}
details.fold>summary::-webkit-details-marker{display:none}
.fold-chev{display:inline-block;transition:transform .2s ease;color:var(--muted);font-size:11px}
details.fold[open]>summary .fold-chev{transform:rotate(90deg)}
.fold-lbl{min-width:0}
.fold-act{margin-left:auto;font-size:12.5px;font-weight:600;color:var(--muted);border:1px solid var(--line2);border-radius:5px;padding:1px 8px}
.fold-act::after{content:"Show"}
details.fold[open]>summary .fold-act::after{content:"Hide"}
details.fold>table,details.fold>.dv,details.fold>.tlist{border:0;border-top:1px solid var(--line);border-radius:0 0 var(--radius) var(--radius);margin:0}
details.fold>.dv .code{border:0;border-radius:0 0 var(--radius) var(--radius)}
.plain-list{margin:0;padding:8px 14px 10px 38px;border-top:1px solid var(--line);font-size:13px}
details.caveat{margin:0 0 14px;border:1px solid var(--warn);border-radius:var(--radius);padding:10px 14px;font-size:13.5px}
details.caveat>summary{cursor:pointer;list-style:none}
details.caveat>summary::-webkit-details-marker{display:none}
details.caveat>summary::after{content:" details ▸";color:var(--muted);white-space:nowrap}
details.caveat[open]>summary::after{content:" ▾"}
details.caveat p{margin:8px 0 0;color:var(--muted)}
.mode-note{color:var(--muted);font-size:14px;margin:0 0 14px;line-height:1.6}
.warn-note{font-size:14px;margin:0 0 14px;line-height:1.6;border:1px solid var(--line2);border-radius:var(--radius);padding:10px 14px}
/* tables */
table{width:100%;border-collapse:separate;border-spacing:0;background:var(--panel);border:1px solid var(--line);border-radius:var(--radius);overflow:hidden}
th,td{text-align:left;padding:9px 14px;border-bottom:1px solid var(--line);vertical-align:top;font-size:14px;overflow-wrap:anywhere}
thead th{overflow-wrap:normal;color:var(--muted);font-size:11.5px;font-weight:600;letter-spacing:.05em;text-transform:uppercase;background:var(--panel2)}
thead th.run-th{text-transform:none;letter-spacing:0;font-size:12.5px}
thead th .rn{font-family:var(--mono);color:var(--txt);font-weight:500}
thead th.narrow{width:90px}
td>.cell-label{display:none}
tbody tr:last-child th,tbody tr:last-child td{border-bottom:none}
table.kv th{width:200px}
table.kv tbody th{font-weight:600;font-family:var(--mono);font-size:13px}
td.mono,th.mono,td.val{font-size:13px;font-family:var(--mono)}
.row-obvious th{color:var(--muted)}
.tag-auto{display:inline-block;margin-left:6px;padding:1px 6px;border-radius:4px;font:500 11px var(--mono);color:var(--muted);border:1px solid var(--line);vertical-align:middle}
.src{font:500 12.5px var(--mono);color:var(--muted)} .src strong{color:var(--txt)}
.src-na{color:var(--muted)}
.rename-from{display:block;color:var(--muted);font-size:12px;font-weight:400}
.tabset{margin-bottom:16px}
.tabs{display:flex;gap:22px;margin-bottom:12px;border-bottom:1px solid var(--line)}
.tab{cursor:pointer;font:600 14px var(--sans);color:var(--muted);background:none;border:none;display:inline-flex;align-items:center;gap:6px;
  padding:9px 0;border-bottom:2px solid transparent;margin-bottom:-1px}
.tab:hover{color:var(--txt)}
.tab.active{color:var(--txt);border-bottom-color:var(--txt)}
.tab-panel{display:none}
.tab-panel.is-active{display:block}
.tab-panel .dag-graph{margin-bottom:0}
/* expandable list rows (tasks, files, logs): one table, not separate panels */
.tlist{border:1px solid var(--line);border-radius:var(--radius);background:var(--panel);overflow:hidden}
.tlist-head,.trow-hdr{display:grid;grid-template-columns:12px minmax(150px,1.1fr) minmax(0,2fr) minmax(90px,.8fr) auto;gap:12px;align-items:center;padding:9px 14px}
.tlist-head{color:var(--muted);font-size:11.5px;font-weight:600;letter-spacing:.05em;text-transform:uppercase;background:var(--panel2);border-bottom:1px solid var(--line)}
.trow{border-bottom:1px solid var(--line)}
.trow:last-child{border-bottom:none}
.trow-hdr{cursor:pointer;user-select:none}
.trow-hdr:hover{background:var(--panel2)}
.trow-hdr:focus-visible{outline:2px solid var(--txt);outline-offset:-2px}
.chev{display:inline-block;color:var(--muted);font-size:11px;transition:transform .2s ease}
.row-act{font-size:12.5px;font-weight:600;color:var(--muted);border:1px solid var(--line2);border-radius:5px;padding:1px 8px;justify-self:end}
.row-act::after{content:"Show"}
.trow.open>.trow-hdr .row-act::after{content:"Hide"}
.trow-hdr:hover .row-act{color:var(--txt)}
.tlist-head>span:last-child{width:46px}
.trow.open>.trow-hdr .chev{transform:rotate(90deg);color:var(--txt)}
.task-key{font-family:var(--mono);font-size:13.5px;font-weight:700;overflow-wrap:anywhere;min-width:0}
.task-sum{color:var(--muted);font-size:12.5px;min-width:0}
.task-proc{color:var(--muted);font-family:var(--mono);font-size:12.5px;overflow-wrap:anywhere;min-width:0}
.trow-body{display:none;padding:12px 14px 16px 38px;border-top:1px solid var(--line);background:var(--bg)}
.trow.open>.trow-body{display:block}
.solo-note{color:var(--muted);margin-top:0}
.metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(240px,1fr));gap:14px;margin:4px 0 16px}
.metric-label{color:var(--muted);font-size:11.5px;font-weight:600;letter-spacing:.05em;text-transform:uppercase;margin-bottom:6px}
.bars{display:flex;flex-direction:column;gap:6px}
.bar-row{display:flex;align-items:center;gap:8px}
.bar-track{flex:1;height:10px;background:var(--bg2);border-radius:3px;overflow:hidden}
.bar-fill{height:100%;border-radius:3px}
.bar-fill.a{background:var(--a)}
.bar-fill.b{background:var(--b)}
.bar-val{min-width:80px;text-align:right;font-size:12px;color:var(--txt);font-family:var(--mono)}
.diff-table{margin-bottom:12px}
/* text diffs: Run A lines blue, Run B lines orange, lettered in the gutter;
   changed words get a stronger tint. Both layouts are rendered; the page's
   switch (html[data-diff]) shows one. */
.dv{margin:6px 0 12px}
.code{background:var(--panel);border:1px solid var(--line);border-radius:6px;overflow:hidden;font:12px/20px var(--mono);padding:0}
.dv-split{display:none}
html[data-diff="split"] .dv-inline{display:none}
html[data-diff="split"] .dv-split{display:block}
.sr{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr)}
.sr>.cl:first-child,.sp>.sp-col:first-child{border-right:1px solid var(--line)}
.sp-col{overflow-x:auto;min-width:0}
.sp-in{min-width:max-content}
.sp .cl .lt{white-space:pre;overflow-wrap:normal}
.sr-head{font:600 12px var(--sans);color:var(--muted);border-bottom:1px solid var(--line);background:var(--bg2)}
.sr-head>div{padding:6px 12px;display:flex;align-items:center;gap:6px}
.sr-head>div:first-child{border-right:1px solid var(--line)}
.cl{display:grid;grid-template-columns:auto 2em minmax(0,1fr);padding:0 12px 0 0;line-height:20px;min-height:20px}
.dv-inline .cl{grid-template-columns:auto auto 2em minmax(0,1fr)}
.cl .ln{min-width:3.4em;padding:0 8px 0 6px;text-align:right;color:var(--muted);opacity:.75;user-select:none;border-right:1px solid var(--line);font-variant-numeric:tabular-nums}
.cl.del .ln{background:var(--a3)} .cl.ins .ln{background:var(--b3)}
.no-ln .cl .ln{min-width:0;padding:0;border-right:0}
.cl .gutter{text-align:center;color:var(--muted);user-select:none}
.cl .lt{white-space:pre-wrap;overflow-wrap:anywhere;min-width:0}
.cl.del{background:var(--a2);color:var(--a-ink)}
.cl.ins{background:var(--b2);color:var(--b-ink)}
.cl.del .gutter,.cl.ins .gutter{font-weight:700;color:inherit}
.cl.del mark{background:var(--a3);color:inherit;padding:0;border-radius:2px}
.cl.ins mark{background:var(--b3);color:inherit;padding:0;border-radius:2px}
.cl.eq{color:var(--muted)}
.cl.empty{background:var(--bg2)}
.hunk-sep{height:24px;line-height:24px;background:var(--panel2);color:var(--muted);padding-left:1em;font-size:12px;white-space:pre;user-select:none}
.diff-empty{color:var(--muted);font-size:13px;padding:12px}
.log-file{margin:12px 0 4px;font-size:13px;display:flex;gap:8px;align-items:center;flex-wrap:wrap}
.dv-switch{margin-left:auto}
.dv-switch .seg{height:26px}
/* performance dumbbell */
.rp-plot{overflow-x:auto;border:1px solid var(--line);border-radius:var(--radius);background:var(--panel);margin-bottom:14px}
.rp-title{padding:10px 16px 0;font-size:13px;font-weight:600;color:var(--muted)}
.rp-svg{display:block;max-width:100%;height:auto;padding:4px 16px 10px}
.rp-grid{stroke:var(--line);stroke-width:1}
.rp-tick{fill:var(--muted);font:500 11px var(--mono)}
.rp-grp{fill:var(--txt);font:700 12.5px var(--mono)}
.rp-lbl{fill:var(--txt);font:500 12px var(--mono)}
.rp-link{cursor:pointer}
.rp-link text{text-decoration:none}
.rp-link:hover text{text-decoration:underline}
.rp-same{fill:var(--muted);font:500 11px var(--mono)}
.rp-stick{stroke:var(--txt);stroke-width:2}
.rp-ahp{fill:var(--txt)}
.rp-a{fill:var(--a)} .rp-b{fill:var(--b)}
.rp-val{fill:var(--muted);font:500 12px var(--mono)}
.rp-verdict{font:700 12px var(--mono)}
.rp-tri{fill:#fff}
html:not([data-theme="light"]) .rp-tri{fill:var(--bg)}
.rp-row.worse .rp-pill{fill:var(--slow-bg)} .rp-row.worse .rp-ico{fill:var(--slow)} .rp-row.worse .rp-verdict{fill:var(--slow)}
.rp-row.better .rp-pill{fill:var(--fast-bg)} .rp-row.better .rp-ico{fill:var(--fast)} .rp-row.better .rp-verdict{fill:var(--fast)}
.rp-legend{display:flex;flex-wrap:wrap;gap:18px;padding:9px 16px;border-top:1px solid var(--line);background:var(--bg2);font-size:13px}
/* DAG */
.dag-graph{border:1px solid var(--line);border-radius:var(--radius);background:var(--panel);padding:16px;margin-bottom:16px;min-width:0}
.dag-view{overflow:auto;max-height:72vh;overscroll-behavior:contain}
.dag-view.panning{cursor:grabbing;user-select:none}
.dag-svg{display:block;flex:none}
.dag-svg[hidden]{display:none}
.dag-tools{display:flex;flex-wrap:wrap;align-items:center;gap:8px 14px;margin:-4px 0 12px}
.dag-tools[hidden]{display:none}
.dag-tools .seg{display:inline-flex;align-items:center;border:1px solid var(--line);border-radius:8px;overflow:hidden;background:var(--bg2)}
.dag-tools button{font:600 12.5px var(--sans);color:var(--txt);background:none;border:0;border-right:1px solid var(--line);padding:5px 10px;cursor:pointer;min-width:30px}
.dag-tools button:last-child{border-right:0}
.dag-tools button:hover{background:var(--panel)}
.dag-tools button.on{background:var(--panel);box-shadow:inset 0 -2px 0 var(--txt)}
.dag-tools button:focus-visible{outline:2px solid var(--b);outline-offset:-2px}
.dag-pct{font:600 12px var(--mono);color:var(--muted);min-width:44px;text-align:center;border-right:1px solid var(--line);padding:5px 4px}
.dag-hint{font-size:12px;color:var(--muted)}
.dag-node{cursor:pointer}
.dag-node:focus{outline:none}
.dag-node:focus-visible rect{stroke:var(--txt);stroke-width:2.5}
.dag-node rect{fill:var(--panel);stroke:var(--line2);stroke-width:1.5}
.dag-node.fold rect{fill:var(--bg2);stroke:var(--line2);stroke-dasharray:2 3}
.dag-node.fold text{fill:var(--muted)}
.dag-node .dag-scope{fill:var(--muted);font:500 9.5px var(--mono)}
.dag-svg .dag-node,.dag-svg .dag-edge,.dag-svg .dag-elbl{transition:opacity .12s}
.dag-svg.hl .dag-node:not(.on),.dag-svg.hl .dag-edge:not(.on),.dag-svg.hl .dag-elbl:not(.on){opacity:.15}
.dag-svg.hl .dag-edge.on{stroke-width:2.6}
.dag-node.sel rect{stroke:var(--txt);stroke-width:2.5}
.dag-node.add rect{fill:var(--b2);stroke:var(--b);stroke-width:2}
.dag-node.rem rect{fill:var(--a2);stroke:var(--a);stroke-width:2;stroke-dasharray:5 3}
.dag-node text{fill:var(--txt);font:700 11px var(--mono)}
.dag-edge{fill:none;stroke-width:2}
.dag-edge.eq{stroke:var(--muted);stroke-width:1.5}
.dag-edge.add{stroke:var(--b)}
.dag-edge.rem{stroke:var(--a);stroke-dasharray:6 4}
.dag-ah.eq{fill:var(--muted)} .dag-ah.add{fill:var(--b)} .dag-ah.rem{fill:var(--a)}
.dag-elbl{font:700 11px var(--mono)}
.dag-elbl.add{fill:var(--b)} .dag-elbl.rem{fill:var(--a)}
.dag-legend{display:flex;flex-wrap:wrap;gap:18px;margin-top:14px;font-size:13px;color:var(--muted)}
.dag-legend .lg{display:flex;align-items:center;gap:8px}
.dag-legend .ln{width:24px;border-top:2px solid;display:inline-block}
.dag-legend .ln.eq{border-color:var(--muted)}
.dag-legend .ln.add{border-color:var(--b)}
.dag-legend .ln.rem{border-top-style:dashed;border-color:var(--a)}
.dag-legend .lg[hidden]{display:none}
.dag-legend .bx{width:20px;height:12px;border-radius:3px;display:inline-block}
.dag-legend .bx.fold{background:var(--bg2);border:1.5px dashed var(--line2)}
.foot{text-align:center;color:var(--muted);padding:26px 30px 30px;border-top:1px solid var(--line);font-size:13px}
.foot-sub{margin-top:6px;font-size:12.5px;color:var(--muted)}
.foot-sub strong{color:var(--txt)}
.foot a{color:var(--txt);text-decoration:none}
.foot a:hover{text-decoration:underline}
/* Phones and narrow windows. Kept last so it overrides the base rules above. */
@media (max-width:820px){
  .topbar{display:flex;gap:10px;padding:0 12px}
  .runkey{display:none}
  .tb-actions{margin-left:auto}
  .menu-toggle{display:inline-grid}
  /* The sidebar becomes a dropdown under the top bar, opened by the menu button. */
  .layout{display:block}
  .sidenav{display:none;position:fixed;top:var(--top);left:0;right:0;z-index:25;height:auto;max-height:calc(100vh - var(--top));
    padding:10px 12px 14px;border-right:none;border-bottom:1px solid var(--line);box-shadow:0 12px 24px var(--shadow)}
  html.nav-open .sidenav{display:flex}
  .sidenav a{padding:10px 12px}
  .wrap{padding:16px}
  .hero{flex-direction:column-reverse;gap:10px}
  .hero-mark .nfdl{height:34px;width:auto}
  .takehome{font-size:34px;gap:10px}
  .runs{grid-template-columns:minmax(0,1fr)}
  .run-chip.run-b{border-left:none;border-top:4px solid var(--b)}
  .sec-head h2{font-size:36px}
  .section{margin-bottom:96px}
  /* Tables become one card per row: the row's name on top, then one
     "label  value" line per column (labels are copied from the header by JS). */
  table,thead,tbody,tr,th,td{display:block;width:auto}
  table thead{display:none}
  tbody tr{padding:10px 14px;border-bottom:1px solid var(--line)}
  tbody tr:last-child{border-bottom:none}
  th,td,table.kv th,table.changes th.c-area{width:auto;padding:0;border-bottom:none;font-size:13px;overflow-wrap:break-word}
  tbody th{margin-bottom:4px}
  td{padding:2px 0}
  td.has-label{display:grid;grid-template-columns:minmax(84px,32%) minmax(0,1fr);gap:10px;align-items:baseline}
  td>.cell-label{display:block;color:var(--muted);font:500 12px var(--sans);overflow-wrap:break-word}
  td>.cell-label .rt{top:0}
  td>.cell-val{min-width:0;overflow-wrap:anywhere}
  table.changes td.go{text-align:left}
  /* List rows stack: name and process on one line, the summary under them. */
  .tlist-head{display:none}
  .trow-hdr{grid-template-columns:12px minmax(0,1fr) auto auto;row-gap:4px}
  .trow-hdr .task-sum{grid-column:2 / -1;grid-row:2}
  .trow-body{padding:10px 12px 14px}
  .tg-row{grid-template-columns:1fr;gap:4px}
  /* The plot does not fit a phone: show the values table instead. */
  .rp-plot{display:none}
  .values-fold>summary{display:none}
  .values-fold{border:0;background:none}
  .values-fold>table{border:1px solid var(--line);border-radius:var(--radius)}
  /* Side by side does not fit: always inline. */
  .seg,.dv-bar{display:none}
  html[data-diff="split"] .dv-inline{display:block}
  html[data-diff="split"] .dv-split{display:none}
}
'''

    private static final String JS = '''
function toggleTask(hdr){
  var row = hdr.parentElement;
  var open = row.classList.toggle('open');
  hdr.setAttribute('aria-expanded', open ? 'true' : 'false');
}
document.addEventListener('keydown', function(e){
  if((e.key === 'Enter' || e.key === ' ') && e.target.classList && e.target.classList.contains('trow-hdr')){
    e.preventDefault(); toggleTask(e.target);
  }
});
// Task-grid links: open whatever hides the target (an identical-items fold,
// a collapsed task row), scroll to it and flash it.
document.addEventListener('click', function(e){
  var a = e.target.closest && e.target.closest('a[href^="#task-"],a[href^="#proc-"]');
  if(!a) return;
  var t = document.getElementById(a.getAttribute('href').slice(1));
  if(!t) return;
  e.preventDefault();
  for(var d = t.parentElement; d; d = d.parentElement){ if(d.tagName === 'DETAILS') d.open = true; }
  if(t.classList.contains('trow') && !t.classList.contains('open')) toggleTask(t.querySelector('.trow-hdr'));
  t.scrollIntoView({block: 'start', behavior: 'smooth'});
  t.classList.remove('flash'); void t.offsetWidth; t.classList.add('flash');
  history.replaceState(null, '', a.getAttribute('href'));
});
// Give every table cell a copy of its column header (shown only on narrow
// screens, where each row is laid out as a card of "label  value" lines).
(function(){
  document.querySelectorAll('table').forEach(function(t){
    var head = t.tHead && t.tHead.rows[0];
    if(!head) return;
    var labels = [];
    Array.prototype.forEach.call(head.cells, function(c){
      for(var i = 0; i < (c.colSpan || 1); i++) labels.push(c.innerHTML.trim());
    });
    Array.prototype.forEach.call(t.tBodies, function(tb){
      Array.prototype.forEach.call(tb.rows, function(row){
        var col = 0;
        Array.prototype.forEach.call(row.cells, function(cell){
          var span = cell.colSpan || 1, label = labels[col];
          col += span;
          if(cell.tagName !== 'TD' || span > 1 || !label) return;
          var val = document.createElement('span');
          val.className = 'cell-val';
          while(cell.firstChild) val.appendChild(cell.firstChild);
          var lab = document.createElement('span');
          lab.className = 'cell-label';
          lab.setAttribute('aria-hidden', 'true');
          lab.innerHTML = label;
          cell.appendChild(lab); cell.appendChild(val);
          cell.classList.add('has-label');
        });
      });
    });
  });
})();
// Theme toggle (initial theme already applied by the inline <head> script).
(function(){
  var root = document.documentElement, KEY = 'nf-diff-theme';
  var btn = document.getElementById('theme-toggle');
  if(!btn) return;
  function sync(){ btn.setAttribute('aria-checked', root.getAttribute('data-theme') === 'dark' ? 'true' : 'false'); }
  sync();
  btn.addEventListener('click', function(){
    var next = root.getAttribute('data-theme') === 'light' ? 'dark' : 'light';
    root.setAttribute('data-theme', next);
    try{ localStorage.setItem(KEY, next); }catch(e){}
    sync();
  });
})();
// Run cards: hovering a fact highlights the same row in both cards.
(function(){
  var runs = document.querySelector('.runs');
  if(!runs) return;
  function mark(row, on){
    if(!row) return;
    runs.querySelectorAll('.run-fact[data-row="' + row.getAttribute('data-row') + '"]').forEach(function(r){ r.classList.toggle('hl', on); });
  }
  runs.addEventListener('mouseover', function(e){ mark(e.target.closest('.run-fact'), true); });
  runs.addEventListener('mouseout', function(e){ mark(e.target.closest('.run-fact'), false); });
})();
// Links to the summary go to the very top of the page.
document.addEventListener('click', function(e){
  var a = e.target.closest && e.target.closest('a[href="#summary"]');
  if(!a) return;
  e.preventDefault();
  window.scrollTo({top: 0, behavior: 'smooth'});
  history.replaceState(null, '', '#summary');
});
// Diff layout switch: inline or side by side, for every diff on the page.
(function(){
  var root = document.documentElement;
  document.querySelectorAll('.seg-btn').forEach(function(b){
    b.addEventListener('click', function(){
      var mode = b.getAttribute('data-layout');
      root.setAttribute('data-diff', mode);
      try{ localStorage.setItem('nf-diff-layout', mode); }catch(e){}
    });
  });
})();
// "About" toggles beside each section heading.
(function(){
  document.querySelectorAll('.about-btn').forEach(function(b){
    var box = b.closest('.sec-head').nextElementSibling;
    b.addEventListener('click', function(){
      var open = !box.classList.contains('open');
      box.classList.toggle('open', open);
      b.setAttribute('aria-expanded', open ? 'true' : 'false');
    });
  });
})();
// Tasks-by-process grid: identical processes hidden, height capped.
(function(){
  var card = document.getElementById('task-grid');
  if(!card) return;
  var grid = card.querySelector('.task-grid');
  var more = card.querySelector('.tg-more');
  var same = card.querySelector('.tg-same');
  var expanded = false, CAP = 5;
  function update(){
    var rows = Array.prototype.filter.call(grid.querySelectorAll('.tg-row'), function(r){ return r.offsetParent !== null || getComputedStyle(r).display !== 'none'; });
    var visible = rows.filter(function(r){ return getComputedStyle(r).display !== 'none'; }).length;
    var cap = !expanded && visible > CAP;
    grid.classList.toggle('capped', cap);
    more.hidden = visible <= CAP;
    more.textContent = expanded ? 'Show fewer' : 'Show all ' + visible + ' processes';
  }
  more.addEventListener('click', function(){ expanded = !expanded; update(); });
  if(same) same.addEventListener('click', function(){
    var on = card.classList.toggle('show-same');
    var n = same.getAttribute('data-n');
    same.textContent = on ? 'Hide identical processes' : 'Show ' + n + ' identical process' + (n === '1' ? '' : 'es');
    update();
  });
  update();
})();
// Section nav: plain anchors (one long page); highlight the section being
// read; on narrow screens the nav is a dropdown opened by the menu button.
(function(){
  var root = document.documentElement;
  var links = Array.prototype.slice.call(document.querySelectorAll('.sidenav a'));
  var ids = links.map(function(a){ return a.getAttribute('href').slice(1); });
  var menu = document.getElementById('menu-toggle');
  var narrow = window.matchMedia ? matchMedia('(max-width:820px)') : { matches: false };
  function setMenu(open){
    root.classList.toggle('nav-open', open);
    if(menu) menu.setAttribute('aria-expanded', open ? 'true' : 'false');
  }
  if(menu) menu.addEventListener('click', function(){ setMenu(!root.classList.contains('nav-open')); });
  document.addEventListener('keydown', function(e){ if(e.key === 'Escape') setMenu(false); });
  document.addEventListener('click', function(e){
    if(root.classList.contains('nav-open') && !e.target.closest('.sidenav') && !e.target.closest('#menu-toggle')) setMenu(false);
  });
  links.forEach(function(a){ a.addEventListener('click', function(){ setMenu(false); }); });
  var ticking = false;
  function spy(){
    ticking = false;
    // The nav lists sections with no differences last, so pick by page
    // position: the section whose top is the latest one above the line.
    var cur = 0, best = -Infinity;
    ids.forEach(function(sid, i){
      var sec = document.getElementById(sid);
      if(!sec) return;
      var t = sec.getBoundingClientRect().top;
      if(t <= 110 && t > best){ best = t; cur = i; }
    });
    if(window.innerHeight + window.scrollY >= document.documentElement.scrollHeight - 4){
      // At the very bottom, the last section is the one being read.
      var last = ids.length - 1;
      while(last > 0 && links[last].classList.contains('same')) last--;
      var hash = location.hash.slice(1);
      cur = ids.indexOf(hash) >= 0 ? ids.indexOf(hash) : Math.max(cur, last);
    }
    links.forEach(function(l, i){ l.classList.toggle('active', i === cur); });
  }
  window.addEventListener('scroll', function(){ if(!ticking){ ticking = true; requestAnimationFrame(spy); } }, { passive: true });
  window.addEventListener('hashchange', spy);
  spy();
  // On phones the performance plot is hidden; its values table is shown open.
  function phoneFolds(){
    document.querySelectorAll('.values-fold').forEach(function(d){ if(narrow.matches) d.open = true; });
  }
  phoneFolds();
  if(narrow.addEventListener) narrow.addEventListener('change', function(){ setMenu(false); phoneFolds(); });
})();
// Generic tabsets: switch panels within a .tabset by matching data-tab values
// (the wiring section's Changes / Run A / Run B views).
(function(){
  document.querySelectorAll('.tabset').forEach(function(set){
    var tabs = Array.prototype.slice.call(set.querySelectorAll('.tab'));
    var panels = Array.prototype.slice.call(set.querySelectorAll('.tab-panel'));
    tabs.forEach(function(tab){
      tab.addEventListener('click', function(){
        var which = tab.getAttribute('data-tab');
        tabs.forEach(function(t){
          var on = t === tab;
          t.classList.toggle('active', on);
          t.setAttribute('aria-selected', on ? 'true' : 'false');
        });
        panels.forEach(function(p){ p.classList.toggle('is-active', p.getAttribute('data-tab') === which); });
      });
    });
  });
})();
// Wiring diagrams: zoom (buttons, Ctrl/Cmd + wheel), drag to pan, the
// "Changes only" / "Full graph" switch, and tracing a process's upstream and
// downstream wiring on hover / click. Without this script each graph is
// shown at its natural size in a scrolling box.
(function(){
  var MIN = 0.1, MAX = 2.5, STEP = 1.25;
  document.querySelectorAll('.dag-graph').forEach(function(g){
    var tools = g.querySelector('.dag-tools'), view = g.querySelector('.dag-view');
    if(!tools || !view) return;
    tools.hidden = false;
    var pct = tools.querySelector('.dag-pct');
    var scale = 1, auto = true, ready = false;
    function cur(){ return view.querySelector('svg.dag-svg:not([hidden])'); }
    function nat(s){ return [+s.getAttribute('width'), +s.getAttribute('height')]; }
    function fitScale(){ var s = cur(); return s ? Math.min(1, (view.clientWidth - 2) / nat(s)[0]) : 1; }
    function apply(){
      var s = cur(); if(!s) return;
      var n = nat(s);
      s.style.width = Math.round(n[0] * scale) + 'px';
      s.style.height = Math.round(n[1] * scale) + 'px';
      pct.textContent = Math.round(scale * 100) + '%';
    }
    // Fit the width when the labels stay readable that way, else actual size.
    function reset(){
      if(!view.clientWidth) return;
      var f = fitScale();
      scale = f >= 0.6 ? f : 1; auto = true; ready = true; apply();
    }
    function zoomTo(s, cx, cy){
      s = Math.max(MIN, Math.min(MAX, s));
      if(cx == null){ cx = view.clientWidth / 2; cy = view.clientHeight / 2; }
      var ratio = s / scale, x = view.scrollLeft + cx, y = view.scrollTop + cy;
      scale = s; auto = false; apply();
      view.scrollLeft = x * ratio - cx; view.scrollTop = y * ratio - cy;
    }
    function setView(v){
      // SVG elements have no .hidden property: set the attribute itself.
      view.querySelectorAll('svg.dag-svg').forEach(function(s){ s.toggleAttribute('hidden', s.getAttribute('data-view') !== v); });
      g.querySelectorAll('.dag-legend [data-view]').forEach(function(e){ e.hidden = e.getAttribute('data-view') !== v; });
      tools.querySelectorAll('.dag-v').forEach(function(b){
        var on = b.getAttribute('data-v') === v;
        b.classList.toggle('on', on); b.setAttribute('aria-pressed', on ? 'true' : 'false');
      });
      view.scrollLeft = 0; view.scrollTop = 0;
      reset();
    }
    g.dagReset = function(){ if(!ready) reset(); };
    tools.addEventListener('click', function(e){
      var b = e.target.closest('button'); if(!b) return;
      var z = b.getAttribute('data-z'), v = b.getAttribute('data-v');
      if(v) setView(v);
      else if(z === 'in') zoomTo(scale * STEP);
      else if(z === 'out') zoomTo(scale / STEP);
      else if(z === 'fit') { zoomTo(fitScale()); auto = true; }
      else if(z === 'one') zoomTo(1);
    });
    view.addEventListener('wheel', function(e){
      if(!(e.ctrlKey || e.metaKey)) return;
      e.preventDefault();
      var r = view.getBoundingClientRect();
      zoomTo(scale * Math.pow(1.0018, -e.deltaY), e.clientX - r.left, e.clientY - r.top);
    }, { passive: false });
    // Drag the background to pan (mouse only; touch scrolls natively).
    var drag = null, moved = false;
    view.addEventListener('pointerdown', function(e){
      if(e.pointerType !== 'mouse' || e.button !== 0) return;
      drag = { x: e.clientX, y: e.clientY, l: view.scrollLeft, t: view.scrollTop }; moved = false;
    });
    window.addEventListener('pointermove', function(e){
      if(!drag) return;
      var dx = e.clientX - drag.x, dy = e.clientY - drag.y;
      if(!moved && Math.abs(dx) + Math.abs(dy) < 5) return;
      moved = true; view.classList.add('panning');
      view.scrollLeft = drag.l - dx; view.scrollTop = drag.t - dy;
    });
    window.addEventListener('pointerup', function(){ drag = null; view.classList.remove('panning'); });
    var resizeT;
    window.addEventListener('resize', function(){
      clearTimeout(resizeT);
      resizeT = setTimeout(function(){ if(auto && view.clientWidth) reset(); }, 120);
    });

    // Trace: a process plus everything upstream and downstream of it.
    view.querySelectorAll('svg.dag-svg').forEach(function(svg){
      var fwd = {}, back = {}, pinned = null;
      svg.querySelectorAll('.dag-edge').forEach(function(e){
        var f = e.getAttribute('data-f'), t = e.getAttribute('data-t');
        (fwd[f] = fwd[f] || []).push(t); (back[t] = back[t] || []).push(f);
      });
      function walk(start, adj){
        var seen = {}, stack = [start];
        seen[start] = true;
        while(stack.length){ (adj[stack.pop()] || []).forEach(function(v){ if(!seen[v]){ seen[v] = true; stack.push(v); } }); }
        return seen;
      }
      function show(n){
        svg.querySelectorAll('.on,.sel').forEach(function(e){ e.classList.remove('on', 'sel'); });
        if(n == null){ svg.classList.remove('hl'); return; }
        var up = walk(n, back), down = walk(n, fwd);
        svg.classList.add('hl');
        svg.querySelectorAll('[data-n]').forEach(function(e){
          var i = e.getAttribute('data-n'); if(up[i] || down[i]) e.classList.add('on');
        });
        svg.querySelectorAll('[data-f]').forEach(function(e){
          var f = e.getAttribute('data-f'), t = e.getAttribute('data-t');
          if((up[f] && up[t]) || (down[f] && down[t])) e.classList.add('on');
        });
        var node = svg.querySelector('.dag-node[data-n="' + n + '"]');
        if(node) node.classList.add('sel');
      }
      function nodeOf(e){ return e.target.closest && e.target.closest('.dag-node'); }
      svg.addEventListener('mouseover', function(e){ var nd = nodeOf(e); if(nd && pinned == null) show(nd.getAttribute('data-n')); });
      svg.addEventListener('mouseout', function(e){ var nd = nodeOf(e); if(nd && pinned == null) show(null); });
      svg.addEventListener('focusin', function(e){ var nd = nodeOf(e); if(nd && pinned == null) show(nd.getAttribute('data-n')); });
      svg.addEventListener('focusout', function(){ if(pinned == null) show(null); });
      function activate(nd){
        if(nd && nd.classList.contains('fold')){ pinned = null; show(null); setView('full'); return; }
        var n = nd ? nd.getAttribute('data-n') : null;
        pinned = (n != null && n !== pinned) ? n : null;
        show(pinned != null ? pinned : null);
      }
      svg.addEventListener('click', function(e){ if(moved) return; activate(nodeOf(e)); });
      svg.addEventListener('keydown', function(e){
        var nd = nodeOf(e);
        if(nd && (e.key === 'Enter' || e.key === ' ')){ e.preventDefault(); activate(nd); }
        else if(e.key === 'Escape'){ pinned = null; show(null); }
      });
    });

    if(tools.querySelector('.dag-v[data-v="focus"]')) setView('focus'); else reset();
  });
  // A graph inside a hidden tab has no width yet: size it when its tab opens.
  document.addEventListener('click', function(e){
    if(!e.target.closest || !e.target.closest('.tabset .tab')) return;
    document.querySelectorAll('.tab-panel.is-active .dag-graph').forEach(function(g){ if(g.dagReset) g.dagReset(); });
  });
})();
'''
}
