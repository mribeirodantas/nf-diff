---
title: Dual run
description: Run the pipeline twice in the same CI job, then compare the two runs.
---

With this pattern, one job runs the pipeline two times and compares the runs. You do not manage a cache.

Use it when your test runs are fast. Typical uses:

- Run the `main` branch and the PR branch.
- Run the same code with two parameter sets.

## How it works

1. Check out the PR branch into `pr-branch/`.
2. Check out `main` into `baseline-branch/`.
3. Run the pipeline in each folder.
4. Run `nf-diff` with `dir-a` and `dir-b`. Each run has its own `.nextflow/` history.

## Workflow

```yaml title=".github/workflows/pr-diff.yml"
name: PR nf-diff Check (Dual Run)

on:
  pull_request:
    branches: [main]

permissions:
  contents: read
  pull-requests: write

jobs:
  diff:
    runs-on: ubuntu-latest
    steps:
      - name: Checkout PR branch
        uses: actions/checkout@v4
        with:
          path: pr-branch

      - name: Checkout baseline (main)
        uses: actions/checkout@v4
        with:
          ref: main
          path: baseline-branch

      - name: Set up Nextflow
        uses: nf-core/setup-nextflow@v2

      - name: Enable Nextflow lineage
        run: |
          printf '%s\n' 'lineage.enabled = true' > baseline-branch/lineage.config
          printf '%s\n' 'lineage.enabled = true' > pr-branch/lineage.config

      # Run baseline
      - name: Run baseline on main
        run: |
          cd baseline-branch
          nextflow run main.nf -profile test -c lineage.config --outdir results_baseline

      # Run PR
      - name: Run PR version
        run: |
          cd pr-branch
          nextflow run main.nf -profile test -c lineage.config --outdir results_pr

      # Compare cross-directory runs
      - name: Run nf-diff
        uses: mribeirodantas/nf-diff@main
        with:
          setup-java: 'false'
          setup-nextflow: 'false'
          dir-a: baseline-branch
          dir-b: pr-branch
          published-a: baseline-branch/results_baseline
          published-b: pr-branch/results_pr
          format: md
          comment-pr: 'true'
          fail-on-change: 'false'   # Set to 'true' if any change should fail CI
```

To fail the PR check when the runs differ, set `fail-on-change: 'true'`.

## Next steps

- [Collect logs on failure](../failure-logs/)
- [GitHub Action reference](../../reference/github-action/)
