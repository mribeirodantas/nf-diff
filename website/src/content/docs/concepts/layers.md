---
title: Comparison layers
description: What each nf-diff layer detects, where it gets its data, and whether it counts toward the verdict.
---

Nextflow records a lot about each run in `.nextflow/history` and in the LevelDB cache in `.nextflow/cache/`. That data is not easy to compare by eye. `nf-diff` reads the same data with Nextflow's own cache and history APIs, and turns it into a readable comparison.

The report has one layer for each question below.

## Summary

The **Verdict** column tells you if a change in that layer makes the runs "not identical". This is what `--fail-on-change` uses. See [Meaningful changes](../meaningful-changes/).

| Layer | Question | Turn on with | Needs `work/` | Verdict |
| --- | --- | --- | --- | --- |
| [Parameters](#parameters) | Were the runs launched differently? | Always on | No | Yes |
| [Configuration](#configuration) | Did the configuration change? | Always on | No | Yes |
| [Processes](#processes) | Did the topology change? | Always on | No | Yes |
| [Software and versions](#software-and-versions) | Did the tools change? | Always on | No | Yes |
| [Reported tool versions](#software-and-versions) | Did reported tool versions change? | `--diff-versions` | Usually | Yes, when confirmed |
| [Tasks](#tasks) | Did a task change? | Always on | No | Yes |
| [Failures](#failures) | What failed, and why? | Always on | No | No |
| [Performance](#performance-regressions) | Did anything get slower or heavier? | Always on | No | Only with `--verbose` |
| [Resource efficiency](#resource-efficiency) | Was anything over- or under-provisioned? | Always on | No | No |
| [Cache reuse](#cache-reuse) | Was work reused? | Always on | No | No |
| [Outputs](#outputs) | Did the results change? | `--diff-outputs` | Yes | Yes |
| [Inputs](#inputs) | Did the inputs change? | `--diff-inputs` | Yes | Yes |
| [Published results](#published-results) | Did the published results change? | `--published-a`, `--published-b` | No | Yes |
| [Logs](#logs) | Why did a task fail? | `--diff-logs` | Yes | No |
| [Process wiring](#process-wiring) | Did the wiring change? | `--diff-dag` | Only without lineage | No |

Run-level metadata, such as run name and status, also counts toward the verdict. Fields that always differ between runs are excluded.

## Parameters

**Were the runs launched differently?**

- A flag-by-flag diff of each run's launch command, in place of two long command strings.
- Nextflow options (`-profile`, `-r`) and pipeline params (`--genome`, `--input`) are shown side by side.
- `nf-diff` reads params from a `-params-file` (JSON or YAML) and merges them in.
- Each value shows its source: `CLI`, `file` or `CLI+file`.

## Configuration

**Did the configuration change?**

- A diff of the *resolved* `nextflow.config`, with each run's `-profile` and `-c` options applied.
- Keys are flattened to dotted names, such as `process.cpus`, `executor.name` and `docker.enabled`.
- The run's `--params`, `-params-file`, `-c` and `-C` also apply.

This layer finds the common problem where two identical commands behave differently. For example, `-profile docker` and `-profile test` can give different process resources, executors or container settings.

### Remote pipelines

For a remote pipeline such as `nf-core/rnaseq`, `nf-diff` reads the pipeline's own `nextflow.config` from its local checkout in `~/.nextflow/assets`:

- If Nextflow keeps a clone for the run's commit (`.repos/<org>/<repo>/clones/<commit>`), `nf-diff` uses it.
- If not, `nf-diff` uses the older `assets/<org>/<repo>` checkout.

:::note
The older checkout shows the config as it is now. Its revision can be different from the run's `-r` or commit. The report tells you when this applies.
:::

## Processes

**Did the topology change?**

- Shows which processes gained or lost tasks between the two runs.
- Each process is added, removed, renamed, changed or unchanged.

### Renamed processes

A process found only in run A and a process found only in run B can be one **renamed** process, for example `EXAMPLEFOO` → `EXAMPLE_FOO`. `nf-diff` pairs them when they did the same work. The other layers then compare their tasks across the rename.

To turn this off, use `--detect-renames=false`. The processes then show as removed and added. See [How it works](../how-it-works/#processes) for the matching rules.

## Software and versions

**Did the tools change?**

- A diff, for each process, of the container images and Conda package specs that it ran with.
- For example, `biocontainers/fastqc:0.11.9` → `biocontainers/fastqc:0.12.1`, or a changed `bioconda::salmon=` pin.
- `nf-diff` reads this data from the run cache. It does not need work directories.
- With `--diff-versions`, `--section=software`, or explicit `--versions-a` /
  `--versions-b` files, it also compares versions reported by tasks. Missing
  version data is flagged as incomplete rather than treated as a change. See
  [Software changelog](../../reference/output/#software-changelog).

## Tasks

**Did a task change?**

For each task, a diff of:

- Status.
- Exit code.
- Container.
- Script.
- Requested resources.
- Measured usage.

## Failures

**What failed, and why?**

A rollup of every failed task, at the top of the report.

- A task failed if it has a `FAILED` or `ABORTED` status, or a non-zero exit code. `nf-diff` reads this from the cache. It does not need work directories.
- Failures are grouped by `(process, status, exit)` signature and counted for each run.
- The largest groups are first.
- The report also shows a run-level error, even if no task failure was recorded.

Each signature has one of three states:

| State | Meaning |
| --- | --- |
| **New** | Only in run B. This is a regression. |
| **Resolved** | In run A, but not in run B. |
| **Persistent** | In both runs. |

For example: a `CALL` process exits with `137` (killed for lack of memory) only in run B.

This layer summarises data from the Tasks layer. It does not count toward the verdict on its own.

## Performance regressions

**Did anything get slower or heavier?**

- Flags matched tasks whose runtime (`realtime`) or peak memory (`peak_rss`, `peak_vmem`) changed by `--perf-threshold` percent or more. The default is `25`.
- The worst regressions are first.
- Tasks with the same cache hash are marked "same work". A `+200%` runtime on the same work is different from a slowdown where the work also changed. The hash includes the session UUID, so the mark can only appear between runs of one session (`-resume`).
- Improvements (run B faster or smaller) are shown, but only regressions are counted.

## Resource efficiency

**Was anything over- or under-provisioned?**

For each process in each run, `nf-diff` compares what it *requested* (`cpus`, `memory`) with what it *used* at peak (`%cpu`, `peak_rss`). Both values come from the run cache, so this layer is always computed.

| Class | Rule | Meaning |
| --- | --- | --- |
| **Over-provisioned** | Used less than 50% | The allocation, and often the cost, was wasted. For example: requested 32 GB, peaked at 4 GB. |
| **Right-sized** | Between 50% and 90% | |
| **Tight** | Used 90% or more | Risk of out-of-memory kills or CPU throttling. |

This layer is a tuning signal, not a correctness change.

## Cache reuse

**Was work reused?**

- The number of cached tasks, and the total task runtime.
- The **recompute count**: matched tasks whose cache hash differs. This is work that ran again, not work that resumed from the cache.

Use it to see if a re-run computed anything again, and why.

## Outputs

**Did the results change?** Turn on with `--diff-outputs`.

Compares the files that each matched task wrote to its work directory. See [Compare files](../../guides/compare-files/#task-outputs).

- Files are compared by size, then by SHA-256. Each file is added, removed, changed or unchanged.
- A changed text file also gets a line diff, limited to `--outputs-max-lines` (default `1000`) and a fixed byte cap. If more than 2,000 lines differ, the changed block is shown whole and marked **block diff**.
- A binary file (a NUL byte at the start) shows only the size or hash change.
- Gzip files (`.gz`, `.bgz`, and BGZF such as `.vcf.gz`) are found by their magic bytes. `nf-diff` compares the decompressed content, so a different `gzip` timestamp or file name is not a change. A changed gzip text file gets a line diff of the decompressed text.
- With `--outputs-max-bytes`, gzip files larger than the cap use the raw bytes.
- Tasks that resumed from the cache share a work directory, so they are identical. The useful cases are recomputed tasks whose outputs differ.

Needs the work directories, or a run in the [central run archive](../../guides/run-archive/) in `complete` mode.

## Inputs

**Did the inputs change?** Turn on with `--diff-inputs`.

Compares the files staged into each matched task's work directory. Use it to see if a task's inputs changed when its results changed. See [Compare files](../../guides/compare-files/#task-inputs).

- Inputs that both runs took from the same file are unchanged. `nf-diff` does not read them.
- Other inputs use the same size, SHA-256 and line-diff steps as outputs.

## Published results

**Did the published results change?** Turn on with `--published-a` and `--published-b`.

Compares the two runs' published results folders (`outdir` or `publishDir`). See [Compare files](../../guides/compare-files/#published-results).

- Files are matched by their path from each folder root.
- The comparison is the same as for outputs, and uses `--outputs-max-bytes` and `--outputs-max-lines`.
- Symlinks are followed, so it works if `publishDir` copied or linked the files.
- It reads the published results, not the work directories. It works after the work directories are deleted, or when they are on remote object storage.

## Logs

**Why did a task fail?** Turn on with `--diff-logs`.

Compares each matched task's `.command.out`, `.command.err` and `.command.log` line by line. The task's exit code and status show next to the diff. If a task changed from exit `0` to exit `1`, you see the change *and* the stderr that explains it.

- `nf-diff` reads only the end of each log: `--logs-max-lines` (default `200`) and a fixed byte cap. A large log never uses too much memory.
- Tasks that resumed from the cache share a work directory, so they are identical.
- Task stdout and stderr often change between runs (timestamps, paths, order). For this reason, this layer does not count toward the verdict. The exit-code change already counts.

Needs the work directories, or a run in the central run archive in `complete` mode.

## Process wiring

**Did the wiring change?** Turn on with `--diff-dag`.

Rebuilds the process-to-process edges of each run, then compares them. A rewired pipeline, for example `A → C` that becomes `A → B → C`, shows as added and removed edges. Task counts for each process cannot show this.

`nf-diff` reads the edges from one of two sources:

- **Lineage store.** If Nextflow recorded the run in a `.lineage/` store (`lineage.enabled = true`), `nf-diff` reads the input references that each task recorded. This data is authoritative. It does not need work directories.
- **Input symlinks.** If there is no lineage store, `nf-diff` reads the input symlinks in each task's work directory. A link into a different task's work directory is a producer-to-consumer edge. The work directories must still exist. The result is best-effort.

A note in the report tells you which source `nf-diff` used, and how many task work directories were missing.
