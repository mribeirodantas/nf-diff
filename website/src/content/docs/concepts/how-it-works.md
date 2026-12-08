---
title: How it works
description: How nf-diff rebuilds a run from local state and compares it, layer by layer.
---

`nf-diff` never runs anything again. It rebuilds each run from local state in four steps:

1. [Resolve the run](#1-resolve-the-run).
2. [Load the tasks](#2-load-the-tasks).
3. [Compare the layers](#3-compare-the-layers).
4. [Render the report](#4-render-the-report).

This page names the classes that do each step, for contributors.

## 1. Resolve the run

`RunLoader` finds the run name or session-id prefix in `.nextflow/history`. It uses Nextflow's `HistoryFile`. The `.nextflow` folder is `--cache-dir` when given, else `$NXF_CACHE_DIR`, else `.nextflow` in the project directory.

It reads the run-level metadata:

- Run name and session id.
- Status and revision.
- Command.
- Launch time and duration.

### Fallback to the archive

If the run is not in the local history, `RunLoader` reads the [central run archive](../../guides/run-archive/).

- `DiffObserver` wrote a JSON snapshot when the run finished. This happens only if the pipeline set `diff.archive.enabled = true`.
- The snapshot has the run metadata and the trace record of every task. Step 2 is not necessary for an archived run.
- In `complete` mode, each task's work directory points to its copied files in the archive. The outputs and logs layers read those files.

## 2. Load the tasks

`nf-diff` opens the run's LevelDB cache (`.nextflow/cache/<sessionId>`) as read-only, with Nextflow's `CacheDB`.

- It reads each `TraceRecord` into a `TaskInfo`, with formatted and raw values.
- Opening the cache takes an exclusive lock. If a different process holds the lock for a short time, `nf-diff` tries again with backoff. For example, `nextflow log` or an IDE that indexes the cache can hold the lock.

## 3. Compare the layers

`RunComparator` makes the comparison.

- The first six layers are always computed.
- Performance regressions and resource efficiency come from the task data.
- Outputs, inputs, published results, logs and process wiring are optional.

`--only` and `--exclude` limit the processes with a `ProcessFilter` before rendering.

### Metadata

- A diff of the run-level fields.
- The raw launch command is kept as context. The Parameters layer is the authoritative view of command-line changes.

### Parameters

1. `CommandParams` splits each launch command into:
   - Nextflow options, with one dash, for example `-profile`.
   - Pipeline params, with two dashes, for example `--genome`.
2. If the command used a `-params-file`, `nf-diff` reads that JSON or YAML file.
   - Relative paths start from `--dir`.
   - Keys are flattened to dotted names, for example `--genome.build`.
   - File values go *under* the command-line flags. This is Nextflow's precedence: an explicit `--flag` overrides the file.
3. `nf-diff` compares the two runs flag by flag.

Other rules:

- Each value shows its source: `CLI`, `file` or `CLI+file`.
- A flag in only one run shows a missing value on the other side.
- Options that are noise (`-name`, `-resume` and others) are marked "obvious". They do not count as changes unless you set `--verbose`.

### Configuration

`ConfigLoader` rebuilds each run's effective config with Nextflow's own `ConfigBuilder`. This is the same code that `nextflow config` uses.

It applies:

- The run's `-profile`, `-c` and `-C` options.
- `--params` and `-params-file`.
- For a remote pipeline such as `nf-core/rnaseq`, the pipeline's own `nextflow.config` from `~/.nextflow/assets`. It uses the clone for the run's commit when there is one.

Then it flattens the config to dotted keys and compares the two runs. The `params` scope is not in this layer. It belongs to the Parameters layer.

:::note
Nextflow does not save the merged config in its history or cache. `nf-diff` resolves the config from the project's config files *as they are now*. The result is authoritative for differences from `-profile` and `-c`. It is not an exact copy of the config at launch time. The report says this.

If `nextflow.config` moved or changed, pass `--config` to use another file in its place. A `-c` file from the launch command that no longer exists is left out, and the report names it.
:::

### Processes

- Task counts for each process.
- Each process is added, removed, renamed, changed or unchanged.

`ProcessRenameDetector` pairs a process found only in run A with a process found only in run B as one renamed process. It compares the task scripts that Nextflow cached (the process's own `script:` block, not the whole `.command.sh`):

- Tasks are paired by their tag. If the tags changed too, each task is paired with the task whose script is most similar.
- The process names and the task's tag are masked first. Scripts often echo the process name (`versions.yml`) and name output files after the tag (`${meta.id}.bed`).
- Lines found in both scripts count fully. A changed line counts by how many of its characters match, so a one-line script that changed one file name is still highly similar.

The pair is a rename if one of these is true:

- The scripts are identical, **and** at least one other signal agrees.
- The scripts are at least 80% similar, **and** the names are similar, **and** one more signal agrees.

The other signals are:

- Tags.
- Task count.
- Container or Conda environment.
- A similar name.

The name rule in the second case keeps apart processes that share only boilerplate, such as nf-core `versions.yml` blocks.

After a rename, all other layers compare the tasks of the two processes. These layers are software, tasks, failures, regressions and process wiring. A rename counts toward the verdict. To turn off detection, use `--detect-renames=false`.

### Software and versions

- For each process, `nf-diff` collects the container images and Conda package specs from the cached trace records (`container`, `conda`).
- A process in only one run is added or removed.
- A process in both runs with a different container or Conda set is changed.
- It reads only the cache. It needs no work directories, and it is always computed.
- A software change counts toward the verdict. A Conda-only change also counts, although `conda` is not in the per-task fields.

### Tasks

Matching:

- Tasks are matched by task name. If that fails, they are matched by process and tag.
- If several records have the same name (retries), `nf-diff` compares the final attempt (highest `attempt`). The earlier attempts show in the failure rollup.
- Untagged tasks are named by submission index, for example `PROC (3)`. This index can be different between runs. If a process has more than one untagged task, `nf-diff` matches them by position and shows a warning. Set `tag` for reliable matching.

Comparison:

- Each matched pair gets a diff for each field.
- "Obvious" fields that always change are shown as context. They do not count as changes unless you set `--verbose`.
- The cache **hash** is one of these fields. Nextflow mixes the session UUID into it, so it differs between any two separate runs. A hash change alone never changes the verdict.
- `nf-diff` counts these tasks as the **recompute count**: matched tasks whose cache hash differs. With `--verbose`, the hash is flagged like the other obvious fields.

### Performance regressions

This layer uses the numeric trace metrics of matched tasks: `realtime`, `peak_rss` and `peak_vmem`.

- For each metric that changed by `--perf-threshold` percent or more, `nf-diff` records a signed delta.
- The list is sorted with the worst regression first.
- Each entry shows if both tasks had the same cache hash ("same work"). The hash includes the session UUID, so this can only happen between runs of one session (`-resume`).

A `realtime` change must also be 1 second or more. Nextflow times tasks with the container's `date` command. In BusyBox-based images, such as many biocontainers, `date` has whole-second resolution. A task shorter than one second records `0`, and would show as `+∞%`.

By default this layer is for information only. With `--verbose`, a flagged regression counts as a difference.

### Outputs

Only with `--diff-outputs`. `OutputComparator` walks each matched task's work directory.

1. It skips staged inputs (symlinks) and Nextflow control files (`.command.*`, `.exitcode`).
2. It matches the other files by path.
3. It compares the file sizes.
4. For same-size files, it compares a streamed SHA-256. `--outputs-max-bytes` caps this. Larger same-size files are content-unverified.
5. For a changed file that is text on both sides (no NUL byte at the start), it makes a line diff with the shared `LineDiff` engine. The diff is limited to `--outputs-max-lines` lines and a fixed byte cap.

Other rules:

- Gzip and BGZF files are compared by their decompressed content. A `gzip` header that differs only by timestamp or file name is not a change.
- Tasks that use the same physical work directory (a cache resume) are identical.
- An output change counts toward the verdict.

### Inputs

Only with `--diff-inputs`. `InputComparator` finds the symlinks that Nextflow staged as each task's inputs, at the work-directory root or in `stageAs` folders. It follows each link to the real file.

- An input that points to the same file in both runs is unchanged. `nf-diff` does not read it.
- Other pairs go through `FileContentComparator`, like outputs: size, SHA-256, line diff and gzip handling.
- A link to a folder has the files inside it compared, up to 1,000 files for each folder.
- A link whose target was deleted is noted and skipped.
- Inputs staged by copy look the same as outputs. They are not covered.
- A changed input counts toward the verdict.

### Published results

Only with `--published-a` and `--published-b`. `PublishedComparator` walks each run's published results folder (`outdir` or `publishDir`).

- Files are matched by their path from each folder root.
- Each file is added, removed, changed or unchanged.
- It uses the same `FileContentComparator` as the outputs layer, with the same limits and gzip handling.
- With `--outputs-max-bytes`, gzip files larger than the cap use the raw bytes.
- Symlinks are followed.
- It reads the published results, not the work directories. It works after you delete the work directories.
- A published-file change counts toward the verdict.

### Logs

Only with `--diff-logs`. `LogComparator` reads `.command.out`, `.command.err` and `.command.log` from each matched task's work directory.

- It makes a line diff of each file with `LineDiff`, and shows the task's exit code and status.
- It reads only the end of each file: `--logs-max-lines` lines and a fixed byte cap. Large logs never use too much memory.
- Tasks that use the same physical work directory are identical.
- Task stdout and stderr often change between runs. This layer never counts toward the verdict.

### Process wiring

Only with `--diff-dag`. `DagComparator` rebuilds each run's process-to-process graph and compares the two edge sets.

**With a lineage store.** If the run has a lineage store (`lineage.enabled = true`), `LineageStore` reads it from disk. It looks in the directory given with `--lineage-dir`, else where the run's `lineage.store.location` points (resolved against the launch directory), else in `.lineage/`. A remote store (`s3://`, `gs://`, …) cannot be read, and the report says so.

1. It finds the run's `TaskRun` records by session id, and indexes them by LID hash.
2. For each `input` LID reference (`lid://<producerTaskHash>/…`) that a task recorded, it adds a producer-to-consumer edge.

This is the provenance that Nextflow saved. It needs no work directories, and it is complete.

`nf-diff` reads the store once for both runs, and reads at most 200,000 records. If a store has more, the layer's note says that the wiring may be incomplete.

**Without a lineage store.** `symlinkGraphOf` walks each task's staged input symlinks.

- A link into a different task's work directory is an edge. `nf-diff` walks up the parent folders, so a link into a nested output folder still points to its producer.
- A link outside every work directory is an external input. It makes no edge.
- `nf-diff` counts the missing task work directories, so you know if the graph is incomplete.

Each graph records its `source`: `LINEAGE`, `SYMLINK` or `NONE`. The layer's note says which source was used. This layer never counts toward the verdict.

### Ignored files

With `--outputs-ignore`, `OutputIgnore` removes files that match `.gitignore`-style patterns before hashing. It applies to the outputs and published-results layers.

- Use it for files that differ in every run, for example timestamped reports, `versions.yml` or `pipeline_info/`.
- Skipped paths are listed as `ignoredFiles` in JSON, and counted in each section's note.
- They never count toward the verdict.

### Numeric tolerance

With `--numeric-tolerance`, `FileContentComparator` reads two changed text files line by line (decompressed for gzip). `NumericTolerance` checks each line pair:

- The text between numbers must match exactly.
- Each pair of numbers must meet `|a − b| ≤ tol × max(1, |a|, |b|)`.
- A number next to a letter or `_` (`chr1`, `sample_01`) is part of an identifier. It must match exactly.

If every line passes and the line counts are equal, the file is unchanged. JSON marks it `withinTolerance`. If not, the file is changed, and its line diff uses the same tolerant rule, so only real changes show.

This applies to the outputs, published-results and inputs layers.

## 4. Render the report

One renderer writes the report:

| Format | Renderer |
| --- | --- |
| `--format=html` | `HtmlReportRenderer` |
| `--format=json` | `JsonReportRenderer` |
| `--format=md` | `MarkdownReportRenderer` |
