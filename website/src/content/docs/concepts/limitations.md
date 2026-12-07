---
title: Limitations
description: What nf-diff cannot compare, or compares only in part, and what to do instead.
---

This page lists what `nf-diff` cannot do, in one place. Each item links to the page that has the details.

## The runs must be on this machine

`nf-diff` reads each run from local state: `.nextflow/history` and the `.nextflow/cache/` database. It does not read Seqera Platform or a remote history.

- A run that is not in the local history can come from the [central run archive](../../guides/run-archive/), if the pipeline wrote it there.
- To compare runs from two machines or two clones, copy their project folders here and use `--dir-a` and `--dir-b`. See [Choose runs](../../guides/choose-runs/).

## Work directories must be local

The outputs, inputs and logs layers, and process wiring without a lineage store, read the task work directories. `nf-diff` reads only local paths.

- **Cloud work directories are not supported.** Tasks whose work directory is on `s3://`, `gs://` or `az://` count as unavailable, so those layers have nothing to compare. This applies to most runs on AWS Batch, Google Batch and Azure Batch, and to runs that use Fusion.
- **Deleted work directories** are the same as missing ones.

What to do instead:

- Download the published results and compare them with `--published-a` and `--published-b`. They do not need the work directories.
- Turn on lineage (`lineage.enabled = true`). Process wiring then comes from the lineage store, not from the work directories.
- Turn on the run archive in `complete` mode. It keeps outputs and logs after `work/` is gone. It copies only local work directories.

See [When the work directories are gone](../../guides/compare-files/#when-the-work-directories-are-gone).

## The lineage store must be local

`nf-diff` reads a lineage store only from disk. A remote store (`lineage.store.location` on `s3://`, `gs://` and others) cannot be read, and the report says so. Copy the store to this machine and pass `--lineage-dir`.

`nf-diff` reads at most 200,000 records of a store. In a larger store, the process wiring of a run can be incomplete.

## Configuration is resolved from today's files

Nextflow does not save the merged configuration of a run. `nf-diff` rebuilds it from the project's config files *as they are now*, with the run's `-profile`, `-c` and `-C` options.

- If a config file changed since the run, the result shows the new content, not the content at launch time.
- A `-c` file that no longer exists is left out, and the report names it.
- For a remote pipeline, `nf-diff` uses the pipeline clone in `~/.nextflow/assets`. If that clone is on a different commit than the run, the result can differ from what the run used. The report says so.

To use a different file in place of `nextflow.config`, pass `--config`. See [How it works](../how-it-works/#configuration).

## Task matching

- Tasks are matched by name, so set a `tag` on each process. A process with more than one untagged task is matched by position (`PROC (1)`, `PROC (2)`, …). The position can differ between runs, so the pairs can be wrong. The report shows a warning.
- Renamed processes are found by comparing task scripts and other signals. This is a heuristic: a large rewrite of a process looks like one process removed and one added. To turn it off, use `--detect-renames=false`.

See [How it works](../how-it-works/#tasks).

## Resumed runs

- Runs started with `-resume` share a session id. To select one of them, give its run name, not the session id.
- Without a lineage store, the Nextflow version of a run comes from `.nextflow.log` files. Nextflow keeps only the ten most recent logs, so an older run can show no version.

## File comparison

- **Inputs staged by copy** look like outputs, so the inputs layer does not cover them.
- For a staged folder, the inputs layer compares at most 1,000 files.
- **Large files:** `--outputs-max-bytes` skips the hash of large same-size files, which the report then marks as content-unverified. The line diff covers the first `--outputs-max-lines` lines of a file. If more than 2,000 lines differ, the report shows the changed block whole, marked **block diff**.
- **Logs** keep only the last `--logs-max-lines` lines of each file.

See [Compare files](../../guides/compare-files/).

## Timing

Task `realtime` changes of less than 1 second are not flagged. Many container images record task times with whole-second resolution, so shorter times are not reliable.

## Requirements

- Nextflow 25.04.0 or later.
- Java 17 or later.
