---
title: Compare files
description: Compare task outputs, staged inputs, published results, logs and process wiring between two runs.
---

By default, `nf-diff` reads only the run history and cache. These optional layers also read files on disk. Turn them on with flags.

| Flag | Compares | Needs work directories |
| --- | --- | --- |
| `--diff-outputs` | Files that each task wrote | Yes |
| `--diff-inputs` | Files staged into each task | Yes |
| `--published-a` / `--published-b` | The published results folders | No |
| `--diff-logs` | Task stdout, stderr and log files | Yes |
| `--diff-dag` | Process-to-process wiring | Only without a lineage store |
| `--diff-all` | All four work-directory layers above | Yes |

## Task outputs

`--diff-outputs` compares the files that each matched task wrote to its work directory.

```bash
nextflow plugin nf-diff:diff --last --diff-outputs
```

How `nf-diff` compares each file:

1. It compares the file sizes.
2. If the sizes are the same, it compares the SHA-256 hashes.
3. If a text file changed, it shows a line-by-line diff.
4. If a binary file changed, it shows only the size or hash change.

Things to know:

- Gzip files are compared by their decompressed content. A different `gzip` timestamp alone is not a change.
- The task work directories must still exist locally. As an alternative, the run must be in the [central run archive](../run-archive/) in `complete` mode.
- An output change counts toward `--fail-on-change`.

## Task inputs

`--diff-inputs` compares the input files that Nextflow staged into each matched task's work directory. Use it to see if a changed result came from changed inputs.

```bash
nextflow plugin nf-diff:diff --last --diff-inputs
```

- `nf-diff` follows each input symlink to the real file.
- If both runs took an input from the same file, the input is unchanged. `nf-diff` does not read it.
- Other inputs are compared by size, then SHA-256, then a line diff for text.
- For a staged folder, `nf-diff` compares the files inside it.
- Inputs staged by copy are not covered.
- The work directories must still exist locally.
- A changed input counts toward `--fail-on-change`.

## Published results

`--published-a` and `--published-b` compare the published results folders of the two runs: their `outdir` or `publishDir` trees. Give both options.

```bash
nextflow plugin nf-diff:diff --last \
  --published-a=runA/results \
  --published-b=runB/results
```

- `--published-a` is the folder of run A. `--published-b` is the folder of run B.
- Files are matched by their path from each folder root.
- Files are compared in the same way as `--diff-outputs`.
- Symlinks are followed. It works if `publishDir` copied the files or linked them.
- It does not need the work directories. Use it after you delete `work/`.
- A published-file change counts toward `--fail-on-change`.

You can use this option instead of `--diff-outputs`, or together with it.

## Task logs

`--diff-logs` compares the log files of each matched task line by line: `.command.out`, `.command.err` and `.command.log`. Use it to see why a task's exit code changed.

```bash
nextflow plugin nf-diff:diff --last --diff-logs
```

- `nf-diff` keeps the last 200 lines of each log. Change this with `--logs-max-lines`.
- The work directories must still exist locally, or the run must be in the archive in `complete` mode.
- This layer is for information only. It never affects `--fail-on-change`.

## Process wiring

`--diff-dag` rebuilds the process-to-process edges of each run, then compares them. It shows added and removed edges, so you can see if the pipeline was rewired.

```bash
nextflow plugin nf-diff:diff --last --diff-dag
```

`nf-diff` uses one of two sources:

- **Lineage store.** If the run has a lineage store (`lineage.enabled = true`), `nf-diff` reads it. It does not need the work directories. It looks in the run's `lineage.store.location`, then in `.lineage/`. To read a store from somewhere else, for example a local copy of a remote store, pass `--lineage-dir`.
- **Input symlinks.** If there is no lineage store, `nf-diff` reads the input symlinks in the task work directories. The work directories must still exist. If some were deleted, the result is incomplete.

This layer is for information only. It never affects `--fail-on-change`.

## All work-directory layers

`--diff-all` turns on `--diff-outputs`, `--diff-inputs`, `--diff-logs` and `--diff-dag` together.

```bash
nextflow plugin nf-diff:diff --last --diff-all --output=compare.html
```

To turn one layer off again, add it after `--diff-all` with `=false`. For example: `--diff-all --diff-logs=false`.

## Ignore files that always differ

Some files differ in every run, for example timestamped HTML reports or `versions.yml`. Use `--outputs-ignore` to leave them out of `--diff-outputs` and the published-results comparison.

```bash
nextflow plugin nf-diff:diff --last --diff-outputs \
  --outputs-ignore='*.html,versions.yml,pipeline_info/'
```

Pattern rules:

| Pattern | Matches |
| --- | --- |
| No `/`, for example `*.html` | A file or folder with that name, in any location |
| With `/`, for example `qc/*.txt` | The path from the work directory or published root |
| `**` | Any number of folders |
| Trailing `/`, for example `pipeline_info/` | All files in that folder |

- Ignored files are not hashed. They never count toward `--fail-on-change`.
- The report shows how many files `nf-diff` skipped.
- You can give the option more than one time.

## Allow small numeric differences

Floating-point noise can make two text files differ, for example `0.30000000000000004` and `0.3`. Use `--numeric-tolerance` to treat close numbers as equal.

```bash
nextflow plugin nf-diff:diff --last --diff-outputs --numeric-tolerance=1e-6
```

- Two numbers are equal when `|a − b| ≤ x × max(1, |a|, |b|)`. The tolerance is relative above 1 and absolute below 1.
- A file that differs only by such numbers is unchanged. Line diffs skip those lines.
- Numbers inside identifiers, such as `chr1` or `sample_01`, must still match exactly.
- It applies to outputs, inputs and published results.
- The report shows how many files the tolerance let through.
- The default is `0`, which means exact match.

## Limit the work on large files

| Option | Default | Effect |
| --- | --- | --- |
| `--outputs-max-bytes=<n>` | `0` (no limit) | Do not hash same-size files larger than `<n>` bytes. The report marks them as content-unverified. |
| `--outputs-max-lines=<n>` | `1000` | Line-diff only the first `<n>` lines of each changed text file. |
| `--logs-max-lines=<n>` | `200` | Diff only the last `<n>` lines of each log file. |

`--outputs-max-bytes` and `--outputs-max-lines` apply to `--diff-outputs` and to the published-results comparison.

Raising the line limits is safe: the line diff needs memory and time in proportion to the number of changed lines, not to the file length. If more than 2,000 lines differ in one file, the report shows the changed block whole, and marks the file **block diff**: every changed line of run A removed, then every changed line of run B added.

## When the work directories are gone

Most layers read only `.nextflow/history` and `.nextflow/cache/`. They do not need `work/`.

These layers read the task work directories:

- Outputs.
- Inputs.
- Logs.
- Process wiring, when there is no lineage store.

To compare after you delete `work/`, use one of these:

- **Central run archive in `complete` mode.** It keeps outputs and logs. Turn it on before the run. See [Central run archive](../run-archive/).
- **Published results.** `--published-a` and `--published-b` read the published folders, not `work/`.

Work directories on cloud storage (`s3://`, `gs://`, `az://`) are not supported. See [Limitations](../../concepts/limitations/).
