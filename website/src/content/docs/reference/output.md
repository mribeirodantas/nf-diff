---
title: Report formats
description: What the HTML, JSON and Markdown reports from nf-diff contain.
---

`nf-diff` writes one report for each comparison. Select the format with `--format`. To get more than one format from the same comparison, add `--output-html`, `--output-json` or `--output-md`:

```bash
nextflow plugin nf-diff:diff --last --format=md --output=report.md --output-html=report.html
```

| Format | Flag | Use it for |
| --- | --- | --- |
| HTML | `--format=html` (default) | Reading in a browser, or sending to a colleague |
| JSON | `--format=json` | Scripts and pipeline assertions |
| Markdown | `--format=md` | PR comments |

The terminal also shows a short summary. See [Quickstart](../../getting-started/quickstart/#read-the-terminal-summary).

## HTML report

The HTML report is one self-contained file. It has inline CSS, JavaScript and SVG. Open it in a browser, or attach it to an email.

See a full example in the [Gallery](../../gallery/).

### Layout

- A sticky sidebar jumps between the report sections.
- The sidebar shows how many differences each section has. Sections with no differences are at the bottom.
- The summary starts with a verdict, the two run cards, a task grid and a "what changed" table.
- Rows that did not change are folded away.
- On a phone, the sidebar becomes a menu and tables become stacked cards.

### Diffs and charts

- Text diffs highlight the changed words. You can show them unified or split.
- The performance section starts with an A → B arrow plot for each metric. Each arrow shows the fold change, for example "2.4× slower".
- The process-wiring section shows a before and after view for each run, and a diagram of the changed edges.

### Colours and status

- Run A is always blue. Run B is always orange. People with the common forms of colour blindness can tell these two colours apart.
- Each mention of a run has its letter badge. The meaning never depends on colour alone.
- A green ✓ and a red ✕ appear only next to the words "succeeded" and "failed".
- Comparisons always read A → B.
- Run statuses use the Nextflow and Seqera words, `SUCCEEDED` and `FAILED`, not the `OK` and `ERR` tokens from the history file.

### Themes and fonts

- There is a light theme ("Unified") and a dark theme ("Phosphor"), with a toggle.
- The design uses flat surfaces with hairline borders.
- Text uses Mona Sans. Data uses Monaspace Argon.
- The fonts are the only network requests. Mona Sans comes from Google Fonts. Monaspace Argon comes from jsDelivr.
- If you are offline, or those hosts are blocked, the report uses system fonts. Nothing else changes.

## JSON report

`--format=json` writes the same comparison as structured JSON. It contains:

- The six core layers.
- The performance-regressions layer.
- The resource-efficiency layer.
- The recompute count.
- With `--diff-versions`, a `reportedVersions` object with run-level
  `completeA`, `completeB`, `warningsA`, `warningsB` and per-process/tool
  `entries`. Each entry has `versionsA`, `versionsB`, per-process completeness
  flags and a `status` of `changed`, `unchanged` or `incomplete`.

Without version comparison, `diffVersions` is `false` and `reportedVersions`
is `null`. `summary.reportedVersionsChanged` counts confirmed differences.

Use it to diff in scripts, or to make assertions in a pipeline. To pipe it to another tool, use `--output=-`:

```bash
nextflow plugin nf-diff:diff --last --format=json --output=- | jq .summary
```

## Markdown report

`--format=md` writes a Markdown report. Use it for PR comments.

```bash
nextflow plugin nf-diff:diff --last --format=md --output=diff.md
```

The [GitHub Action](../../ci/overview/) uses this format by default.

### Software changelog

For a focused report to copy into a changelog, run:

```bash
nextflow plugin nf-diff:diff old_run new_run --format=md --section=software --output=software-changes.md
```

The report compares tool versions reported in each task's `versions.yml`,
then separately shows recorded container and Conda changes. It does not infer
tool versions from image tags. Multiple reported versions of a tool are retained.
A process seen in only one run is not necessarily added to or removed from the
pipeline, and a missing value does not prove a tool was not used.

Alternatively, supply a merged versions YAML for either run using
`--versions-a=<file>` and `--versions-b=<file>`. A merged file maps process
names to tool names and versions, for example:

```bash
nextflow plugin nf-diff:diff old_run new_run --format=md --section=software \
  --versions-a=old-versions.yml --versions-b=new-versions.yml --output=-
```

```yaml
WORKFLOW:FASTQC:
  fastqc: "0.12.1"
```

An explicit file replaces task-level discovery for that run. Missing,
unreadable or invalid version data is marked incomplete in the report; a
comparison only covers tasks and versions observed in these runs. Task-level
discovery needs local work directories, or a complete archive containing the
files. Lightweight archives do not include task outputs.

Use `--diff-versions` to include reported versions in a full HTML, Markdown or
JSON report. Confirmed differences in reported values count toward
`--fail-on-change`; incomplete data is warned about but does not by itself
cause failure. An `incomplete` assessment means missing observations prevent a
conclusive comparison. The report never treats an unreported tool as proof it
was not installed. Report destinations cannot overwrite a versions file used
by the comparison, including automatically discovered task files.

A reported value counts as changed when it is absent from the other run and
that run's version data for the process is complete. A confirmed change can
still fail CI when an unrelated process has incomplete data. Conversely,
missing data alone never establishes that a version is absent.
When no differences are confirmed but version data is incomplete, HTML and
Markdown reports say so rather than declaring the runs identical. The JSON
`identical` field and exit code still reflect confirmed differences only.

For example, the GitHub Action can produce the focused report:

```yaml
- uses: mribeirodantas/nf-diff@v1
  with:
    last: 'true'
    section: software
    format: md
```
