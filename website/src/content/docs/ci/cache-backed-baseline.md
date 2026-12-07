---
title: Cache-backed baseline
description: Run the pipeline one time on each PR, and compare it with a cached baseline run from main.
---

With this pattern, the pipeline runs only **one time** for each PR. `nf-diff` compares that run with a baseline run from the latest `main`.

This is the recommended pattern. It saves time and compute, and it keeps baseline files out of your Git repository.

## How it works

1. A push to `main` starts the `update-baseline.yml` workflow.
   - It runs your test dataset.
   - It saves `.nextflow`, `.lineage` and `baseline-results` to the GitHub Actions cache, with the key `nf-baseline-${{ github.sha }}`.
2. A PR starts the `pr-diff.yml` workflow.
   - It restores the cached `.nextflow` history with `restore-keys: nf-baseline-`.
3. Nextflow runs the PR code in the same workspace.
   - The PR run becomes the latest run in `.nextflow/history`.
4. `nf-diff` runs with `last: 'true'`.
   - It compares the restored baseline (one run back) with the PR run (the latest run).
   - It also compares `baseline-results` with `pr-results`.

## Step 1: save the baseline on `main`

```yaml title=".github/workflows/update-baseline.yml"
name: Update Baseline Run

on:
  push:
    branches: [main]
  workflow_dispatch:

jobs:
  build-baseline:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4

      - name: Set up Nextflow
        uses: nf-core/setup-nextflow@v2

      - name: Enable Nextflow lineage
        run: printf '%s\n' 'lineage.enabled = true' > lineage.config

      - name: Run baseline pipeline
        run: |
          nextflow run main.nf -profile test -c lineage.config --outdir baseline-results

      - name: Cache baseline run and outputs
        uses: actions/cache/save@v4
        with:
          path: |
            .nextflow
            .lineage
            baseline-results
          key: nf-baseline-${{ github.sha }}
```

## Step 2: compare each PR with the baseline

```yaml title=".github/workflows/pr-diff.yml"
name: PR nf-diff Check

on:
  pull_request:
    branches: [main]

permissions:
  contents: read
  pull-requests: write   # Required to post/update the PR comment

jobs:
  diff:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4

      - name: Set up Nextflow
        uses: nf-core/setup-nextflow@v2

      - name: Enable Nextflow lineage
        run: printf '%s\n' 'lineage.enabled = true' > lineage.config

      # 1. Fetch latest baseline from main
      - name: Restore baseline from main
        uses: actions/cache/restore@v4
        id: restore-baseline
        with:
          path: |
            .nextflow
            .lineage
            baseline-results
          key: nf-baseline-${{ github.sha }}
          restore-keys: |
            nf-baseline-

      # 2. Run pipeline with PR code
      - name: Run pipeline on PR
        run: |
          nextflow run main.nf -profile test -c lineage.config --outdir pr-results

      # 3. Compare PR run against baseline (only if baseline cache was restored)
      - name: Run nf-diff against baseline
        if: steps.restore-baseline.outputs.cache-matched-key != ''
        uses: mribeirodantas/nf-diff@main
        with:
          setup-java: 'false'       # Nextflow & Java already set up above
          setup-nextflow: 'false'
          last: 'true'              # Compares baseline (run 1 back) vs PR (latest run)
          published-a: baseline-results
          published-b: pr-results
          format: md
          comment-pr: 'true'        # Posts or updates a sticky comment on the PR
          upload-artifact: 'true'   # Uploads report as an artifact
```

The `nf-diff` step runs only if the cache restore found a baseline.

## Next steps

- [Collect logs on failure](../failure-logs/)
- [GitHub Action reference](../../reference/github-action/)
