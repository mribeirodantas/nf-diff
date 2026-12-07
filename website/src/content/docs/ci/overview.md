---
title: Use nf-diff in CI
description: Run nf-diff on pull requests with the GitHub Action, and choose a workflow pattern.
---

This repository has a composite GitHub Action (`action.yml`). It runs the `nf-diff:diff` command in a workflow, and it can post the report as a PR comment.

For a working example, see the [`nf-diff` workflow in demo-nf-pipeline](https://github.com/mribeirodantas/demo-nf-pipeline/pull/1).

## What the Action does

- It does **not** run your pipeline. Run the pipeline in an earlier step.
- It reads `.nextflow/history` and the `.nextflow/cache/` database from those runs.
- It turns on `diff-all` by default. It compares task outputs, logs and process wiring when the work directories exist. To turn this off, set `diff-all: 'false'`.

For all inputs and outputs, see [GitHub Action reference](../../reference/github-action/).

## Choose a pattern

| | [Cache-backed baseline](../cache-backed-baseline/) | [Dual run](../dual-run/) |
| --- | --- | --- |
| Recommended | Yes | |
| Pipeline runs for each PR | One | Two |
| Baseline | Cached run from `main` | New run from `main` |
| Needs a cache | Yes | No |
| Best for | Most pipelines | Fast test runs, or two parameter sets |

## Turn on lineage

Lineage is optional, but it gives better data.

- With a `.lineage` store, `nf-diff` reads authoritative process wiring and runtime metadata from it.
- Without one, `nf-diff` uses the work directories where necessary.

Both example workflows turn on lineage for you. For a different workflow:

1. Create a config file, for example `lineage.config`:

   ```groovy title="lineage.config"
   lineage.enabled = true
   ```

2. Pass it to each `nextflow run` with `-c lineage.config`.

:::caution
The Action cannot create lineage data after the pipeline finishes. If you cache the baseline, cache the `.lineage` folder together with `.nextflow`. Then the PR run has the baseline lineage store.
:::

## Collect logs when a run fails

If a step fails, see [Collect logs on failure](../failure-logs/). It uploads the Nextflow logs and links to them in a PR comment.
