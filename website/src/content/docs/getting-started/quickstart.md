---
title: Quickstart
description: Compare two Nextflow runs with nf-diff and open the report.
---

This page shows how to compare two runs and read the result.

## Compare your two latest runs

1. Go to the project directory that holds the `.nextflow/` folder.
2. Run the command:

   ```bash
   nextflow plugin nf-diff:diff --last
   ```

3. Open `nf-diff-report.html` in a browser.

`nf-diff` does not run your pipeline again. It reads the run data that Nextflow already keeps in `.nextflow/`.

## Read the terminal summary

The command prints a short summary and writes the full report to disk:

```
nf-diff: comparison complete
  Run A : tender_euler (3a8c1f2e)  (42 tasks)
  Run B : happy_curie (9f2b7d10)  (42 tasks)
  Diff  : 3 changed, 0 only-in-B, 0 only-in-A, 39 unchanged
  Mode  : meaningful changes only (use --verbose for all fields)
  Report: /path/to/nf-diff-report.html (html)
```

- **Run A** is the older run. **Run B** is the newer run.
- **Diff** counts the tasks in each state.
- **Mode** tells you if the report shows only meaningful changes, or all fields. See [Meaningful changes](../../concepts/meaningful-changes/).

## Compare two named runs

1. List the runs in the project:

   ```bash
   nextflow log
   ```

2. Give two run names, or two session-id prefixes:

   ```bash
   nextflow plugin nf-diff:diff tender_euler happy_curie
   ```

## Common tasks

| Task | Command |
| --- | --- |
| Compare the two latest runs | `nextflow plugin nf-diff:diff --last` |
| Compare two runs by name | `nextflow plugin nf-diff:diff tender_euler happy_curie` |
| Write a Markdown report for a PR comment | `nextflow plugin nf-diff:diff --last --format=md --output=diff.md` |
| Fail a CI step if anything meaningful changed | `nextflow plugin nf-diff:diff --last --fail-on-change` |
| Also compare the files that each task wrote | `nextflow plugin nf-diff:diff --last --diff-outputs` |

## Next steps

- [Choose runs to compare](../../guides/choose-runs/): other ways to select runs.
- [Compare files](../../guides/compare-files/): compare outputs, inputs, logs and published results.
- [CLI options](../../reference/cli/): every option.
- [Gallery](../../gallery/): a full sample report.
