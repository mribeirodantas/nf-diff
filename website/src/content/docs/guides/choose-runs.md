---
title: Choose runs to compare
description: Select runs by name, by position in the history, or from two project directories, and filter the processes to compare.
---

`nf-diff` always compares two runs: **run A** and **run B**. This page shows the ways to select them.

## By name or session id

Give two run names, or two session-id prefixes, from `.nextflow/history`:

```bash
nextflow plugin nf-diff:diff tender_euler happy_curie
nextflow plugin nf-diff:diff 3a8c1f2e 9f2b7d10
```

To see the names and session ids, run `nextflow log`.

## By position in the history

Use `--last` (or `-l`) to select recent runs without looking up their names.

| Form | Run A | Run B |
| --- | --- | --- |
| `--last` | One run before the latest | The latest run |
| `--last=N` | *N* runs before the latest | The latest run |
| `--last=A:B` | *A* runs before the latest | *B* runs before the latest |

Examples:

```bash
# The two most recent runs
nextflow plugin nf-diff:diff --last

# The run two before the latest, against the latest
nextflow plugin nf-diff:diff --last=2

# The run two back, against the run one back
nextflow plugin nf-diff:diff --last=2:1
```

Rules for `--last`:

- `0` is the latest run. For `--last=A:B`, `A` must be greater than `B`, and `B` must be `0` or more.
- `--last=N` skips the runs between the two runs that it compares.
- Offsets count **finished** runs only. A run that is still in progress, or was killed, has no `OK` or `ERR` status in the history. `nf-diff` skips it.
- You cannot use `--last` together with run names or session ids.

## From a different project directory

By default, `nf-diff` reads `.nextflow/` in the current directory. Use `--dir` to read a different project:

```bash
nextflow plugin nf-diff:diff runA runB --dir=/path/to/project
```

## From two project directories

Use `--dir-a` and `--dir-b` to compare a run from one project or checkout with a run from a different one. Each option sets the directory for one run: its history, cache, config and params.

```bash
nextflow plugin nf-diff:diff runA runB \
  --dir-a=/path/to/checkout-v1 \
  --dir-b=/path/to/checkout-v2
```

- If you do not give `--dir-a` or `--dir-b`, that run uses `--dir`.
- You cannot use these options with `--last`, because `--last` needs a single history.

## When the Nextflow files moved

`nf-diff` finds three things from the project directory. Each one can be somewhere else.

| File | Used for | Default | Override |
| --- | --- | --- | --- |
| `.nextflow/` | The run history and task cache | `$NXF_CACHE_DIR`, else `<dir>/.nextflow` | `--cache-dir` |
| `nextflow.config` | The Configuration layer | `<dir>/nextflow.config` | `--config` |
| `.nextflow.log` | The Nextflow version, when there is no lineage store | The run's `-log`, else `$NXF_LOG_FILE`, else `<dir>/.nextflow.log` | `--log` |

```bash
nextflow plugin nf-diff:diff run_one run_two \
  --cache-dir=/backup/project/.nextflow \
  --config=/backup/project/nextflow.config \
  --log=/backup/project/.nextflow.log
```

- `--config` replaces `nextflow.config` only. The home config, the pipeline's own config for a remote pipeline, and the run's `-c` files and `-profile` still apply. A run launched with `-C` never read `nextflow.config`, so `--config` is ignored for it.
- `--log` also reads the rotated copies next to the file (`<file>.1`, `<file>.2`, and so on).
- Each option has `-a` and `-b` forms for one run, like `--dir-a` and `--dir-b`.
- The path must exist, or `nf-diff` stops with an error.
- If a `-c` file from the run's launch command no longer exists, the Configuration layer leaves it out and names it in its note.

## Runs that are no longer on disk

If a run is not in the local history, `nf-diff` looks for it in the central run archive. The pipeline must save the run to the archive when it finishes. See [Central run archive](../run-archive/).

## Compare only some processes

Use `--only` and `--exclude` to limit the comparison to the processes you care about. Both options take a comma-separated list of process-name globs.

```bash
# Compare the alignment processes, but not the index step
nextflow plugin nf-diff:diff --last --only='ALIGN:*' --exclude='*:INDEX'
```

- `--only` keeps only the processes that match.
- `--exclude` removes the processes that match. It applies after `--only`.
- `*` and `?` are wildcards. `*` also matches across `:` scopes.
