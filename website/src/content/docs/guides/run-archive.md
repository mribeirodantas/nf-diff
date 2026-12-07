---
title: Central run archive
description: Save each finished run to a shared archive, so you can compare it after its project or work directory is deleted.
---

By default, `nf-diff` reads the `.nextflow/history` and `.nextflow/cache/` of the project. If you delete the project directory, you can no longer compare its runs.

The central run archive solves this problem. When a pipeline turns on the archive, `nf-diff` saves a snapshot of each finished run to a shared folder. Later, `diff` finds the run in the archive.

## When to use it

- You delete `work/`, or the full project directory, after each run.
- Your CI runner deletes its workspace after each job.
- You do not use Nextflow's data lineage (`lineage.enabled`). The archive does not need it.

:::note[Turn on the archive before the run]
`nf-diff` takes the snapshot when the run finishes. You cannot archive a run after it finishes.
:::

## Turn on the archive

1. Add the plugin and the `diff.archive` settings to the pipeline's `nextflow.config`:

   ```groovy title="nextflow.config"
   plugins {
       id 'nf-diff@0.9.7'
   }

   diff {
       archive {
           enabled = true
           mode    = 'lightweight'
           dir     = '/shared/nf-diff-archive'
       }
   }
   ```

2. Run the pipeline as usual with `nextflow run`.

The `plugins` block is necessary. The `diff.archive` settings do nothing if `nf-diff` is not an active plugin for the run. As an alternative, give `-plugins nf-diff@<version>` on the command line.

In a `plugins` block, you pin a version (`nf-diff@<version>`), as for any other plugin. The bare-id rule for the CLI command does not apply here.

## Settings

### `enabled`

- `false` (default): `nf-diff` does nothing when a run finishes.
- `true`: `nf-diff` saves each finished run to the archive.

### `mode`

- `'lightweight'` (default): saves run metadata and the trace fields of each task.
- `'complete'`: also copies each task's output files and its `.command.out`, `.command.err` and `.command.log` files.

See [Choose a mode](#choose-a-mode).

### `dir`

The folder for the snapshots. `nf-diff` uses the first value that is set:

1. The `dir` setting in the config, or `--archive-dir` on the `diff` command.
2. The `NXF_DIFF_ARCHIVE_DIR` environment variable.
3. `$NXF_HOME/nf-diff/archive`.
4. `~/.nextflow/nf-diff/archive`, if `NXF_HOME` is not set.

The pipeline and the `diff` command use the same order. A custom location works for both.

## Choose a mode

| Layer | `lightweight` | `complete` |
| --- | :---: | :---: |
| Metadata, processes, tasks, software, failures, performance, efficiency | ✓ | ✓ |
| Outputs (`--diff-outputs`) | — | ✓ |
| Logs (`--diff-logs`) | — | ✓ |
| Inputs (`--diff-inputs`) | — | — |
| Process wiring (`--diff-dag`), work-directory fallback | — | — |

### `lightweight`

- Small: one JSON file for each run.
- Shows *if* and *where* two runs differ.

### `complete`

- Shows *what* changed in task outputs and logs after `work/` is deleted.
- Copies the output files of every task. The archive grows with the size of your pipeline's intermediate and final outputs.
- Smaller than a full `work/` directory, because `nf-diff` does not copy staged inputs.

### Limits in both modes

- **Inputs and process wiring.** These layers need the staged input symlinks. `nf-diff` never archives them. The process-wiring layer can still use the run's lineage store: the location recorded when the run was archived, a `.lineage/` store in the directory where you run `diff`, or one you pass with `--lineage-dir`.
- **Remote work directories.** `nf-diff` copies only work directories that it can read as local paths, not for example S3. Tasks with remote work directories fall back to `lightweight`.
- **Parameters and configuration.** The archive does not store them. `diff` rebuilds them from the saved launch command and the files in the current directory. If a `-params-file` or `-c` config was deleted or edited, the result is incomplete or shows the current files.

## Compare archived runs

`diff` looks for each run in two places, in this order:

1. The local `.nextflow/history`.
2. The archive.

Each run is looked up separately. You can compare an archived run with a run that is still on disk.

```bash
# Compare two archived runs after their project directories are deleted
nextflow plugin nf-diff:diff run_one run_two --archive-dir=/shared/nf-diff-archive

# Compare an archived run with a new run on disk.
# Run this from the new run's project directory.
nextflow plugin nf-diff:diff old_run new_run --diff-outputs --archive-dir=/shared/nf-diff-archive
```

You need `--archive-dir` only if the archive is not in the default location.

## Archive layout

The archive is a plain folder. You can move it or copy it, for example to shared storage. Then read it from any location with `--archive-dir`.

- Each run is a file named `<sessionId>_<runName>.json`.
  - Runs started with `-resume` share a session id. The run name keeps them apart.
  - `nf-diff` still reads older `<sessionId>.json` files.
- In `complete` mode, task files are in `<sessionId>_<runName>/tasks/`.

## Errors

Archiving never stops the pipeline. If archiving fails, `nf-diff` writes the error to `.nextflow.log`. Search the log for `nf-diff`.
