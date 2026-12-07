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
