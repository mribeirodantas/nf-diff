<h1><img src="assets/logo/nf-diff-logo-animated.svg" alt="nf-diff" height="72"></h1>

[![Nextflow](https://img.shields.io/badge/nextflow-%E2%89%A525.04.0-brightgreen.svg)](https://www.nextflow.io/)
[![CI](https://github.com/mribeirodantas/nf-diff/actions/workflows/ci.yml/badge.svg)](https://github.com/mribeirodantas/nf-diff/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/mribeirodantas/nf-diff?sort=semver&label=release)](https://github.com/mribeirodantas/nf-diff/releases/latest)
[![License](https://img.shields.io/github/license/mribeirodantas/nf-diff)](LICENSE)

**[Documentation site](https://mribeirodantas.github.io/nf-diff/)**

## Summary

> **Compare two Nextflow runs and see exactly what changed.**

`nf-diff` is a [Nextflow plugin](https://www.nextflow.io/docs/latest/plugins.html) that adds a `diff` CLI verb. Point it at two runs from your local run history — or just say `--last` — and it reconstructs both entirely from Nextflow's own history and cache (no re-execution) and renders a self-contained HTML report of everything that changed between them.

```bash
nextflow plugin nf-diff:diff --last
```

## What it compares

| Layer | Answers |
|-------|---------|
| **Metadata** | Were the runs launched differently? |
| **Parameters** | Which flags & `-params-file` values differ (tagged by source)? |
| **Configuration** | Did the resolved `nextflow.config` change (profiles applied)? |
| **Processes** | Which processes gained or lost tasks? |
| **Software & versions** | Did a container image or Conda pin change? |
| **Tasks** | Per-task status, exit code, script, resources, usage. |
| **Failures** | What failed, and is it new / resolved / persistent? |
| **Performance** | Did any task get slower or heavier (`--perf-threshold`)? |
| **Efficiency** | Was any process over- or under-provisioned? |
| **Outputs** *(`--diff-outputs`)* | Did the files each task produced actually change (line-level)? |
| **Published outputs** *(`--published-a` / `--published-b`)* | Did the durable published result trees (`outdir` / `publishDir`) change, even after the work dirs are gone? |
| **Logs** *(`--diff-logs`)* | Why did a task's exit code change (stdout/stderr diff)? |
| **DAG / wiring** *(`--diff-dag`)* | Was the pipeline rewired (edges added/removed)? |

By default the report highlights **meaningful** changes and treats always-differing fields (run name, session id, launch time, cache hash, wall time, resource usage) as context. Use `--verbose` to flag everything. See **[Comparison layers](https://mribeirodantas.github.io/nf-diff/latest/concepts/layers/)** for what each layer detects.

## Output

A single, standalone HTML document — inline CSS/JS/SVG, light/dark theme, works offline (only its fonts load from Google Fonts / jsDelivr) — that you can open in a browser or email to a colleague. It's one long page with a sticky section sidebar and word-level unified or split diffs, and the performance page leads with an A → B arrow plot of the biggest movers. Run A is always blue and Run B orange, a colour-blind-safe pair. For CI and scripting, `--format=json` and `--format=md` emit the same comparison, and `--fail-on-change` turns any difference into a non-zero exit code.

## Get Started

Use the published plugin directly with Nextflow, or configure the local repository described below when testing an unpublished build.

- **Nextflow** `>= 25.04.0`, **Java** 17+
- Two runs present in the local `.nextflow/history` of the project you're inspecting, or saved in the [central run archive](https://mribeirodantas.github.io/nf-diff/latest/guides/run-archive/)

### Comparing after you delete `work/`

To compare a run after its work directory or project is deleted, have `nf-diff` save each run when it finishes. Load the plugin in the pipeline and set `diff.archive.enabled = true` (with `mode = 'complete'` to keep task outputs and logs). This doesn't need Nextflow's data lineage. See [Central run archive](https://mribeirodantas.github.io/nf-diff/latest/guides/run-archive/).

## Examples

```bash
# Compare the two most recent runs
nextflow plugin nf-diff:diff --last

# Compare two runs by name (or session-id prefix)
nextflow plugin nf-diff:diff tender_euler happy_curie

# Emit Markdown for a PR comment
nextflow plugin nf-diff:diff --last --format=md --output=diff.md

# Emit software and reported tool version changes for a changelog
nextflow plugin nf-diff:diff --last --format=md --section=software --output=software-changes.md

# Include reported tool versions in JSON and the change verdict
nextflow plugin nf-diff:diff --last --format=json --diff-versions --fail-on-change

# CI gate: fail if anything meaningful changed
nextflow plugin nf-diff:diff --last --fail-on-change
```

## GitHub Action for CI

`nf-diff` includes a composite GitHub Action to compare runs on Pull Requests and post rich Markdown summary comments:

The GitHub Action enables `diff-all` by default, so it compares task outputs, logs, and DAG wiring when the required work directories are available. Set `diff-all: 'false'` to disable this behavior.

For working examples, see PR [#1](https://github.com/mribeirodantas/demo-nf-pipeline/pull/1) in the [`nf-diff` workflow in demo-nf-pipeline](https://github.com/mribeirodantas/demo-nf-pipeline).

```yaml
- name: Compare PR run with baseline
  uses: mribeirodantas/nf-diff@v1
  with:
    last: 'true'
    format: md
    comment-pr: 'true'
```

`@v1` follows every 1.x release of the Action. It runs the latest nf-diff plugin release; to pin one, add `plugin-version: '1.0.0'` (needs Nextflow 26.10 or later).

See **[Use nf-diff in CI](https://mribeirodantas.github.io/nf-diff/latest/ci/overview/)** for complete workflows, including the **cache-backed baseline pattern** that compares PR runs against `main` without running the pipeline twice.

> **Local / unpublished builds:** run `make dev-repo` and
> `export NXF_PLUGINS_TEST_REPOSITORY="file://$PWD/build/plugin-repo/plugins.json"`
> first, then invoke the **bare id** `nf-diff:diff`. See
> [Installation](https://mribeirodantas.github.io/nf-diff/latest/getting-started/installation/) for details.

## Documentation

The full documentation is published at **[mribeirodantas.github.io/nf-diff](https://mribeirodantas.github.io/nf-diff/latest/)**. Its Markdown source is in [`website/src/content/docs/`](website/src/content/docs/).

- **[Getting started](https://mribeirodantas.github.io/nf-diff/latest/getting-started/quickstart/)**: installation and a first comparison.
- **[Guides](https://mribeirodantas.github.io/nf-diff/latest/guides/choose-runs/)**: choose runs, compare files, and the central run archive.
- **[Continuous integration](https://mribeirodantas.github.io/nf-diff/latest/ci/overview/)**: the GitHub Action and workflow patterns.
- **[Reference](https://mribeirodantas.github.io/nf-diff/latest/reference/cli/)**: every CLI option, report formats, and Action inputs and outputs.
- **[Concepts](https://mribeirodantas.github.io/nf-diff/latest/concepts/layers/)**: comparison layers, meaningful changes, how it works, and [limitations](https://mribeirodantas.github.io/nf-diff/latest/concepts/limitations/).
- **[Development](https://mribeirodantas.github.io/nf-diff/latest/development/build/)**: build, test, and release.

## License

`nf-diff` is licensed under the [Apache License 2.0](LICENSE).
