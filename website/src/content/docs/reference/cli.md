---
title: CLI options
description: Every argument, option and exit code of the nf-diff diff command.
---

## Synopsis

```
nextflow plugin nf-diff:diff <runA> <runB> [options]
```

:::caution[Write options with `=`]
Use the inline form, for example `--output=compare.html`. Nextflow's `plugin` command removes space-separated flags, such as `-o compare.html`, before they get to the plugin.
:::

## Arguments

| Argument | Description |
| --- | --- |
| `<runA> <runB>` | Run names or session-id prefixes from `.nextflow/history`. Do not give them when you use `--last`. |

## Select runs

See [Choose runs to compare](../../guides/choose-runs/) for examples.

| Option | Description |
| --- | --- |
| `-l`, `--last[=N\|A:B]` | Compare recent runs from the history. `--last` compares the two latest runs. `--last=N` compares the run *N* before the latest with the latest. `--last=A:B` compares the runs *A* and *B* before the latest (`0` = latest, `A > B >= 0`). Counts finished runs only. Cannot be used with run names. |
| `--dir=<dir>` | Project directory that holds `.nextflow/`. Default: `.`. |
| `--dir-a=<dir>`, `--dir-b=<dir>` | Project directory for run A or run B. Each one falls back to `--dir`. Cannot be used with `--last`. |
| `--cache-dir=<dir>` | Nextflow cache folder with the run history and task cache. Default: `$NXF_CACHE_DIR`, else `<dir>/.nextflow`. See [When the Nextflow files moved](../../guides/choose-runs/#when-the-nextflow-files-moved). |
| `--cache-dir-a=<dir>`, `--cache-dir-b=<dir>` | Cache folder for run A or run B. Each one falls back to `--cache-dir`. Differing values cannot be used with `--last`. |
| `--config=<file>` | Config file to use in place of the project's `nextflow.config`. The run's `-c` files and `-profile` still apply. Ignored for a run launched with `-C`. |
| `--config-a=<file>`, `--config-b=<file>` | Replacement config for run A or run B. Each one falls back to `--config`. |
| `--log=<file>` | Nextflow log to read the Nextflow version from, with its rotated copies. Default: the run's `-log`, else `$NXF_LOG_FILE`, else `<dir>/.nextflow.log`. |
| `--log-a=<file>`, `--log-b=<file>` | Log file for run A or run B. Each one falls back to `--log`. |
| `--lineage-dir=<dir>` | Nextflow lineage store to read for both runs. Overrides the run's `lineage.store.location`, which is otherwise read from its config, and the default `.lineage/`. The directory must exist. |
| `--lineage-dir-a=<dir>`, `--lineage-dir-b=<dir>` | Lineage store for run A or run B. Each one falls back to `--lineage-dir`. |
| `--archive-dir=<dir>` | Central run archive to read when a run is not in the local history. Default: `$NXF_HOME/nf-diff/archive`, or `NXF_DIFF_ARCHIVE_DIR`. See [Central run archive](../../guides/run-archive/). |

## Filter processes

| Option | Description |
| --- | --- |
| `--only=<globs>` | Comma-separated process-name globs. Compare only the processes that match. `*` and `?` are wildcards. `*` also matches across `:` scopes. |
| `--exclude=<globs>` | Comma-separated process-name globs. Remove the processes that match. Applies after `--only`. |
| `--detect-renames=<bool>` | Pair a process found only in run A with a process found only in run B as one renamed process, if they did the same work. Default: `true`. With `false`, they show as removed and added. |

## Compare files

See [Compare files](../../guides/compare-files/) for details and examples. These layers need the task work directories, unless the text says otherwise.

| Option | Description |
| --- | --- |
| `--diff-outputs` | Compare the files that each task wrote. Counts toward `--fail-on-change`. |
| `--diff-inputs` | Compare the files staged into each task. Counts toward `--fail-on-change`. |
| `--published-a=<dir>`, `--published-b=<dir>` | Compare the published results folders of run A and run B. Does not need work directories. Counts toward `--fail-on-change`. |
| `--diff-logs` | Compare the `.command.out`, `.command.err` and `.command.log` files of each task. For information only. |
| `--diff-dag` | Compare the process-to-process wiring. Uses the `.lineage/` store if there is one. For information only. |
| `--diff-versions` | Compare reported tool versions from task `versions.yml` files. Confirmed differences count toward `--fail-on-change`; missing data is reported as incomplete. |
| `--diff-all` | Turn on `--diff-outputs`, `--diff-inputs`, `--diff-logs` and `--diff-dag`. A later `--diff-<layer>=false` turns one layer off again. |

## Tune file comparison

| Option | Default | Description |
| --- | --- | --- |
| `--outputs-ignore=<globs>` | none | File patterns to leave out of outputs and published results. You can give it more than one time. |
| `--numeric-tolerance=<x>` | `0` | Treat numbers as equal when `\|a − b\| ≤ x × max(1, \|a\|, \|b\|)`. For example `1e-6`. |
| `--outputs-max-bytes=<n>` | `0` (no limit) | Do not hash same-size files larger than `<n>` bytes. |
| `--outputs-max-lines=<n>` | `1000` | Line-diff only the first `<n>` lines of each changed text file. |
| `--logs-max-lines=<n>` | `200` | Diff only the last `<n>` lines of each log file. |

## Performance

| Option | Default | Description |
| --- | --- | --- |
| `--perf-threshold=<pct>` | `25` | Flag a task when its runtime or peak memory changes by this percentage or more. Must be `>= 0`. `0` flags any measurable change. Runtime changes under 1 second are never flagged. |

```bash
# Flag any task that is 10% or more slower or heavier
nextflow plugin nf-diff:diff --last --perf-threshold=10
```

## Report output

See [Report formats](../output/) for what each format contains.

| Option | Description |
| --- | --- |
| `--format=<fmt>` | Report format: `html` (default), `json`, or `md` (also `markdown`). |
| `--section=software` | Write only the changelog-ready software report and enable reported-version comparison. Requires `--format=md`; cannot be combined with `--summary-only`. |
| `--versions-a=<file>`, `--versions-b=<file>` | Reported tool versions for run A or B, respectively. Enables reported-version comparison. Each file replaces task-level discovery for that run; either option can be supplied alone. |
| `--output=<file>` | Report path. Default: `nf-diff-report.<ext>`, where `<ext>` matches the format. Use `-` to write to stdout. |
| `--output-html=<file>`, `--output-json=<file>`, `--output-md=<file>` | Also write the report in that format, from the same comparison. Use these instead of running `nf-diff` twice. Written even with `--summary-only`. Cannot be `-` or the `--output` path. |
| `-q`, `--quiet`, `--summary-only` | Print only the summary block. Do not write the report. Exit codes do not change. |
| `-v`, `--verbose`, `--all` | Also flag fields that always change between runs. See [Meaningful changes](../../concepts/meaningful-changes/). |

When you use `--output=-`, `nf-diff` writes only the report to stdout. It writes the summary to stderr, so you can pipe the report:

```bash
nextflow plugin nf-diff:diff --last --format=json --output=- | jq .summary
```

Reported-version comparison is opt-in except with `--section=software` or
`--versions-a` / `--versions-b`. Confirmed differences count toward
`--fail-on-change`; missing data alone does not. Extra output formats remain
full reports, not software-only reports.

## CI

| Option | Description |
| --- | --- |
| `--fail-on-change` | Exit with code `3` if the runs are not identical. |

```bash
# Write JSON and fail if anything changed
nextflow plugin nf-diff:diff --last --format=json --fail-on-change

# Print only the summary line, and fail if anything changed
nextflow plugin nf-diff:diff --last --summary-only --fail-on-change
```

## Help

| Option | Description |
| --- | --- |
| `-h`, `--help` | Print help to stdout and exit with code `0`. |

## Exit codes

| Code | Meaning |
| --- | --- |
| `0` | Success. The runs can still differ, if you did not set `--fail-on-change`. |
| `1` | Runtime error. For example: run not found, ambiguous id, or cache read failed. |
| `2` | Usage error. For example: bad arguments or unknown option. |
| `3` | The runs differ **and** you set `--fail-on-change`. |
