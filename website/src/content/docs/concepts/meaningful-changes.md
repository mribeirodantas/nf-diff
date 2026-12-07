---
title: Meaningful changes
description: Which fields nf-diff treats as context by default, why the cache hash is one of them, and what --verbose changes.
---

Some fields always differ between two separate runs. If `nf-diff` flagged them, every comparison would show changes. For this reason, the report has two modes.

| Mode | Flag | What it flags |
| --- | --- | --- |
| Meaningful changes | Default | Only changes that can affect what ran |
| Everything | `--verbose` (or `-v`, `--all`) | All fields, including the fields that always change |

The verdict, and `--fail-on-change`, follow the mode.

## Fields shown as context

By default, the report shows these fields, but does not flag them as changes.

### Run and task fields

- Run name.
- Session id.
- Launch time.
- Work directory.
- Wall-clock time.
- Measured resource usage.
- Number of tasks served from the cache.
- The cache hash of each task.

### Launch options

These options often differ, but do not change what ran:

- `-name`
- `-resume`
- `-ansi-log`
- `-with-tower`
- `-with-weblog`
- `-bg`

## Why the cache hash is context

Nextflow adds the session UUID of the run to every task hash. Two separate runs always have different hashes for every task, even when the script, inputs and container are the same.

- A hash change alone does not change the verdict.
- `nf-diff` counts these tasks as the **recompute count**. See [Cache reuse](../layers/#cache-reuse).
- With `--verbose`, `nf-diff` flags the hash like the other context fields.

## Performance regressions

By default, performance regressions are for information only. They come from fields that change between runs.

With `--verbose`, those fields become meaningful. A flagged regression then makes the runs "not identical".
