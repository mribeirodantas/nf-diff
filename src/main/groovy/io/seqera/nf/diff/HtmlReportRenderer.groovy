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
 *       deficiencies, so red/green is never used to carry meaning.</li>
 *   <li>Severity is weight, not hue: a failure is a solid ink pill, a change an
 *       outlined one, identical a dashed grey one.</li>
 *   <li>Comparisons read A &rarr; B, and identical rows are folded away.</li>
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
        // Set the theme before first paint to avoid a flash of the wrong palette.
        sb << '<script>(function(){try{var k="nf-diff-theme",s=localStorage.getItem(k),' +
                't=s||((window.matchMedia&&matchMedia("(prefers-color-scheme: light)").matches)?"light":"dark");' +
                'document.documentElement.setAttribute("data-theme",t);}catch(e){}})();</script>\n'
        sb << FONT_LINKS
        sb << '<style>\n' << css() << '\n</style>\n'
        sb << '</head>\n<body>\n'

        renderTopbar(sb, diff)
        renderHeader(sb, diff)
        sb << '<div class="layout">\n'
        renderNav(sb, diff)
        sb << '<main class="wrap">\n'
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
        renderPager(sb)
        sb << '</main>\n'
        sb << '</div>\n'
        renderFooter(sb, diff)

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

    /** Compact "A tiny_bose → B sharp_kepler" key. */
    private String runKey() {
        return "<span class=\"runkey\">${tag('a')}<span class=\"mono\">${esc(nameA)}</span><span class=\"arrow\">&rarr;</span>${tag('b')}<span class=\"mono\">${esc(nameB)}</span></span>"
    }

    // ------------------------------------------------------------------ topbar

    private void renderTopbar(StringBuilder sb, DiffResult diff) {
        final total = diff.tasksChanged + diff.tasksAdded + diff.tasksRemoved
        final verdict = diff.identical
                ? '<span class="verdict same">= identical</span>'
                : "<span class=\"verdict diff\">~ different · ${total} task${total == 1 ? '' : 's'}</span>"
        sb << '<header class="topbar">\n'
        sb << '  <div class="brand">' << (inlineLogo() ?: '<span>nf-diff</span>') << '</div>\n'
        sb << '  ' << runKey() << '\n'
        sb << '  ' << verdict << '\n'
        sb << '  <button class="theme-toggle" id="theme-toggle" type="button" title="Toggle light/dark theme" aria-label="Toggle light/dark theme">'
        sb << '<span class="ti-dark">' << ICON_SUN << '</span><span class="ti-light">' << ICON_MOON << '</span></button>\n'
        // Narrow screens only: opens the section menu (the sidebar becomes a dropdown).
        sb << '  <button class="menu-toggle" id="menu-toggle" type="button" aria-controls="nav" aria-expanded="false" aria-label="Sections">' << ICON_MENU << '</button>\n'
        sb << '</header>\n'
    }

    // ---------------------------------------------------------------- header

    private void renderHeader(StringBuilder sb, DiffResult diff) {
        sb << '<section class="hero">\n'
        sb << '  <div class="runs">\n'
        sb << runCard(diff, diff.runA, 'a')
        sb << runCard(diff, diff.runB, 'b')
        sb << '  </div>\n'
        final shared = sharedFacts(diff)
        if( shared )
            sb << "  <div class=\"runs-shared\">= Same ${shared}</div>\n"
        sb << '</section>\n'
    }

    private String runCard(DiffResult diff, RunSnapshot run, String side) {
        final other = side == 'a' ? diff.runB : diff.runA
        final status = (run.status ?: 'UNKNOWN').toUpperCase()
        final failedTasks = side == 'a' ? diff.failedCountA() : diff.failedCountB()
        String pill
        if( isFailed(status) )
            pill = "<span class=\"pill fail status-err\">✕ ${esc(statusLabel(run.status).toLowerCase())}</span>"
        else if( failedTasks > 0 )
            pill = "<span class=\"pill fail status-err\">✕ ${failedTasks} task${failedTasks == 1 ? '' : 's'} failed</span>"
        else if( isSucceeded(status) )
            pill = "<span class=\"pill status-ok\">${esc(statusLabel(run.status).toLowerCase())}</span>"
        else
            pill = "<span class=\"pill status-unknown\">${esc(statusLabel(run.status).toLowerCase())}</span>"

        final processes = run.tasks.collect { TaskInfo t -> t.process }.unique().size()
        final details = new StringBuilder()
        details << "          <div class=\"run-fact\"><dt>Tasks</dt><dd><strong>${run.tasks.size()}</strong> · ${processes} process${processes == 1 ? '' : 'es'}</dd></div>\n"
        String wall = Format.duration(run.durationMillis)
        if( side == 'b' && run.durationMillis != null && other.durationMillis != null )
            wall += ' ' + ratioText(other.durationMillis, run.durationMillis, 'slower', 'faster', true)
        details << "          <div class=\"run-fact\"><dt>Wall time</dt><dd class=\"mono\">${wall}</dd></div>\n"
        final profile = paramValue(diff, '-profile', side)
        if( profile != null ) {
            final otherProfile = paramValue(diff, '-profile', side == 'a' ? 'b' : 'a')
            final val = profile != otherProfile ? "<mark class=\"m${side}\">${esc(profile)}</mark>" : esc(profile)
            details << "          <div class=\"run-fact\"><dt>Profile</dt><dd class=\"mono\">${val}</dd></div>\n"
        }
        details << "          <div class=\"run-fact\"><dt>Started</dt><dd>${esc(Format.datetime(run.timestamp))}</dd></div>\n"
        if( run.pipeline ) {
            final pathLine = run.pipelinePath
                    ? "<div class=\"run-fact-path\">${esc(run.pipelinePath)}</div>"
                    : ''
            final title = run.pipelinePath ? " title=\"${esc(run.pipelinePath)}\"" : ''
            details << "          <div class=\"run-fact\"><dt>Pipeline</dt><dd class=\"mono\"${title}>${esc(run.pipeline)}${pathLine}</dd></div>\n"
        }
        if( run.nextflowVersion )
            details << "          <div class=\"run-fact\"><dt>Nextflow</dt><dd class=\"mono\">${esc(run.nextflowVersion)}</dd></div>\n"
        final session = run.sessionId ? run.sessionId.toString().substring(0, 8) : '????????'
        return """\
    <div class="run-chip run-${side}">
      <div class="run-head">${tag(side)}<span class="run-name">${esc(run.runName ?: run.requestedId)}</span><span class="run-role">${side == 'a' ? 'before' : 'after'}</span>${pill}</div>
      <div class="run-sub mono" title="Session id">${esc(session)}</div>
      <dl class="run-facts">
${details}      </dl>
    </div>
"""
    }

    /** A short "pipeline main.nf, revision abc, Nextflow x" line for facts both runs share. */
    private static String sharedFacts(DiffResult diff) {
        final parts = new ArrayList<String>()
        if( diff.runA.pipeline && diff.runA.pipeline == diff.runB.pipeline )
            parts << "pipeline <span class=\"mono\">${esc(diff.runA.pipeline)}</span>".toString()
        final revA = metaValue(diff, 'Revision', 'a')
        if( revA && revA == metaValue(diff, 'Revision', 'b') )
            parts << "revision <span class=\"mono\">${esc(revA.length() > 10 ? revA.substring(0, 7) : revA)}</span>".toString()
        if( diff.runA.nextflowVersion && diff.runA.nextflowVersion == diff.runB.nextflowVersion )
            parts << "Nextflow <span class=\"mono\">${esc(diff.runA.nextflowVersion)}</span>".toString()
        return parts.join(', ')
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
        boolean failure
    }

    private List<NavItem> navItems(DiffResult diff) {
        final ob = diff.showObvious
        final items = new ArrayList<NavItem>()
        if( diff.hasFailures() )
            items << new NavItem(id: 'failures', label: 'Failures', count: diff.newFailureCount() + diff.resolvedFailureCount(), failure: diff.newFailureCount() > 0)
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
        navLink(sb, '#summary', 'Summary', null, false, true, false)
        changed.each { NavItem n -> navLink(sb, "#${n.id}", n.label, n.count, n.failure, false, false) }
        if( same ) {
            sb << '  <div class="sidenav-title">No differences</div>\n'
            same.each { NavItem n -> navLink(sb, "#${n.id}", n.label, null, false, false, true) }
        }
        sb << '</nav>\n'
    }

    /**
     * A single sidebar nav link. {@code count} is the number of differences
     * the section holds (shown right-aligned; prefixed with ✕ when it includes
     * a new failure).
     */
    private void navLink(StringBuilder sb, String href, String label, Integer count, boolean failure, boolean active, boolean same) {
        final cls = [active ? 'active' : null, same ? 'same' : null].findAll().join(' ')
        sb << "  <a href=\"${href}\"${cls ? " class=\"${cls}\"" : ''}><span class=\"nav-label\">${label}</span>"
        if( count != null && count > 0 )
            sb << "<span class=\"nav-count\" title=\"${count} difference${count == 1 ? '' : 's'}\">${failure ? '✕ ' : ''}${count}</span>"
        sb << '</a>\n'
    }

    /**
     * Bottom-of-page pager for the paginated layout: one section is shown at a
     * time (see the page JS), and these controls step through the visible nav
     * entries in order. Labels are filled in by JS from the adjacent sections.
     */
    private void renderPager(StringBuilder sb) {
        sb << '<div class="pager" id="pager">\n'
        sb << '  <button type="button" class="pager-btn" id="pager-prev" disabled>&#8249; <span class="pager-lbl">Previous</span></button>\n'
        sb << '  <button type="button" class="pager-btn" id="pager-next"><span class="pager-lbl">Next</span> &#8250;</button>\n'
        sb << '</div>\n'
    }

    /** Section heading with an optional count after it. */
    private static String heading(String title, String count) {
        return count ? "  <h2>${title} <span class=\"h-count\">${count}</span></h2>\n" : "  <h2>${title}</h2>\n"
    }

    /** Background explanation for a section, folded behind a small disclosure. */
    private static String why(String html) {
        return "  <details class=\"why\"><summary>About this section</summary><p class=\"mode-note\">${html}</p></details>\n"
    }

    // --------------------------------------------------------------- summary

    private void renderSummary(StringBuilder sb, DiffResult diff) {
        sb << '<section id="summary" class="section is-active">\n'
        sb << '  <h2>Summary</h2>\n'
        final total = diff.tasksChanged + diff.tasksAdded + diff.tasksRemoved
        sb << '  <div class="answer">\n'
        // Lead word ("Different." / "Identical") in heavy weight, the details after it lighter.
        final verdict = verdictSentence(diff)
        final cut = verdict.indexOf('. ')
        final verdictHtml = cut > 0 ? "<strong>${esc(verdict.substring(0, cut + 1))}</strong>${esc(verdict.substring(cut + 1))}" : "<strong>${esc(verdict)}</strong>"
        sb << "    <p class=\"verdict-line\">${verdictHtml}</p>\n"
        if( total > 0 ) {
            final parts = new ArrayList<String>()
            if( diff.tasksChanged ) parts << "${diff.tasksChanged} changed".toString()
            if( diff.tasksRemoved ) parts << "${diff.tasksRemoved} only in ${tag('a')}".toString()
            if( diff.tasksAdded ) parts << "${diff.tasksAdded} only in ${tag('b')}".toString()
            String sub = "${total} task${total == 1 ? '' : 's'} differ: ${parts.join(', ')}"
            if( diff.tasksRecomputed > 0 )
                sub += " · ${diff.tasksRecomputed} of the changed tasks would recompute rather than resume"
            sb << "    <p class=\"verdict-sub\">${sub}</p>\n"
        }
        sb << '  </div>\n'

        final rows = changeRows(diff)
        final changedRows = rows.findAll { ChangeRow r -> r.count > 0 }
        final sameRows = rows.findAll { ChangeRow r -> r.count == 0 }
        if( changedRows ) {
            sb << '  <table class="changes">\n'
            sb << '    <thead><tr><th>Area</th><th>Count</th><th>What changed</th><th></th></tr></thead>\n  <tbody>\n'
            changedRows.each { ChangeRow r ->
                sb << "    <tr><th>${esc(r.label)}</th><td class=\"mono\">${r.failure ? '✕ ' : ''}${r.count}</td>"
                sb << "<td>${r.example ?: ''}</td><td class=\"go\"><a href=\"#${r.id}\">view &rarr;</a></td></tr>\n"
            }
            sb << '  </tbody>\n  </table>\n'
        }
        if( sameRows )
            sb << "  <div class=\"fold-line\">= Identical: ${esc(sameRows.collect { ChangeRow r -> r.label.toLowerCase() }.join(', '))}</div>\n"

        sb << taskGrid(diff)
        sb << '</section>\n'
    }

    /** "Different. 1 new failure, 1 new process, 2 tools changed." */
    private static String verdictSentence(DiffResult diff) {
        if( diff.identical )
            return diff.showObvious
                    ? 'Identical across every inspected layer.'
                    : 'Identical, ignoring fields that always differ between runs.'
        final parts = new ArrayList<String>()
        final nf = diff.newFailureCount()
        if( nf ) parts << plural(nf, 'new failure', 'new failures')
        final rf = diff.resolvedFailureCount()
        if( rf ) parts << plural(rf, 'failure fixed', 'failures fixed')
        final added = diff.processes.count { ProcessDiff p -> p.added } as int
        if( added ) parts << plural(added, 'new process', 'new processes')
        final removed = diff.processes.count { ProcessDiff p -> p.removed } as int
        if( removed ) parts << plural(removed, 'process dropped', 'processes dropped')
        final renamed = diff.processesRenamed()
        if( renamed ) parts << plural(renamed, 'process renamed', 'processes renamed')
        final sw = diff.softwareChangedCount()
        if( sw ) parts << plural(sw, 'tool changed', 'tools changed')
        final pr = diff.params.count { FieldDiff fd -> fd.isHighlighted(diff.showObvious) } as int
        if( pr ) parts << plural(pr, 'parameter changed', 'parameters changed')
        if( parts.isEmpty() ) {
            final total = diff.tasksChanged + diff.tasksAdded + diff.tasksRemoved
            if( total ) parts << plural(total, 'task differs', 'tasks differ')
        }
        if( parts.isEmpty() )
            return 'Different.'
        final shown = parts.size() > 3 ? parts.subList(0, 3) : parts
        return "Different. ${shown.join(', ')}${parts.size() > 3 ? ' and more' : ''}.".toString()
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
        boolean failure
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
                final f = (side == 'b' ? diff.failuresB : diff.failuresA).find { DiffResult.TaskFailure t -> t.process == g.process }
                final what = f ? "<span class=\"mono\">${esc(f.taskKey)}</span>" : "<span class=\"mono\">${esc(g.process)}</span>"
                ex = g.isNew()
                        ? "${what} failed in ${tag('b')}, exit ${esc(g.exit)}. Passed in ${tag('a')}."
                        : "${what} failed in ${tag('a')}, fixed in ${tag('b')}."
                final err = f ? lastErrorLine(diff, f.taskKey) : null
                if( err )
                    ex += " <span class=\"mu\">${esc(err)}</span>"
                if( groups.size() > 1 )
                    ex += " <span class=\"mu\">+${groups.size() - 1} more</span>"
            }
            rows << new ChangeRow(id: 'failures', label: 'Failures', count: groups.size(), example: ex, failure: diff.newFailureCount() > 0)
        }

        final procRows = processRows(diff).findAll { ProcRow r -> r.changed }
        if( true ) {
            final exs = procRows.take(2).collect { ProcRow r -> r.summary(this) }
            String ex = exs.join(' · ')
            if( procRows.size() > 2 ) ex += " <span class=\"mu\">+${procRows.size() - 2} more</span>"
            rows << new ChangeRow(id: 'processes', label: 'Processes', count: procRows.size(), example: ex)
        }

        final regs = diff.regressions.findAll { RegressionDiff r -> r.pctDelta != null }
        if( true ) {
            final slower = regs.findAll { RegressionDiff r -> r.regression }
            final faster = regs.findAll { RegressionDiff r -> !r.regression }
            final exs = new ArrayList<String>()
            if( slower ) {
                final r = slower.first()
                exs << "<span class=\"mono\">${esc(r.taskKey)}</span> ${esc(r.label.toLowerCase())} ${verdictPill(r)}${slower.size() > 1 ? " <span class=\"mu\">+${slower.size() - 1} more slower</span>" : ''}".toString()
            }
            if( faster ) {
                final r = faster.first()
                exs << "<span class=\"mono\">${esc(r.taskKey)}</span> ${esc(r.label.toLowerCase())} ${verdictPill(r)}${faster.size() > 1 ? " <span class=\"mu\">+${faster.size() - 1} more faster</span>" : ''}".toString()
            }
            rows << new ChangeRow(id: 'regressions', label: 'Performance', count: regs.size(), example: exs.join(' · '))
        }

        final cfg = diff.config.findAll { FieldDiff fd -> fd.isHighlighted(ob) }
        rows << new ChangeRow(id: 'config', label: 'Configuration', count: cfg.size(),
                example: cfg ? "<span class=\"mono\">${esc(cfg.first().field)}</span>${cfg.size() > 1 ? " <span class=\"mu\">and ${cfg.size() - 1} more</span>" : ''}".toString() : null)

        final prm = diff.params.findAll { FieldDiff fd -> fd.isHighlighted(ob) }
        rows << new ChangeRow(id: 'params', label: 'Parameters', count: prm.size(),
                example: prm ? "<span class=\"mono\">${esc(prm.first().field)}</span> ${shortVal(prm.first().valueA, 'a')} &rarr; ${shortVal(prm.first().valueB, 'b')}${prm.size() > 1 ? " <span class=\"mu\">and ${prm.size() - 1} more</span>" : ''}".toString() : null)

        final md = diff.metadata.findAll { FieldDiff fd -> fd.isHighlighted(ob) }
        rows << new ChangeRow(id: 'metadata', label: 'Metadata', count: md.size(),
                example: md ? esc(md.collect { FieldDiff fd -> fd.field }.join(', ')) : null)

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
     * One square per task, grouped by process: changed (ink), only in A (blue),
     * only in B (orange), identical (grey); a failed task in B is outlined ✕.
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
        byProc.each { String proc, List<TaskDiff> tds ->
            final sq = new StringBuilder()
            tds.take(MAX).each { TaskDiff td ->
                final failed = td.b != null && isFailed((td.b.status ?: td.b.display.get('status') ?: '').toUpperCase())
                final cls = failed ? 'f' : (td.kind == Kind.CHANGED ? 'c' : (td.kind == Kind.ADDED ? 'b' : (td.kind == Kind.REMOVED ? 'a' : 's')))
                final glyph = failed ? '✕' : (td.kind == Kind.ADDED ? 'B' : (td.kind == Kind.REMOVED ? 'A' : ''))
                sq << "<i class=\"sq ${cls}\" title=\"${esc(td.key)}\">${glyph}</i>"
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
            if( s ) counts << "${s} same".toString()
            body << "      <span class=\"mono\">${esc(proc)}</span><span class=\"sqs\">${sq}</span><span class=\"mono mu\">${counts.join(' · ')}</span>\n"
        }
        return """\
  <div class="card grid-card">
    <div class="card-head"><h3>Tasks by process</h3><span class="mu">one square per task</span></div>
    <div class="task-grid">
${body}    </div>
    <div class="fold-line legend"><span><i class="sq c"></i>changed</span><span><i class="sq a">A</i>only in A</span><span><i class="sq b">B</i>only in B</span><span><i class="sq f">✕</i>failed in B</span><span><i class="sq s"></i>identical</span></div>
  </div>
"""
    }

    // -------------------------------------------------------------- failures

    private void renderWarnings(StringBuilder sb, DiffResult diff) {
        diff.warnings.each { String w ->
            sb << "  <p class=\"warn-note\"><strong>⚠</strong> ${esc(w)}</p>\n"
        }
    }

    private void renderFailures(StringBuilder sb, DiffResult diff) {
        if( !diff.hasFailures() )
            return
        sb << '<section id="failures" class="section">\n'
        final nf = diff.newFailureCount()
        sb << heading('Failures', nf ? "✕ ${nf} new" : null)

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
                    : (g.isResolved() ? "<span class=\"pill removed\">fixed in <strong>B</strong></span>" : '<span class="pill">both</span>')
            // Name the failing tasks themselves where the cache recorded them.
            final tasks = (g.countB > 0 ? diff.failuresB : diff.failuresA)
                    .findAll { DiffResult.TaskFailure t -> t.process == g.process && t.exit == g.exit }
            final names = tasks.take(3).collect { DiffResult.TaskFailure t -> esc(t.taskKey) }.join('<br>')
            final more = tasks.size() > 3 ? "<br><span class=\"mu\">+${tasks.size() - 3} more</span>" : ''
            final err = tasks ? lastErrorLine(diff, tasks.first().taskKey) : null
            final cnt = { int n -> n == 0 ? '<span class="mu">—</span>' : (n == 1 ? '<strong>✕</strong>' : "<strong>✕ ${n}</strong>") }
            sb << "    <tr><th class=\"mono\">${names ?: esc(g.process)}${more}</th>"
            sb << "<td>${cnt(g.countA)}</td><td>${cnt(g.countB)}</td>"
            sb << "<td>${pill}</td>"
            sb << "<td class=\"mono small\">${esc(g.status)} · exit ${esc(g.exit)}${err ? " · <span class=\"mu\">${esc(err)}</span>" : ''}</td></tr>\n"
        }
        sb << '  </tbody>\n  </table>\n'
        sb << why('What failed and why, rolled up by process, status and exit code, read from the run cache (no work directories needed). <strong>new in B</strong> is a failure signature seen only in Run B; <strong>fixed in B</strong> one that was in Run A but is gone in Run B. This summarises the per-task status and exit already shown in Tasks, so it does not by itself affect the identical verdict.')
        sb << '</section>\n'
    }

    // -------------------------------------------------------------- metadata

    private void renderMetadata(StringBuilder sb, DiffResult diff) {
        final ob = diff.showObvious
        final shown = diff.metadata.findAll { FieldDiff fd -> fd.isHighlighted(ob) }
        final always = diff.metadata.findAll { FieldDiff fd -> fd.changed && !fd.isHighlighted(ob) }
        final same = diff.metadata.findAll { FieldDiff fd -> !fd.changed }
        sb << '<section id="metadata" class="section">\n'
        sb << heading('Run metadata', shown ? "${shown.size()} differ" : null)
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
            sb << foldTable("⇄ ${always.size()} always differ between runs: ${esc(always.collect { FieldDiff f -> f.field.toLowerCase() }.join(', '))}", always, true)
        if( same )
            sb << foldTable("= ${same.size()} identical: ${esc(same.collect { FieldDiff f -> f.field.toLowerCase() }.join(', '))}", same, false)
        sb << why('The <em>Nextflow version</em>, <em>build</em> and runtime environment (<em>container engine</em>, <em>Wave</em>, <em>Fusion</em>) rows are read from each run\'s data-lineage store (<code>lineage.enabled=true</code>, Nextflow 25.04+) and appear only when a run recorded one. Without a lineage store, the Nextflow version and build are recovered from the launch directory\'s <code>.nextflow.log*</code> files, which Nextflow keeps for the ten most recent runs only. Per-run <em>plugin</em> versions are not shown: Nextflow does not persist them in the lineage store, the history file, or the task cache, so they cannot be compared.')
        sb << '</section>\n'
    }

    /** A collapsed fold holding a key/A/B table of rows that need no attention. */
    private String foldTable(String summary, List<FieldDiff> rows, boolean changed) {
        final t = new StringBuilder()
        t << "  <details class=\"fold\"><summary>${summary}</summary>\n"
        t << '    <table class="kv">\n'
        t << "      <thead><tr><th>Field</th>${runTh('a')}${runTh('b')}</tr></thead>\n    <tbody>\n"
        rows.each { FieldDiff fd ->
            t << "        <tr class=\"${changed ? 'row-obvious' : ''}\"><th>${esc(fd.field)}${changed ? ' <span class="tag-auto" title="Always differs between runs">auto</span>' : ''}</th><td>${esc(Format.orNa(fd.valueA))}</td><td>${esc(Format.orNa(fd.valueB))}</td></tr>\n"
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
        sb << heading('Parameters &amp; options', diff.params ? "${changed.size()} differ" : null)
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
            sb << "  <details class=\"fold\"><summary>= ${rest.size()} identical: ${esc(rest.collect { FieldDiff f -> f.field }.join(', '))}</summary>\n"
            sb << '    <table class="kv">\n'
            sb << "      <thead><tr><th>Flag</th>${runTh('a')}${runTh('b')}<th>Source</th></tr></thead>\n    <tbody>\n"
            rest.each { FieldDiff fd ->
                sb << "        <tr><th>${esc(fd.field)}</th><td>${esc(Format.orNa(fd.valueA))}</td><td>${esc(Format.orNa(fd.valueB))}</td><td>${sourceCell(fd)}</td></tr>\n"
            }
            sb << '    </tbody>\n    </table>\n  </details>\n'
        }
        sb << why('Pipeline params (<code>--foo</code>) and Nextflow options (<code>-profile</code>, <code>-r</code>) from each run\'s launch command, merged with any <code>-params-file</code> contents. The <em>Source</em> column shows whether a value came from the command line, a params-file, or both (the command line wins on conflict). Params that were <em>not</em> passed at launch &mdash; e.g. defaults, or values set inside <code>nextflow.config</code> or an activated profile &mdash; are resolved config, not launch input, so they appear in the <a href="#config">Configuration</a> layer rather than here.')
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
        sb << heading('Resolved configuration', diff.config ? "${changed.size()} differ" : null)
        final provWarning = diff.configProvenance?.warning()
        if( provWarning ) {
            sb << '  <details class="caveat"><summary><strong>⚠</strong> Rebuilt from the current checkout, not a snapshot from launch time. Differences caused by code changes may be missing.</summary>\n'
            sb << "    <p>${esc(provWarning)}</p>\n  </details>\n"
        }
        if( diff.config.isEmpty() ) {
            if( diff.configNote )
                sb << "  <p class=\"mode-note\">${esc(diff.configNote)}</p>\n"
            sb << '</section>\n'
            return
        }
        // Two views of the resolved config: the changed keys as cards (default),
        // and a full unified diff with unchanged keys as context.
        sb << '  <div class="tabset">\n'
        sb << '    <div class="tabs" role="tablist">\n'
        sb << "      <button type=\"button\" class=\"tab active\" data-tab=\"changed\" role=\"tab\" aria-selected=\"true\">Changes <span class=\"mu mono\">${changed.size()}</span></button>\n"
        sb << '      <button type="button" class="tab" data-tab="full" role="tab" aria-selected="false">Full diff</button>\n'
        sb << '    </div>\n'
        sb << '    <div class="tab-panel is-active" data-tab="changed">\n'
        sb << configChangeCards(diff.config, ob)
        sb << '    </div>\n'
        sb << '    <div class="tab-panel" data-tab="full">\n'
        sb << configDiffPanel(diff.config, false)
        sb << '    </div>\n'
        sb << '  </div>\n'
        if( diff.configNote )
            sb << why(esc(diff.configNote))
        sb << '</section>\n'
    }

    /** Changed config keys as stacked A/B cards, identical keys folded at the end. */
    private String configChangeCards(List<FieldDiff> config, boolean ob) {
        final changed = config.findAll { FieldDiff fd -> fd.isHighlighted(ob) }
        final same = config.findAll { FieldDiff fd -> !fd.isHighlighted(ob) }
        final out = new StringBuilder()
        out << '      <div class="kcards">\n'
        if( changed.isEmpty() )
            out << '        <p class="diff-empty">No configuration differences between the two runs.</p>\n'
        changed.each { FieldDiff fd ->
            final pair = markPair(fd.valueA, fd.valueB)
            out << "        <div class=\"kcard\"><div class=\"kkey mono\">${esc(fd.field)}</div>"
            out << "<div class=\"kval\">${tag('a')}<span class=\"mono\">${pair[0]}</span></div>"
            out << "<div class=\"kval\">${tag('b')}<span class=\"mono\">${pair[1]}</span></div></div>\n"
        }
        if( same ) {
            final names = same.take(6).collect { FieldDiff f -> f.field }.join(', ') + (same.size() > 6 ? ', …' : '')
            out << "        <div class=\"fold-line\">= ${same.size()} key${same.size() == 1 ? '' : 's'} identical: <span class=\"mono\">${esc(names)}</span> · see Full diff</div>\n"
        }
        out << '      </div>\n'
        return out.toString()
    }

    /**
     * Render the resolved config as a unified diff. Each key is emitted as
     * {@code key = value} lines: unchanged keys are context lines, a changed key
     * produces a Run A line then a Run B line, and keys present on only one side
     * produce a lone line for that run. The gutter carries the run letter. When
     * {@code changedOnly} is set, context lines are dropped.
     */
    private String configDiffPanel(List<FieldDiff> config, boolean changedOnly) {
        final body = new StringBuilder()
        config.each { FieldDiff fd ->
            final hasA = fd.valueA != null
            final hasB = fd.valueB != null
            if( fd.changed ) {
                if( hasA ) body << diffLine('A', "${fd.field} = ${fd.valueA}", 'del')
                if( hasB ) body << diffLine('B', "${fd.field} = ${fd.valueB}", 'ins')
            }
            else if( !changedOnly ) {
                // unchanged: both sides equal (use A, falling back to B)
                final v = hasA ? fd.valueA : fd.valueB
                body << diffLine(' ', "${fd.field} = ${v}", 'eq')
            }
        }
        if( body.length() == 0 )
            return '      <p class="diff-empty">No configuration differences between the two runs.</p>\n'
        return """\
      <div class="code-diff unified">
        <div class="code-col"><pre>${body}</pre></div>
      </div>
"""
    }

    private String diffLine(String gutter, String text, String cls) {
        return "<span class=\"cl ${cls}\"><span class=\"gutter\">${esc(gutter)}</span>${esc(text)}</span>"
    }

    // ------------------------------------------------- processes + software

    /** One process, merging its task counts with its software environment. */
    private static class ProcRow {
        ProcessDiff pd
        DiffResult.SoftwareDiff sw

        String getProcess() { pd?.process ?: sw?.process }
        boolean isSoftwareChanged() { sw != null && sw.changed }
        boolean isChanged() { (pd != null && !pd.unchanged) || softwareChanged }

        /** Compact "MARKDUP only in B (3 tasks)" text for the summary. */
        String summary(HtmlReportRenderer r) {
            final name = "<span class=\"mono\">${esc(process)}</span>"
            if( pd?.added ) return "${name} runs only in ${r.tag('b')} (${pd.countB} task${pd.countB == 1 ? '' : 's'})".toString()
            if( pd?.removed ) return "${name} runs only in ${r.tag('a')} (${pd.countA} task${pd.countA == 1 ? '' : 's'})".toString()
            if( pd?.renamed ) return "${name} was <span class=\"mono\">${esc(pd.renamedFrom)}</span>".toString()
            if( softwareChanged ) return "${name} ${softwareShort(sw)}".toString()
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
        return new ArrayList<ProcRow>(rows.values())
    }

    private void renderProcesses(StringBuilder sb, DiffResult diff) {
        final rows = processRows(diff)
        final changed = rows.findAll { ProcRow r -> r.changed }
        final same = rows.findAll { ProcRow r -> !r.changed }
        sb << '<section id="processes" class="section">\n'
        sb << heading('Processes &amp; software', "${changed.size()} differ")
        if( changed ) {
            sb << '  <table class="proc">\n'
            sb << '    <thead><tr><th>Process</th><th>Tasks</th><th>Software</th><th></th></tr></thead>\n  <tbody>\n'
            changed.each { ProcRow r -> sb << procRow(r) }
            sb << '  </tbody>\n  </table>\n'
        }
        else {
            sb << '  <p class="mode-note">No process or software differences.</p>\n'
        }
        if( same ) {
            final names = same.collect { ProcRow r -> r.sw && r.sw.containersA ? "${r.process} (${toolName(r.sw.containersA.first())})" : r.process }
            sb << "  <details class=\"fold\"><summary>= ${same.size()} identical: ${esc(names.join(', '))}</summary>\n"
            sb << '    <table class="proc">\n'
            sb << '      <thead><tr><th>Process</th><th>Tasks</th><th>Software</th><th></th></tr></thead>\n    <tbody>\n'
            same.each { ProcRow r -> sb << procRow(r) }
            sb << '    </tbody>\n    </table>\n  </details>\n'
        }
        final renamed = diff.processes.findAll { ProcessDiff pd -> pd.renamed }
        if( renamed ) {
            sb << '  <ul class="mode-note">\n'
            renamed.each { ProcessDiff pd ->
                sb << "    <li><code>${esc(pd.renamedFrom)}</code> &rarr; <code>${esc(pd.process)}</code>: ${esc(pd.renameEvidence.join('; '))}</li>\n"
            }
            sb << '  </ul>\n'
        }
        sb << why('Task counts per process, and the container image and Conda package spec each process ran with, read from the run cache. A software change means the tools (and their versions) differed between the two runs. Renamed processes are inferred from what each process ran, not from its name alone; their tasks are matched across the rename in every other section. Hover a tool name for the full image.')
        sb << '</section>\n'
    }

    private String procRow(ProcRow r) {
        final pd = r.pd
        String tasks = '<span class="mu">—</span>'
        String pill = '<span class="pill unchanged">= same</span>'
        String rowCls = ''
        if( pd != null ) {
            tasks = pd.countA == pd.countB ? "${pd.countA} &rarr; ${pd.countB}".toString()
                    : "${pd.countA == 0 ? '<span class="mu">0</span>' : pd.countA.toString()} &rarr; <strong>${pd.countB}</strong>".toString()
            if( pd.added ) { pill = '<span class="pill added"><strong>B</strong> only</span>'; rowCls = 'row-added' }
            else if( pd.removed ) { pill = '<span class="pill removed"><strong>A</strong> only</span>'; rowCls = 'row-removed' }
            else if( pd.renamed ) { pill = '<span class="pill renamed">renamed</span>'; rowCls = 'row-changed' }
            else if( pd.changed ) { pill = '<span class="pill changed">~ tasks</span>'; rowCls = 'row-changed' }
        }
        if( r.softwareChanged && (pd == null || pd.unchanged || pd.changed) ) {
            pill = pd?.changed ? '<span class="pill changed">~ tasks, software</span>' : '<span class="pill changed">~ software</span>'
            rowCls = 'row-changed'
        }
        final was = pd?.renamed ? "<span class=\"rename-from\" title=\"${esc(pd.renameEvidence.join('; '))}\">was ${esc(pd.renamedFrom)}</span>" : ''
        return "    <tr class=\"${rowCls}\"><th class=\"mono\">${esc(r.process)}${was}</th><td class=\"mono\">${tasks}</td><td class=\"mono small\">${softwareCell(r.sw)}</td><td>${pill}</td></tr>\n"
    }

    /** Short tool name for a container image: "quay.io/biocontainers/fastqc:0.12.1--hdfd78af_0" → "fastqc 0.12.1". */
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
            if( v && Character.isDigit(v.charAt(0)) && v.length() < 20 )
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

    private static String softwareShort(DiffResult.SoftwareDiff sw) {
        if( sw == null )
            return ''
        if( sw.containerChanged )
            return "${shortVal(toolList(sw.containersA) ?: null, 'a')} &rarr; ${shortVal(toolList(sw.containersB) ?: null, 'b')}".toString()
        return "${shortVal(sw.condaA.join(', ') ?: null, 'a')} &rarr; ${shortVal(sw.condaB.join(', ') ?: null, 'b')}".toString()
    }

    /** Software cell: tool names (full image on hover); A → B in run colours when it changed. */
    private static String softwareCell(DiffResult.SoftwareDiff sw) {
        if( sw == null )
            return '<span class="mu">—</span>'
        final parts = new ArrayList<String>()
        if( sw.containersA || sw.containersB ) {
            if( !sw.containerChanged )
                parts << "<span title=\"${esc(sw.containersA.join(', '))}\">${esc(toolList(sw.containersA))}</span>".toString()
            else {
                final a = sw.containersA ? "<mark class=\"ma\" title=\"${esc(sw.containersA.join(', '))}\">${esc(toolList(sw.containersA))}</mark>" : '<span class="mu">—</span>'
                final b = sw.containersB ? "<mark class=\"mb\" title=\"${esc(sw.containersB.join(', '))}\">${esc(toolList(sw.containersB))}</mark>" : '<span class="mu">—</span>'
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
        sb << heading('Performance', diff.regressions ? "${slower} slower · ${faster} faster" : null)
        if( diff.regressions.isEmpty() ) {
            sb << "  <p class=\"mode-note\">No task metric (realtime, peak RSS, peak VMEM) changed by &ge; ${esc(thr)}% between the runs.</p>\n"
            sb << '</section>\n'
            return
        }
        // One dumbbell plot per metric (they have different units), then the
        // exact values as a folded table.
        final byMetric = new LinkedHashMap<String, List<RegressionDiff>>()
        diff.regressions.each { RegressionDiff r ->
            List<RegressionDiff> l = byMetric.get(r.metric)
            if( l == null ) { l = new ArrayList<RegressionDiff>(); byMetric.put(r.metric, l) }
            l.add(r)
        }
        byMetric.each { String metric, List<RegressionDiff> rows -> sb << regressionPlot(rows) }
        sb << '  <details class="fold"><summary>Values table</summary>\n'
        sb << '  <table class="proc">\n'
        sb << "    <thead><tr><th>Task</th><th>Metric</th>${runTh('a')}${runTh('b')}<th>Change</th><th>Same work</th></tr></thead>\n  <tbody>\n"
        diff.regressions.each { RegressionDiff r ->
            sb << "    <tr><th class=\"mono\">${esc(r.taskKey)}</th>"
            sb << "<td>${esc(r.label)}</td>"
            sb << "<td class=\"mono\">${esc(Format.orNa(r.displayA))}</td>"
            sb << "<td class=\"mono\">${esc(Format.orNa(r.displayB))}</td>"
            sb << "<td>${verdictPill(r)} <span class=\"mu mono small\">${esc(Format.signedPct(r.pctDelta))}</span></td>"
            sb << "<td>${r.sameHash ? '✓' : ''}</td></tr>\n"
        }
        sb << '  </tbody>\n  </table>\n  </details>\n'
        sb << why("Task metrics that changed by &ge; ${esc(thr)}% between the runs. Each row is an arrow from ${tag('a')} to ${tag('b')} on a shared log scale; the label sits next to B with the fold change. <em>Same work</em> marks tasks whose cache hash is identical, so the cost change is environmental rather than a different computation.")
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

    /** "▲ 2.4× slower" verdict pill for a regression row. */
    private static String verdictPill(RegressionDiff r) {
        final worse = r.regression
        final time = isTimeMetric(r.metric)
        final word = worse ? (time ? 'slower' : 'heavier') : (time ? 'faster' : 'lighter')
        final f = foldText(r.valueA, r.valueB) ?: Format.signedPct(r.pctDelta)
        final text = f == 'new' || f == 'gone' ? "${word}, from ${worse ? 'zero' : 'non-zero'}" : "${f} ${word}"
        return "<span class=\"vp ${worse ? 'slow' : 'fast'}\"><i>${worse ? '▲' : '▼'}</i>${esc(text)}</span>".toString()
    }

    /** "17.3s → 23.8s ▲ 1.4× slower"-style suffix used in the run cards. */
    private static String ratioText(Long a, Long b, String up, String down, boolean pill) {
        final f = foldText(a, b)
        if( f == null || a == b )
            return ''
        final worse = b > a
        if( !pill )
            return "${f} ${worse ? up : down}".toString()
        return "<span class=\"vp ${worse ? 'slow' : 'fast'} small\"><i>${worse ? '▲' : '▼'}</i>${esc(f)} ${worse ? up : down}</span>".toString()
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
     * whichever side B lands, and carries the verdict: the B value, a ▲/▼ icon
     * and the fold change in words, coloured slower (red) or faster (teal).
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
        svg << '      <defs><marker id="rp-ah" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" markerUnits="userSpaceOnUse" orient="auto"><path class="rp-ahp" d="M0 0L10 5L0 10z"/></marker></defs>\n'
        // Gridlines at 1-2-5 steps across the domain.
        niceTicks(lgLo, lgHi).each { double v ->
            final x = fmt(scale(Math.round(v) as Long) as double)
            svg << "      <line class=\"rp-grid\" x1=\"${x}\" y1=\"${RP_TOP - 8}\" x2=\"${x}\" y2=\"${h - 4}\"/>"
            svg << "<text class=\"rp-tick\" x=\"${x}\" y=\"14\" text-anchor=\"middle\">${esc(time ? Format.duration(Math.round(v) as Long) : Format.bytes(Math.round(v) as Long))}</text>\n"
        }
        int y = RP_TOP
        byProc.each { String proc, List<RegressionDiff> l ->
            y += 14
            svg << "      <text class=\"rp-grp\" x=\"0\" y=\"${y}\">${esc(proc)}</text>\n"
            y += RP_GROUP_H - 14
            l.each { RegressionDiff r ->
                y += RP_ROW_H / 2 as int
                final xa = scale(r.valueA) as double
                final xb = scale(r.valueB) as double
                final d = xb >= xa ? 1 : -1
                final rowLabel = rowName(r)
                final title = "${r.taskKey} — ${r.label}: ${Format.orNa(r.displayA)} → ${Format.orNa(r.displayB)} (${Format.signedPct(r.pctDelta)})${r.sameHash ? ', same work' : ''}".toString()
                svg << "      <g class=\"rp-row ${r.regression ? 'worse' : 'better'}\"><title>${esc(title)}</title>"
                svg << "<text class=\"rp-lbl\" x=\"16\" y=\"${y + 4}\">${esc(rowLabel)}</text>"
                if( r.sameHash )
                    svg << "<text class=\"rp-same\" x=\"${RP_LABEL_W - 8}\" y=\"${y + 4}\" text-anchor=\"end\">= same work</text>"
                if( Math.abs(xb - xa) > 12 )
                    svg << "<line class=\"rp-stick\" x1=\"${fmt(xa)}\" y1=\"${y}\" x2=\"${fmt(xb - d * 9)}\" y2=\"${y}\" marker-end=\"url(#rp-ah)\"/>"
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

    private static String pillLabel(RegressionDiff r) {
        final time = isTimeMetric(r.metric)
        final word = r.regression ? (time ? 'slower' : 'heavier') : (time ? 'faster' : 'lighter')
        final f = foldText(r.valueA, r.valueB)
        return (f == null || f == 'new' || f == 'gone') ? "${word}, from zero".toString() : "${f} ${word}".toString()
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
        // No nav entry without data, so no section either (it would only show on mobile).
        if( !diff.hasEfficiency() )
            return
        sb << '<section id="efficiency" class="section">\n'
        sb << '  <h2>Resource efficiency</h2>\n'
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
        sb << why('Peak measured CPU / memory versus what each process <em>requested</em>, read from the run cache. <strong>over-provisioned</strong> = used under 50% of the reservation (wasted allocation); <strong>tight</strong> = used 90%+ of it (risk of OOM kills or CPU throttling). Informational only &mdash; this never affects the identical verdict.')
        sb << '</section>\n'
    }

    /** Efficiency class pill: tight (solid, a risk), over-provisioned (outlined), right-sized (dashed). */
    private static String effPill(String cls) {
        if( cls == null )
            return '<span class="mono">—</span>'
        if( cls == 'tight' )
            return '<span class="pill fail">⚠ tight</span>'
        if( cls == 'over' )
            return '<span class="pill changed">over-provisioned</span>'
        return '<span class="pill unchanged">right-sized</span>'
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
        final nFiles = changed.sum(0) { DiffResult.OutputDiff od -> od.files.count { it.kind != Kind.UNCHANGED } } as int
        sb << "<section id=\"${id}\" class=\"section\">\n"
        sb << heading(title, changed ? "${plural(nFiles, 'file differs', 'files differ')} in ${plural(changed.size(), 'task', 'tasks')}" : null)
        if( changed.isEmpty() ) {
            sb << "  <p class=\"mode-note\">No ${noun}-file differences were detected across the compared tasks.</p>\n"
            if( note ) sb << why(esc(note))
            sb << '</section>\n'
            return
        }
        changed.eachWithIndex { DiffResult.OutputDiff od, int i ->
            final files = od.files.findAll { it.kind != Kind.UNCHANGED }
            final same = od.files.size() - files.size()
            // Collapsed, the header still says what's inside.
            final counts = new ArrayList<String>()
            final c = files.count { it.kind == Kind.CHANGED } as int
            final a = files.count { it.kind == Kind.REMOVED } as int
            final b = files.count { it.kind == Kind.ADDED } as int
            if( c ) counts << "${c} changed".toString()
            if( a ) counts << "${a} A only".toString()
            if( b ) counts << "${b} B only".toString()
            if( same ) counts << "${same} same".toString()
            final preview = files.take(2).collect { DiffResult.OutputFileDiff f -> f.path }.join(', ') + (files.size() > 2 ? ', …' : '')
            sb << "  <div class=\"task changed${i == 0 ? ' open' : ''}\">\n"
            sb << '    <div class="task-hdr" onclick="toggleTask(this)">\n'
            sb << "      <span class=\"task-key mono\">${esc(od.taskKey)}</span>\n"
            sb << "      <span class=\"task-sum\">${plural(od.files.size(), 'file', 'files')} · ${counts.join(' · ')} <span class=\"mono\">${esc(preview)}</span></span>\n"
            sb << '      <span class="chev">▸</span>\n'
            sb << '    </div>\n'
            sb << '    <div class="task-body">\n'
            sb << fileTable(files)
            files.findAll { it.kind == Kind.CHANGED && it.hasLineDiff() }.each { DiffResult.OutputFileDiff f ->
                sb << fileDiffHead(f)
                sb << logDiffPre(f.ops)
            }
            sb << '    </div>\n  </div>\n'
        }
        if( note ) sb << why(esc(note))
        sb << '</section>\n'
    }

    /** File rows: path, kind pill, size A → B (and hash when the size is equal). */
    private String fileTable(List<DiffResult.OutputFileDiff> files) {
        final t = new StringBuilder()
        t << "      <table class=\"kv files\"><thead><tr><th>File</th><th></th>${runTh('a')}${runTh('b')}</tr></thead><tbody>\n"
        files.each { DiffResult.OutputFileDiff f ->
            final pill = f.kind == Kind.ADDED ? '<span class="pill added"><strong>B</strong> only</span>'
                    : (f.kind == Kind.REMOVED ? '<span class="pill removed"><strong>A</strong> only</span>'
                    : (f.hasLineDiff() ? "<span class=\"pill changed\">~ ${f.linesRemoved() + f.linesAdded()} lines</span>" : '<span class="pill changed">~ content</span>'))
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
        s << "</div>\n"
        return s.toString()
    }

    // ----------------------------------------------------------- published

    /**
     * Published-outputs section: a run-level comparison of the two
     * {@code publishDir}/{@code outdir} trees. Unlike {@link #renderOutputs},
     * published files are not grouped per task (they are not reliably
     * attributable to one), so every changed file is listed in a single table.
     */
    private void renderPublished(StringBuilder sb, DiffResult diff) {
        if( !diff.diffPublished )
            return
        final pd = diff.published
        final changed = pd == null ? [] as List<DiffResult.OutputFileDiff> : pd.files.findAll { DiffResult.OutputFileDiff f -> f.kind != Kind.UNCHANGED }
        sb << '<section id="published" class="section">\n'
        sb << heading('Published outputs', changed ? plural(changed.size(), 'file differs', 'files differ') : null)
        if( changed.isEmpty() ) {
            sb << '  <p class="mode-note">No published-output differences were detected between the two directories.</p>\n'
            if( diff.publishedNote ) sb << why(esc(diff.publishedNote))
            sb << '</section>\n'
            return
        }
        sb << '  <div class="task changed open">\n'
        sb << '    <div class="task-body">\n'
        sb << fileTable(changed)
        changed.findAll { it.kind == Kind.CHANGED && it.hasLineDiff() }.each { DiffResult.OutputFileDiff f ->
            sb << fileDiffHead(f)
            sb << logDiffPre(f.ops)
        }
        sb << '    </div>\n  </div>\n'
        if( diff.publishedNote ) sb << why(esc(diff.publishedNote))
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
        final changed = diff.logs.findAll { DiffResult.LogDiff ld -> ld.hasChanges() }
        sb << '<section id="logs" class="section">\n'
        sb << heading('Task logs', changed ? "${changed.size()} differ" : null)
        if( changed.isEmpty() ) {
            sb << '  <p class="mode-note">No task log differences were detected across the compared tasks.</p>\n'
            if( diff.logsNote ) sb << why(esc(diff.logsNote))
            sb << '</section>\n'
            return
        }
        // Failures first; their error lines are shown without opening anything.
        final ordered = changed.findAll { DiffResult.LogDiff ld -> ld.failure } + changed.findAll { DiffResult.LogDiff ld -> !ld.failure }
        ordered.each { DiffResult.LogDiff ld ->
            final failedSide = DiffResult.failedExit(ld.exitB) ? 'b' : (DiffResult.failedExit(ld.exitA) ? 'a' : null)
            sb << "  <div class=\"task ${ld.failure ? 'failure' : 'changed'}\">\n"
            sb << '    <div class="task-hdr" onclick="toggleTask(this)">\n'
            if( ld.failure )
                sb << '      <span class="pill fail">✕</span>\n'
            sb << "      <span class=\"task-key mono\">${esc(ld.taskKey)}</span>\n"
            final bits = new ArrayList<String>()
            if( failedSide ) bits << "failed in ${tag(failedSide)}".toString()
            if( ld.exitChanged ) bits << "exit ${esc(ld.exitA ?: Format.NA)} &rarr; ${esc(ld.exitB ?: Format.NA)}".toString()
            if( ld.statusChanged ) bits << "status ${esc(ld.statusA ?: Format.NA)} &rarr; ${esc(ld.statusB ?: Format.NA)}".toString()
            bits << ld.changedLogs().collect { DiffResult.LogFileDiff f -> f.name }.join(', ')
            sb << "      <span class=\"task-sum\">${bits.findAll().join(' · ')}</span>\n"
            sb << '      <span class="chev">▸</span>\n'
            sb << '    </div>\n'
            if( failedSide ) {
                final lines = errorLines(ld, 3)
                if( lines ) {
                    sb << '    <div class="err-preview"><pre>'
                    lines.each { String l -> sb << "<span class=\"cl ${failedSide == 'b' ? 'ins' : 'del'}\"><span class=\"gutter\">${failedSide.toUpperCase()}</span>${esc(l)}</span>" }
                    sb << '</pre></div>\n'
                }
            }
            sb << '    <div class="task-body">\n'
            ld.changedLogs().each { DiffResult.LogFileDiff f ->
                final label = f.kind == Kind.ADDED ? '<span class="pill added"><strong>B</strong> only</span>'
                        : (f.kind == Kind.REMOVED ? '<span class="pill removed"><strong>A</strong> only</span>' : '<span class="pill changed">~ changed</span>')
                sb << "      <div class=\"log-file\"><span class=\"mono\">${esc(f.name)}</span> ${label}"
                if( f.truncated )
                    sb << ' <span class="tag-auto" title="Tailed to the line cap">tailed</span>'
                sb << "</div>\n"
                sb << logDiffPre(f.ops)
            }
            sb << '    </div>\n  </div>\n'
        }
        if( diff.logsNote ) sb << why(esc(diff.logsNote))
        sb << '</section>\n'
    }

    /** Render diff ops as a single unified pane: Run A lines (blue) and Run B lines (orange), lettered in the gutter. */
    private String logDiffPre(List<LineDiff.Op> ops) {
        final body = new StringBuilder()
        ops.each { LineDiff.Op op ->
            final cls = op.type == LineDiff.Type.INSERT ? 'ins'
                    : (op.type == LineDiff.Type.DELETE ? 'del' : 'eq')
            final g = op.type == LineDiff.Type.INSERT ? 'B' : (op.type == LineDiff.Type.DELETE ? 'A' : ' ')
            body << "<span class=\"cl ${cls}\"><span class=\"gutter\">${g}</span>${esc(op.text)}</span>"
        }
        return "      <div class=\"code-diff unified\"><div class=\"code-col wide\"><pre>${body}</pre></div></div>\n"
    }

    // ----------------------------------------------------------------- dag

    private void renderDag(StringBuilder sb, DiffResult diff) {
        if( !diff.diffDag )
            return
        final changed = diff.dag.findAll { DiffResult.DagEdgeDiff d -> d.isAdded() || d.isRemoved() }
        sb << '<section id="dag" class="section">\n'
        sb << heading('Process wiring', changed ? plural(changed.size(), 'edge differs', 'edges differ') : null)
        if( changed.isEmpty() ) {
            sb << '  <p class="mode-note">No process&rarr;process wiring differences were detected.</p>\n'
            if( diff.dagNote ) sb << why(esc(diff.dagNote))
            sb << '</section>\n'
            return
        }
        // Three views of the same wiring: the union DAG with run-only edges
        // marked in place (Changes), plus each run's own graph.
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
        sb << "  <details class=\"fold\"><summary>Edge list (${changed.size()} changed)</summary>\n"
        sb << '  <table class="proc">\n'
        sb << '    <thead><tr><th>Producer</th><th>Consumer</th><th></th></tr></thead>\n  <tbody>\n'
        changed.each { DiffResult.DagEdgeDiff d ->
            final pill = d.isAdded() ? '<span class="pill added"><strong>B</strong> only</span>' : '<span class="pill removed"><strong>A</strong> only</span>'
            sb << "    <tr><th class=\"mono\">${esc(d.from())}</th>"
            sb << "<td class=\"mono\">${esc(d.to())}</td>"
            sb << "<td>${pill}</td></tr>\n"
        }
        sb << '  </tbody>\n  </table>\n  </details>\n'
        if( diff.dagNote ) sb << why(esc(diff.dagNote))
        sb << '</section>\n'
    }

    /**
     * Project the union DAG down to a single run's own wiring: keep the edges
     * that existed in that run ({@code a} → unchanged + removed; {@code b} →
     * unchanged + added) and re-tag them all as {@link Kind#UNCHANGED} so the
     * per-run view renders neutrally — it shows the topology as it was, not a
     * diff against the other run.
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

    // Geometry for the DAG node-link diagram (user-space SVG units).
    private static final int DAG_NODE_W = 148
    private static final int DAG_NODE_H = 32
    private static final int DAG_COL_W  = 210
    private static final int DAG_ROW_H  = 64
    private static final int DAG_MARGIN = 22

    /**
     * Render the union DAG (edges present in either run) as a self-contained,
     * inline SVG node-link diagram. Edges and nodes that exist in only one run
     * take that run's colour and are labelled on the graph: Run B only is solid
     * orange, Run A only is dashed blue, so line style also tells them apart.
     * Layout is a lightweight longest-path layering (columns = topological
     * depth), computed here so the SVG needs no JS or external libs.
     *
     * <p>When {@code diffLegend} is false the legend is omitted — used by the
     * per-run views, which render every edge neutrally.
     */
    private String dagSvg(List<DiffResult.DagEdgeDiff> edges, boolean diffLegend = true) {
        // Collect nodes in first-seen order and build the combined adjacency.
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

        // Longest-path layering (Kahn): layer[v] = max(layer[pred]+1). Any node
        // left unresolved by a stray cycle simply keeps layer 0 and is still drawn.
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

        // Bucket nodes by layer (first-seen order preserved) and assign coords.
        final byLayer = new LinkedHashMap<Integer, List<String>>()
        nodes.each { String n ->
            final l = layer.get(n)
            List<String> col = byLayer.get(l)
            if( col == null ) { col = new ArrayList<String>(); byLayer.put(l, col) }
            col.add(n)
        }
        final maxLayer = layer.values().max()
        final pos = new HashMap<String, int[]>()
        int maxRows = 0
        byLayer.each { Integer l, List<String> ns ->
            maxRows = Math.max(maxRows, ns.size())
            ns.eachWithIndex { String n, Integer r ->
                final x = DAG_MARGIN + l * DAG_COL_W
                final y = DAG_MARGIN + r * DAG_ROW_H
                pos.put(n, [x, y] as int[])
            }
        }
        final w = DAG_MARGIN + maxLayer * DAG_COL_W + DAG_NODE_W + DAG_MARGIN
        final h = DAG_MARGIN * 2 + Math.max(0, maxRows - 1) * DAG_ROW_H + DAG_NODE_H

        final svg = new StringBuilder()
        svg << "  <div class=\"dag-graph\">\n"
        svg << "    <svg class=\"dag-svg\" viewBox=\"0 0 ${w} ${h}\" width=\"${w}\" height=\"${h}\" role=\"img\" aria-label=\"Process wiring diagram\">\n"
        svg << '      <defs>\n'
        svg << '        <marker id="dag-arr-eq" markerWidth="9" markerHeight="9" refX="7" refY="3" orient="auto" markerUnits="userSpaceOnUse"><path class="dag-ah eq" d="M0,0 L7,3 L0,6 Z"/></marker>\n'
        svg << '        <marker id="dag-arr-add" markerWidth="9" markerHeight="9" refX="7" refY="3" orient="auto" markerUnits="userSpaceOnUse"><path class="dag-ah add" d="M0,0 L7,3 L0,6 Z"/></marker>\n'
        svg << '        <marker id="dag-arr-rem" markerWidth="9" markerHeight="9" refX="7" refY="3" orient="auto" markerUnits="userSpaceOnUse"><path class="dag-ah rem" d="M0,0 L7,3 L0,6 Z"/></marker>\n'
        svg << '      </defs>\n'

        // Edges first, so nodes paint on top.
        final int dx = (int)(DAG_COL_W * 0.4d)
        edges.each { DiffResult.DagEdgeDiff d ->
            final pf = pos.get(d.from())
            final pt = pos.get(d.to())
            if( pf == null || pt == null )
                return
            final cls = d.isAdded() ? 'add' : (d.isRemoved() ? 'rem' : 'eq')
            final x1 = pf[0] + DAG_NODE_W
            final y1 = pf[1] + (DAG_NODE_H / 2 as int)
            final x2 = pt[0]
            final y2 = pt[1] + (DAG_NODE_H / 2 as int)
            svg << "      <path class=\"dag-edge ${cls}\" d=\"M${x1},${y1} C${x1 + dx},${y1} ${x2 - dx},${y2} ${x2},${y2}\" marker-end=\"url(#dag-arr-${cls})\"/>\n"
        }

        // Nodes.
        nodes.each { String n ->
            final p = pos.get(n)
            final status = (inA.contains(n) && inB.contains(n)) ? 'eq' : (inB.contains(n) ? 'add' : 'rem')
            final label = n.length() > 20 ? n.substring(0, 19) + '…' : n
            final cx = p[0] + (DAG_NODE_W / 2 as int)
            final cy = p[1] + (DAG_NODE_H / 2 as int) + 4
            svg << "      <g class=\"dag-node ${status}\">"
            svg << "<title>${esc(n)}</title>"
            svg << "<rect x=\"${p[0]}\" y=\"${p[1]}\" width=\"${DAG_NODE_W}\" height=\"${DAG_NODE_H}\" rx=\"7\"/>"
            svg << "<text x=\"${cx}\" y=\"${cy}\" text-anchor=\"middle\">${esc(label)}</text></g>\n"
            if( diffLegend && status != 'eq' )
                svg << "      <text class=\"dag-elbl ${status}\" x=\"${cx}\" y=\"${p[1] - 6}\" text-anchor=\"middle\">${status == 'add' ? 'B only' : 'A only'}</text>\n"
        }
        svg << '    </svg>\n'
        if( diffLegend ) {
            svg << '    <div class="dag-legend">\n'
            svg << '      <span class="lg"><span class="ln eq"></span>Both runs</span>\n'
            svg << "      <span class=\"lg\"><span class=\"ln rem\"></span>${tag('a')} only (dashed)</span>\n"
            svg << "      <span class=\"lg\"><span class=\"ln add\"></span>${tag('b')} only</span>\n"
            svg << '    </div>\n'
        }
        svg << '  </div>\n'
        return svg.toString()
    }

    // ----------------------------------------------------------------- tasks

    private void renderTasks(StringBuilder sb, DiffResult diff) {
        final total = diff.tasksChanged + diff.tasksAdded + diff.tasksRemoved
        sb << '<section id="tasks" class="section">\n'
        sb << '  <div class="tasks-head">\n'
        sb << "    <h2>Tasks${total ? " <span class=\"h-count\">${total} differ</span>" : ''}</h2>\n"
        sb << '    <div class="filters">\n'
        sb << '      <label><input type="checkbox" id="hide-unchanged" checked> Hide unchanged</label>\n'
        sb << '    </div>\n'
        sb << '  </div>\n'
        if( !diff.showObvious )
            sb << why('Showing meaningful differences only. Fields that always change between runs — run name, session id, work dir, timing and resource usage — are shown for context but not flagged. Re-run with <code>--verbose</code> to diff them too.')

        diff.tasks.each { TaskDiff td ->
            renderTaskCard(sb, td, diff.showObvious)
        }
        sb << '</section>\n'
    }

    private static String kindPill(Kind kind) {
        switch( kind ) {
            case Kind.CHANGED: return '<span class="pill changed">~ changed</span>'
            case Kind.ADDED: return '<span class="pill added"><strong>B</strong> only</span>'
            case Kind.REMOVED: return '<span class="pill removed"><strong>A</strong> only</span>'
            default: return '<span class="pill unchanged">= same</span>'
        }
    }

    private void renderTaskCard(StringBuilder sb, TaskDiff td, boolean showObvious) {
        final kind = td.kind.name().toLowerCase()
        final unchangedAttr = td.kind == Kind.UNCHANGED ? ' data-unchanged="1"' : ''
        sb << "  <div class=\"task ${kind}\"${unchangedAttr}>\n"
        sb << '    <div class="task-hdr" onclick="toggleTask(this)">\n'
        sb << "      ${kindPill(td.kind)}\n"
        sb << "      <span class=\"task-key mono\">${esc(td.key)}</span>\n"
        if( td.kind == Kind.CHANGED ) {
            // Name what changed, so the card need not be opened to find out.
            final chips = td.fieldDiffs.findAll { FieldDiff fd -> fd.isHighlighted(showObvious) }
                    .collect { FieldDiff fd -> "<span class=\"chip\">${esc(fd.field)}</span>".toString() }
            final rt = timeChip(td)
            if( rt ) chips << rt
            if( chips ) sb << "      <span class=\"chips\">${chips.join('')}</span>\n"
        }
        sb << "      <span class=\"task-proc\">${esc(td.process())}</span>\n"
        sb << '      <span class="chev">▸</span>\n'
        sb << '    </div>\n'
        sb << '    <div class="task-body">\n'

        if( td.kind == Kind.ADDED || td.kind == Kind.REMOVED ) {
            renderSoloTask(sb, td)
        }
        else {
            renderChangedTask(sb, td, showObvious)
        }

        sb << '    </div>\n  </div>\n'
    }

    /** A "▲ 2.2× slower" chip when the task's realtime moved by at least 25%. */
    private static String timeChip(TaskDiff td) {
        final a = td.a?.numeric('realtime')
        final b = td.b?.numeric('realtime')
        if( a == null || b == null || a <= 0 || b <= 0 )
            return null
        final r = Math.max(a, b) / (double) Math.min(a, b)
        if( r < 1.25d )
            return null
        return "<span class=\"vp ${b > a ? 'slow' : 'fast'} small\"><i>${b > a ? '▲' : '▼'}</i>${esc(foldText(a, b))} ${b > a ? 'slower' : 'faster'}</span>".toString()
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
        // resource comparison bars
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
                metrics << metricBars(rawField, da ?: 0.0d, db ?: 0.0d, fa, fb)
                metrics << '        </div>\n'
            }
        }
        if( metrics.length() )
            sb << '      <div class="metrics">\n' << metrics << '      </div>\n'

        // Changed fields only; identical, always-differing and unrecorded
        // fields are folded into one line underneath.
        final shown = td.fieldDiffs.findAll { FieldDiff fd -> fd.isHighlighted(showObvious) }
        final always = td.fieldDiffs.findAll { FieldDiff fd -> fd.changed && !fd.isHighlighted(showObvious) }
        final blank = td.fieldDiffs.findAll { FieldDiff fd -> !fd.changed && !fd.valueA }
        final same = td.fieldDiffs.findAll { FieldDiff fd -> !fd.changed && fd.valueA }
        if( shown ) {
            sb << "      <table class=\"kv diff-table\"><thead><tr><th>Field</th>${runTh('a')}${runTh('b')}</tr></thead><tbody>\n"
            shown.each { FieldDiff fd ->
                if( fd.field == 'script' || fd.field == 'container' )
                    renderTextDiffRow(sb, fd)
                else
                    sb << diffRow(fd)
            }
            sb << '      </tbody></table>\n'
        }
        final folded = new ArrayList<FieldDiff>()
        folded.addAll(same); folded.addAll(always)
        if( folded ) {
            final bits = new ArrayList<String>()
            if( same ) bits << "= ${same.size()} identical: ${esc(same.collect { FieldDiff f -> f.field }.join(', '))}".toString()
            if( always ) bits << "⇄ ${always.size()} always differ: ${esc(always.collect { FieldDiff f -> f.field }.join(', '))}".toString()
            if( blank ) bits << "${blank.size()} not recorded".toString()
            sb << "      <details class=\"fold\"><summary>${bits.join(' · ')}</summary>\n"
            sb << "      <table class=\"kv diff-table\"><thead><tr><th>Field</th>${runTh('a')}${runTh('b')}</tr></thead><tbody>\n"
            folded.each { FieldDiff fd -> sb << fieldRow(fd, showObvious) }
            sb << '      </tbody></table>\n      </details>\n'
        }
    }

    /** Render a line-level diff for multi-line fields (script, container). */
    private void renderTextDiffRow(StringBuilder sb, FieldDiff fd) {
        sb << "        <tr class=\"row-changed\"><th>${esc(fd.field)}</th><td colspan=\"2\">\n"
        sb << textDiffPanes(fd.valueA ?: '', fd.valueB ?: '')
        sb << '        </td></tr>\n'
    }

    /**
     * A short unified diff of two texts: shared lines as context, Run A lines in
     * blue and Run B lines in orange with the run letter in the gutter.
     */
    private String textDiffPanes(String a, String b) {
        final linesA = a.split('\n', -1) as List<String>
        final linesB = b.split('\n', -1) as List<String>
        final ops = LineDiff.diff(linesA, linesB)
        final changed = ops.count { LineDiff.Op op -> op.type != LineDiff.Type.EQUAL } as int
        return "          <div class=\"code-diff-head mu\">${changed} line${changed == 1 ? '' : 's'} differ</div>\n" + logDiffPre(ops)
    }

    // ------------------------------------------------------------ bars / svg

    private String metricBars(String id, double a, double b, String fa, String fb) {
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
        sb << "  Generated by <strong>nf-diff</strong> · ${esc(diff.generatedAt.toString())}\n"
        sb << '  <div class="foot-sub">Compares run history and cache produced by <strong>Nextflow</strong>.</div>\n'
        sb << '  <div class="foot-sub"><a href="https://github.com/mribeirodantas/nf-diff" target="_blank" rel="noopener noreferrer">github.com/mribeirodantas/nf-diff</a></div>\n'
        sb << '</footer>\n'
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Render a key/value comparison row. Rows are only highlighted as changed
     * when the change is meaningful for the current view. An "obvious" field
     * that differs is shown with a muted marker (unless verbose), so the reader
     * sees the values differ without it being flagged as a real change.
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
        // snap the prefix back to just after a separator
        while( p > 0 && !isSep(a.charAt(p - 1)) ) p--
        int s = 0
        while( s < n - p && a.charAt(a.length() - 1 - s) == b.charAt(b.length() - 1 - s) ) s++
        // snap the suffix forward to start at a separator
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
        out << "<mark class=\"${cls}\">${esc(mid ?: v)}</mark>"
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
     * Delegates to {@link RunSnapshot#statusLabel(String)} so the header pill
     * and the metadata table share one definition.
     */
    private static String statusLabel(String raw) {
        return RunSnapshot.statusLabel(raw)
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

    // The nf-diff wordmark (animated SVG, outlined paths so it needs no web
    // font) and favicon are bundled resources, inlined so the report stays a
    // single self-contained file. Returns null if the resource is missing.
    private static String resourceText(String name) {
        return HtmlReportRenderer.getResourceAsStream(name)?.getText('UTF-8')?.trim()
    }

    // Inline SVG in HTML needs no namespace declaration; dropping it keeps
    // the report free of any http(s) URL that is not a user-followed link.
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

    // Stroke icons for the theme toggle (inherit currentColor). It shows the
    // theme it switches to: a sun in dark mode, a moon in light.
    private static final String ICON_SUN = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/></svg>'
    private static final String ICON_MENU = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M4 6h16M4 12h16M4 18h16"/></svg>'
    private static final String ICON_MOON = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z"/></svg>'

    private static final String CSS = '''
:root{
  /* "Phosphor" (dark). Each run owns one hue: Run A blue, Run B orange. The
     pair stays distinct under protan, deutan and tritan vision, so red/green
     never carries meaning in the report (it stays in the logo only).
     Everything else is ink: severity is shown by weight, not hue. */
  --bg:#0b0e11; --bg2:#12161b; --panel:#12161b; --panel2:#1a1f26;
  --txt:#dfe5ec; --muted:#8b95a5; --line:#252c36; --line2:#38414d;
  --a:#6ab0f5; --a2:#11233a; --a-ink:#9ccbff;
  --b:#ff9452; --b2:#33190c; --b-ink:#ffb685;
  --slow:#ff8a80; --slow-bg:#3a1512; --fast:#5fd4dc; --fast-bg:#0c2a2d;
  --brand:var(--txt);
  --shadow:rgba(0,0,0,.35);
  --radius:8px;
  /* Mona Sans and Monaspace Argon (GitHub, SIL OFL), loaded from Google Fonts
     and jsDelivr (see FONT_LINKS). Offline, the system stacks take over. */
  --sans:"Mona Sans","Mona Sans VF",ui-sans-serif,system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Helvetica,Arial,sans-serif;
  --mono:"Monaspace Argon","Monaspace Argon Var",ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;
}
html[data-theme="light"]{
  /* "Unified" (light): white ground, cool greys; run inks pass 4.5:1. */
  --bg:#ffffff; --bg2:#f6f7f9; --panel:#ffffff; --panel2:#f6f7f9;
  --txt:#0e1116; --muted:#586070; --line:#e1e4ea; --line2:#cdd2db;
  --a:#0f6cbd; --a2:#e7f0fa; --a-ink:#0b5394;
  --b:#c2410c; --b2:#fcede5; --b-ink:#a3360a;
  --slow:#b42318; --slow-bg:#fdecea; --fast:#0b6e79; --fast-bg:#e2f3f4;
  --shadow:rgba(14,17,22,.08);
}
*{box-sizing:border-box}
body{margin:0;font-family:var(--sans);font-size:15px;
  background:var(--bg);color:var(--txt);line-height:1.55;
  transition:background-color .2s ease,color .2s ease}
h1,h2,h3{font-stretch:87.5%;letter-spacing:-.015em}
a{color:var(--txt);text-decoration:underline;text-decoration-color:var(--line2);text-underline-offset:2px}
a:hover{text-decoration-color:var(--txt)}
.mono{font-family:var(--mono)}
.mu{color:var(--muted)}
.small{font-size:12.5px}
strong{font-weight:700}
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
/* top bar */
.topbar{position:sticky;top:0;z-index:30;display:flex;align-items:center;gap:18px;height:56px;padding:0 20px;
  background:var(--bg);border-bottom:1px solid var(--line)}
.brand{display:flex;align-items:center;font-weight:700}
.brand .nfdl{display:block;height:26px;width:auto}
.runkey{display:flex;align-items:center;gap:6px;font-size:13.5px;min-width:0}
.runkey .mono{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.runkey .arrow{color:var(--muted);margin:0 2px}
.verdict{margin-left:auto;display:inline-flex;align-items:center;height:26px;padding:0 10px;border-radius:5px;
  font:500 12.5px var(--mono);white-space:nowrap;border:1px solid var(--txt);color:var(--txt)}
.verdict.same{border-style:dashed;border-color:var(--line2);color:var(--muted)}
.theme-toggle{display:inline-grid;place-items:center;flex:none;width:36px;height:36px;border-radius:6px;cursor:pointer;line-height:1;
  background:var(--panel);border:1px solid var(--line);color:var(--txt)}
.theme-toggle:hover,.menu-toggle:hover{border-color:var(--txt)}
.menu-toggle{display:none;place-items:center;flex:none;width:36px;height:36px;border-radius:6px;cursor:pointer;
  background:var(--panel);border:1px solid var(--line);color:var(--txt)}
.theme-toggle svg{display:block}
.theme-toggle .ti-light{display:none}
html[data-theme="light"] .theme-toggle .ti-dark{display:none}
html[data-theme="light"] .theme-toggle .ti-light{display:inline}
/* run cards */
.hero{max-width:1340px;margin:0 auto;padding:22px 24px 8px}
.runs{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));border:1px solid var(--line);border-radius:10px;overflow:hidden;background:var(--panel)}
.run-chip{padding:14px 20px 16px;min-width:0}
.run-chip.run-a{border-top:4px solid var(--a)}
.run-chip.run-b{border-top:4px solid var(--b);border-left:1px solid var(--line)}
.run-head{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.run-name{font:700 16px var(--mono);overflow-wrap:anywhere}
.run-role{font-size:11px;font-weight:600;letter-spacing:.06em;text-transform:uppercase;color:var(--muted)}
.run-head .pill{margin-left:auto}
.run-sub{color:var(--muted);font-size:12px;margin-top:2px}
.run-facts{display:grid;grid-template-columns:auto 1fr;gap:3px 16px;margin:10px 0 0}
.run-fact{display:contents}
.run-fact dt{color:var(--muted);font-size:13px}
.run-fact dd{margin:0;font-size:13.5px;color:var(--txt);min-width:0;overflow-wrap:anywhere}
.run-fact-path{color:var(--muted);font-size:11.5px;word-break:break-all;margin-top:2px;font-weight:400}
.runs-shared{color:var(--muted);font-size:13px;padding:8px 2px 0}
/* layout + nav */
.layout{display:flex;align-items:flex-start;max-width:1340px;margin:0 auto;gap:0}
.sidenav{position:sticky;top:56px;align-self:flex-start;flex:0 0 220px;display:flex;flex-direction:column;gap:1px;
  padding:22px 14px;max-height:calc(100vh - 56px);overflow-y:auto;border-right:1px solid var(--line)}
.sidenav-title{color:var(--muted);font-size:11px;font-weight:600;letter-spacing:.06em;text-transform:uppercase;padding:16px 12px 6px}
.sidenav a{display:flex;align-items:center;justify-content:space-between;gap:8px;
  color:var(--txt);text-decoration:none;padding:7px 12px;border-radius:6px;font-weight:500;font-size:14px;border-left:3px solid transparent}
.sidenav a:hover{background:var(--panel2)}
.sidenav a.active{background:var(--panel2);border-left-color:var(--txt);font-weight:700}
.sidenav a.same{color:var(--muted);font-weight:400;padding-top:4px;padding-bottom:4px;font-size:13px}
.sidenav a .nav-count{flex:none;font:500 12.5px var(--mono);color:var(--muted)}
.wrap{flex:1;min-width:0;padding:24px 28px}
/* Paginated sections: one page visible at a time. */
.section{margin:6px 0 30px;display:none}
.section.is-active{display:block}
.pager{display:flex;justify-content:space-between;gap:12px;margin:40px 0 8px;padding-top:20px;border-top:1px solid var(--line)}
.pager-btn{display:inline-flex;align-items:center;gap:6px;cursor:pointer;font:500 14px var(--sans);
  color:var(--txt);background:var(--panel);border:1px solid var(--line);border-radius:6px;padding:0 16px;height:40px}
.pager-btn:hover:not(:disabled){border-color:var(--txt)}
.pager-btn:disabled{opacity:.4;cursor:default}
.pager-btn#pager-next{margin-left:auto}
.section h2{font-size:26px;font-weight:800;line-height:1.15;margin:0 0 16px;display:flex;align-items:baseline;gap:12px;flex-wrap:wrap}
.h-count{font:500 14px var(--mono);color:var(--muted);letter-spacing:0}
/* summary */
.answer{margin:0 0 18px}
.verdict-line{margin:0;font-weight:600;font-size:20px;line-height:1.35;letter-spacing:-.005em;max-width:60ch}
.verdict-line strong{font-weight:800}
.verdict-sub{margin:6px 0 0;color:var(--muted);font-size:14px}
table.changes th{width:150px}
table.changes td.go{width:80px;text-align:right;white-space:nowrap}
.fold-line{color:var(--muted);font-size:13px;padding:9px 14px;background:var(--bg2);border:1px solid var(--line);border-radius:var(--radius);margin-top:10px}
.card{background:var(--panel);border:1px solid var(--line);border-radius:var(--radius)}
.card-head{display:flex;align-items:baseline;gap:12px;padding:12px 16px;border-bottom:1px solid var(--line);font-size:13px}
.card-head h3{margin:0;font-size:17px;font-weight:800}
.card-head .mu{margin-left:auto}
.grid-card{margin-top:18px;overflow:hidden}
.task-grid{display:grid;grid-template-columns:minmax(110px,auto) 1fr auto;gap:10px 18px;align-items:center;padding:14px 16px;font-size:13px}
.sqs{display:flex;flex-wrap:wrap;gap:4px}
.sq{display:inline-flex;align-items:center;justify-content:center;width:18px;height:18px;border-radius:3px;
  font:700 10px/1 var(--mono);font-style:normal;color:var(--bg)}
.sq.c{background:var(--txt)} .sq.s{background:var(--line)}
.sq.a{background:var(--a)} .sq.b{background:var(--b)}
.sq.f{background:var(--panel);border:2px solid var(--txt);color:var(--txt);font-size:11px}
.grid-card .fold-line{margin:0;border:0;border-top:1px solid var(--line);border-radius:0;display:flex;flex-wrap:wrap;gap:18px}
.grid-card .fold-line span{display:inline-flex;align-items:center;gap:6px}
/* pills: severity by weight, run ownership by hue */
.pill{display:inline-flex;align-items:center;gap:4px;white-space:nowrap;height:22px;padding:0 8px;border-radius:5px;
  font:500 12px var(--mono);border:1px solid var(--line2);color:var(--txt);background:var(--panel)}
.pill.changed,.pill.renamed{border-color:var(--txt)}
.pill.added{border-color:var(--b);color:var(--b-ink);background:var(--b2)}
.pill.removed{border-color:var(--a);color:var(--a-ink);background:var(--a2)}
.pill.unchanged{border-style:dashed;color:var(--muted)}
.pill.fail{background:var(--txt);border-color:var(--txt);color:var(--bg)}
.pill.status-ok{color:var(--muted)}
.pill.status-unknown{border-style:dashed;color:var(--muted)}
.chip{display:inline-flex;align-items:center;height:20px;padding:0 7px;border-radius:4px;font:500 11.5px var(--mono);
  border:1px solid var(--line2);color:var(--muted)}
.chips{display:flex;flex-wrap:wrap;gap:5px;min-width:0}
/* slower / faster verdict */
.vp{display:inline-flex;align-items:center;gap:5px;height:22px;padding:0 9px 0 3px;border-radius:11px;font:700 12px var(--mono);white-space:nowrap;vertical-align:middle}
.vp i{display:inline-flex;align-items:center;justify-content:center;width:16px;height:16px;border-radius:50%;font-style:normal;font-size:8px;color:#fff}
.vp.slow{background:var(--slow-bg);color:var(--slow)} .vp.slow i{background:var(--slow)}
.vp.fast{background:var(--fast-bg);color:var(--fast)} .vp.fast i{background:var(--fast)}
html:not([data-theme="light"]) .vp i{color:var(--bg)}
.vp.small{height:20px;font-size:11.5px}
/* folds and notes */
details.fold{margin-top:10px;border:1px solid var(--line);border-radius:var(--radius);background:var(--bg2)}
details.fold>summary{cursor:pointer;list-style:none;padding:9px 14px;color:var(--muted);font-size:13px}
details.fold>summary::-webkit-details-marker{display:none}
details.fold>summary::after{content:" ▸";color:var(--muted)}
details.fold[open]>summary::after{content:" ▾"}
details.fold>table{border:0;border-top:1px solid var(--line);border-radius:0 0 var(--radius) var(--radius)}
details.why{margin-top:14px}
details.why>summary{cursor:pointer;color:var(--muted);font-size:13px;list-style:none;display:inline-flex;align-items:center;gap:6px}
details.why>summary::-webkit-details-marker{display:none}
details.why>summary::before{content:"?";display:inline-grid;place-items:center;width:16px;height:16px;border-radius:50%;border:1px solid var(--line2);font:600 10px var(--sans)}
details.why .mode-note{margin-top:8px}
details.caveat{margin:0 0 14px;border:1px solid var(--line2);border-radius:var(--radius);padding:10px 14px;font-size:13.5px}
details.caveat>summary{cursor:pointer;list-style:none}
details.caveat>summary::-webkit-details-marker{display:none}
details.caveat>summary::after{content:" details ▸";color:var(--muted);white-space:nowrap}
details.caveat[open]>summary::after{content:" ▾"}
details.caveat p{margin:8px 0 0;color:var(--muted)}
.mode-note{color:var(--muted);font-size:14px;margin:0 0 14px;line-height:1.6;max-width:80ch}
.mode-note code{font-family:var(--mono);background:var(--bg2);border:1px solid var(--line);border-radius:4px;padding:1px 6px;font-size:12.5px}
.warn-note{font-size:14px;margin:0 0 14px;line-height:1.6;border:1px solid var(--line2);border-radius:var(--radius);padding:10px 14px}
/* tables */
table{width:100%;border-collapse:separate;border-spacing:0;background:var(--panel);border:1px solid var(--line);border-radius:var(--radius);overflow:hidden}
th,td{text-align:left;padding:9px 14px;border-bottom:1px solid var(--line);vertical-align:top;font-size:14px;overflow-wrap:anywhere}
thead th{color:var(--muted);font-size:11.5px;font-weight:600;letter-spacing:.05em;text-transform:uppercase;background:var(--panel2)}
thead th.run-th{text-transform:none;letter-spacing:0;font-size:12.5px}
thead th .rn{font-family:var(--mono);color:var(--txt);font-weight:500}
thead th.narrow{width:56px}
td>.cell-label{display:none}
tbody tr:last-child th,tbody tr:last-child td{border-bottom:none}
table.kv th{width:200px;font-weight:600;font-family:var(--mono);font-size:13px}
td.mono,th.mono,td.val{font-size:13px;font-family:var(--mono)}
.row-obvious th{color:var(--muted)}
.tag-auto{display:inline-block;margin-left:6px;padding:1px 6px;border-radius:4px;font:500 11px var(--mono);color:var(--muted);border:1px solid var(--line);vertical-align:middle}
.src{font:500 12.5px var(--mono);color:var(--muted)} .src strong{color:var(--txt)}
.src-na{color:var(--muted)}
.rename-from{display:block;color:var(--muted);font-size:12px;font-weight:400}
/* config change cards */
.kcards{border:1px solid var(--line);border-radius:var(--radius);background:var(--panel);overflow:hidden}
.kcard{padding:12px 16px;border-bottom:1px solid var(--line);display:flex;flex-direction:column;gap:6px}
.kkey{font-weight:700;font-size:13px}
.kval{display:flex;gap:8px;align-items:flex-start;font-size:12.5px;overflow-wrap:anywhere}
.kcards .fold-line{margin:0;border:0;border-radius:0}
.tabset{margin-bottom:16px}
.tabs{display:flex;gap:22px;margin-bottom:12px;border-bottom:1px solid var(--line)}
.tab{cursor:pointer;font:600 14px var(--sans);color:var(--muted);background:none;border:none;display:inline-flex;align-items:center;gap:6px;
  padding:9px 0;border-bottom:2px solid transparent;margin-bottom:-1px}
.tab:hover{color:var(--txt)}
.tab.active{color:var(--txt);border-bottom-color:var(--txt)}
.tab-panel{display:none}
.tab-panel.is-active{display:block}
.tab-panel .dag-graph{margin-bottom:0}
/* performance dumbbell */
.rp-plot{overflow-x:auto;border:1px solid var(--line);border-radius:var(--radius);background:var(--panel);margin-bottom:14px}
.rp-title{padding:10px 16px 0;font-size:13px;font-weight:600;color:var(--muted)}
.rp-svg{display:block;max-width:100%;height:auto;padding:4px 16px 10px}
.rp-grid{stroke:var(--line);stroke-width:1}
.rp-tick{fill:var(--muted);font:500 11px var(--mono)}
.rp-grp{fill:var(--txt);font:700 12.5px var(--mono)}
.rp-lbl{fill:var(--txt);font:500 12px var(--mono)}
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
.dag-graph{overflow-x:auto;border:1px solid var(--line);border-radius:var(--radius);background:var(--panel);padding:16px;margin-bottom:16px}
.dag-svg{display:block;max-width:100%;height:auto}
.dag-node rect{fill:var(--panel);stroke:var(--line2);stroke-width:1.5}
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
/* tasks */
.tasks-head{display:flex;align-items:center;justify-content:space-between;gap:16px;margin-bottom:6px}
.tasks-head h2{margin-bottom:0}
.filters label{color:var(--muted);font-size:14px;cursor:pointer;user-select:none}
.task{border:1px solid var(--line);border-radius:var(--radius);margin:8px 0;overflow:hidden;background:var(--panel)}
.task-hdr{display:flex;align-items:center;gap:12px;padding:10px 14px;cursor:pointer;user-select:none}
.task-hdr:hover{background:var(--panel2)}
.task-key{font-family:var(--mono);font-size:13.5px;font-weight:700}
.task-sum{color:var(--muted);font-size:12.5px;min-width:0}
.task-proc{color:var(--muted);font-family:var(--mono);font-size:12.5px;margin-left:auto}
.task-sum+.chev,.chips+.chev{margin-left:auto}
.chev{transition:transform .15s ease;color:var(--muted)}
.task.open .chev{transform:rotate(90deg)}
.task-body{display:none;padding:10px 14px 16px;border-top:1px solid var(--line)}
.task.open .task-body{display:block}
.err-preview{border-top:1px solid var(--line)}
.err-preview pre{margin:0;font:12.5px/1.6 var(--mono)}
.err-preview .cl{font-weight:700}
.solo-note{color:var(--muted)}
.metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(260px,1fr));gap:14px;margin:4px 0 16px}
.metric-label{color:var(--muted);font-size:11.5px;font-weight:600;letter-spacing:.05em;text-transform:uppercase;margin-bottom:6px}
.bars{display:flex;flex-direction:column;gap:6px}
.bar-row{display:flex;align-items:center;gap:8px}
.bar-track{flex:1;height:10px;background:var(--bg2);border-radius:3px;overflow:hidden}
.bar-fill{height:100%;border-radius:3px}
.bar-fill.a{background:var(--a)}
.bar-fill.b{background:var(--b)}
.bar-val{min-width:80px;text-align:right;font-size:12px;color:var(--txt);font-family:var(--mono)}
/* text diffs: Run A lines blue, Run B lines orange, lettered in the gutter */
.code-diff-head{font-size:12px;margin-bottom:4px}
.code-diff{margin-top:6px}
.code-col{background:var(--bg2);border:1px solid var(--line);border-radius:6px;overflow:hidden}
.code-col pre{margin:0;padding:4px 0;overflow:auto;font-family:var(--mono);font-size:12.5px}
.cl{display:block;padding:1px 12px 1px 0;white-space:pre-wrap;word-break:break-word}
.cl .gutter{display:inline-block;width:2.2em;text-align:center;color:var(--muted);user-select:none}
.cl.del{background:var(--a2);color:var(--a-ink)}
.cl.ins{background:var(--b2);color:var(--b-ink)}
.cl.del .gutter,.cl.ins .gutter{font-weight:700;color:inherit}
.cl.eq{color:var(--muted)}
.diff-empty{color:var(--muted);font-size:13px;padding:12px}
.log-file{margin:12px 0 4px;font-size:13px;display:flex;gap:8px;align-items:center;flex-wrap:wrap}
.foot{text-align:center;color:var(--muted);padding:30px;border-top:1px solid var(--line);font-size:13px}
.foot-sub{margin-top:6px;font-size:12.5px;color:var(--muted)}
.foot-sub strong{color:var(--txt)}
.foot-sub a{color:var(--muted)}
/* Long unbroken values (paths, commands, hashes) wrap instead of widening the layout. */
.task-key,.task-proc,.mode-note code,.run-facts>*{overflow-wrap:anywhere;min-width:0}
/* Phones and narrow windows. Kept last so it overrides the base rules above. */
@media (max-width:820px){
  .topbar{gap:10px;padding:0 12px}
  .runkey{display:none}
  .layout{flex-direction:column;align-items:stretch}
  .menu-toggle{display:inline-grid}
  /* The sidebar becomes a dropdown under the top bar, opened by the menu button. */
  .sidenav{display:none;position:fixed;top:56px;left:0;right:0;z-index:25;max-height:calc(100vh - 56px);overflow-y:auto;
    padding:10px 12px 14px;border-right:none;border-bottom:1px solid var(--line);background:var(--bg);box-shadow:0 12px 24px var(--shadow)}
  html.nav-open .sidenav{display:flex}
  .sidenav a{padding:10px 12px}
  /* Every section is shown, one after another; the menu jumps between them. */
  .section,.section.is-active{display:block;scroll-margin-top:68px;margin-bottom:40px}
  .pager{display:none}
  .wrap{margin:0;padding:16px}
  .hero{padding:16px 16px 4px}
  .runs{grid-template-columns:minmax(0,1fr)}
  .run-chip.run-b{border-left:none;border-top:4px solid var(--b)}
  /* Tables become one card per row: the row's name on top, then one
     "label  value" line per column (labels are copied from the header by JS). */
  table,thead,tbody,tr,th,td{display:block;width:auto}
  table thead{display:none}
  tbody tr{padding:10px 14px;border-bottom:1px solid var(--line)}
  tbody tr:last-child{border-bottom:none}
  th,td,table.kv th{width:auto;padding:0;border-bottom:none;font-size:13px;overflow-wrap:break-word}
  tbody th{margin-bottom:4px}
  td{padding:2px 0}
  td.has-label{display:grid;grid-template-columns:minmax(84px,32%) minmax(0,1fr);gap:10px;align-items:baseline}
  td>.cell-label{display:block;color:var(--muted);font:500 12px var(--sans);overflow-wrap:break-word}
  td>.cell-label .rt{top:0}
  td>.cell-val{min-width:0;overflow-wrap:anywhere}
  table.changes td.go{text-align:left;width:auto}
  .tasks-head{flex-wrap:wrap}
  .task-hdr{flex-wrap:wrap;gap:6px 10px;padding:10px 12px}
  .task-proc{margin-left:0;flex-basis:100%}
  .task-body{padding:8px 10px 14px}
  .task-grid{grid-template-columns:1fr}
}
'''

    private static final String JS = '''
function toggleTask(hdr){ hdr.parentElement.classList.toggle('open'); }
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
// theme toggle (initial theme already applied by the inline <head> script)
(function(){
  var root = document.documentElement, KEY = 'nf-diff-theme';
  var btn = document.getElementById('theme-toggle');
  if(!btn) return;
  btn.addEventListener('click', function(){
    var next = root.getAttribute('data-theme') === 'light' ? 'dark' : 'light';
    root.setAttribute('data-theme', next);
    try{ localStorage.setItem(KEY, next); }catch(e){}
  });
})();
(function(){
  var cb = document.getElementById('hide-unchanged');
  function apply(){
    var hide = cb.checked;
    document.querySelectorAll('.task[data-unchanged="1"]').forEach(function(el){
      el.style.display = hide ? 'none' : '';
    });
  }
  if(cb){ cb.addEventListener('change', apply); apply(); }

  // Pagination: one section shown at a time, driven by the vertical nav.
  var links = Array.prototype.slice.call(document.querySelectorAll('.sidenav a'));
  var ids = links.map(function(a){ return a.getAttribute('href').slice(1); });
  var prev = document.getElementById('pager-prev');
  // On narrow screens every section is shown and the nav scrolls to it.
  var narrow = window.matchMedia ? matchMedia('(max-width:820px)') : { matches: false };
  var root = document.documentElement;
  var menu = document.getElementById('menu-toggle');
  function setMenu(open){
    root.classList.toggle('nav-open', open);
    if(menu) menu.setAttribute('aria-expanded', open ? 'true' : 'false');
  }
  if(menu) menu.addEventListener('click', function(){ setMenu(!root.classList.contains('nav-open')); });
  document.addEventListener('keydown', function(e){ if(e.key === 'Escape') setMenu(false); });
  document.addEventListener('click', function(e){
    if(root.classList.contains('nav-open') && !e.target.closest('.sidenav') && !e.target.closest('#menu-toggle')) setMenu(false);
  });
  var next = document.getElementById('pager-next');
  function labelFor(id){
    var a = links[ids.indexOf(id)];
    var l = a ? a.querySelector('.nav-label') : null;
    return l ? l.textContent.trim() : '';
  }
  function show(id, push, jump){
    var idx = ids.indexOf(id);
    if(idx < 0){ idx = 0; id = ids[0]; }
    ids.forEach(function(sid){
      var sec = document.getElementById(sid);
      if(sec) sec.classList.toggle('is-active', sid === id);
    });
    links.forEach(function(a,i){ a.classList.toggle('active', i === idx); });
    if(prev){
      prev.disabled = idx === 0;
      var pl = prev.querySelector('.pager-lbl');
      if(pl) pl.textContent = idx > 0 ? labelFor(ids[idx-1]) : 'Previous';
    }
    if(next){
      next.disabled = idx === ids.length - 1;
      var nl = next.querySelector('.pager-lbl');
      if(nl) nl.textContent = idx < ids.length - 1 ? labelFor(ids[idx+1]) : 'Next';
    }
    if(push && ('history' in window)){
      try{ history.replaceState(null, '', '#' + id); }catch(e){ location.hash = id; }
    }
    if(narrow.matches){
      setMenu(false);
      var target = document.getElementById(id);
      if(jump && target) target.scrollIntoView({ block: 'start' });
    } else {
      window.scrollTo(0, 0);
    }
  }
  links.forEach(function(a){
    a.addEventListener('click', function(e){ e.preventDefault(); show(a.getAttribute('href').slice(1), true, true); });
  });
  // In-page links (e.g. the summary's "view" links) switch section too.
  document.querySelectorAll('main a[href^="#"]').forEach(function(a){
    a.addEventListener('click', function(e){
      var id = a.getAttribute('href').slice(1);
      if(ids.indexOf(id) >= 0){ e.preventDefault(); show(id, true, true); }
    });
  });
  if(prev) prev.addEventListener('click', function(){
    var i = ids.indexOf(currentId()); if(i > 0) show(ids[i-1], true);
  });
  if(next) next.addEventListener('click', function(){
    var i = ids.indexOf(currentId()); if(i < ids.length - 1) show(ids[i+1], true);
  });
  function currentId(){
    var active = document.querySelector('.sidenav a.active');
    return active ? active.getAttribute('href').slice(1) : ids[0];
  }
  window.addEventListener('hashchange', function(){ show(location.hash.slice(1), false, true); });
  var initial = (location.hash && ids.indexOf(location.hash.slice(1)) >= 0) ? location.hash.slice(1) : null;
  show(initial || ids[0], false, !!initial);
  // Narrow screens: keep the menu's highlight on the section being read.
  var ticking = false;
  window.addEventListener('scroll', function(){
    if(!narrow.matches || ticking) return;
    ticking = true;
    requestAnimationFrame(function(){
      ticking = false;
      var cur = 0;
      ids.forEach(function(sid, i){
        var sec = document.getElementById(sid);
        if(sec && sec.getBoundingClientRect().top <= 90) cur = i;
      });
      links.forEach(function(l, i){ l.classList.toggle('active', i === cur); });
    });
  }, { passive: true });
  // Moving between narrow and wide layouts: return to the top of the current page.
  if(narrow.addEventListener) narrow.addEventListener('change', function(){ setMenu(false); show(currentId(), false, narrow.matches); });
})();
// Generic tabsets: switch panels within a .tabset by matching data-tab values.
// Used by the DAG section (Changes / Run A / Run B) and the resolved-config
// section (Changes / Full diff).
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
'''
}
