---
title: GitHub Action reference
description: Inputs and outputs of the nf-diff composite GitHub Action.
---

The `mribeirodantas/nf-diff` composite Action runs the `nf-diff:diff` command in a GitHub Actions workflow. For workflow examples, see [Use nf-diff in CI](../../ci/overview/).

## Versions

Pin the Action to a major version tag, for example `mribeirodantas/nf-diff@v1`. The `v1` tag moves to each 1.x release, so you get fixes and new options, but no breaking changes.

The Action tag and the plugin version are separate:

- By default, the Action runs the latest nf-diff release from the plugin registry.
- To run one release, set `plugin-version`, for example `plugin-version: '1.0.0'`. This needs Nextflow 26.10 or later. With an older Nextflow, the step fails and says so.

## Inputs

### Select runs

| Input | Default | Description |
| --- | --- | --- |
| `run-a`, `run-b` | — | Run names or session-id prefixes. Leave empty when you use `last`. |
| `last` | — | `true` compares the two latest runs. Any other value goes to `--last=<value>`, for example `2` or `2:1`. |
| `dir` | `.` | Project directory that holds `.nextflow/`. |
| `dir-a`, `dir-b` | — | Project directory for run A or run B. Falls back to `dir`. |

### Choose what to compare

| Input | Default | Description |
| --- | --- | --- |
| `only`, `exclude` | — | Process-name globs to keep or remove. |
| `diff-all` | `true` | Turn on all four work-directory layers: outputs, inputs, logs and process wiring. Needs the work directories. |
| `diff-outputs`, `diff-inputs`, `diff-logs`, `diff-dag` | `false` | Turn on one work-directory layer. Needs the work directories. |
| `diff-versions` | `false` | Compare reported tool versions. Confirmed differences count toward `fail-on-change`. |
| `versions-a`, `versions-b` | — | Merged reported versions YAML for either run. Supplying either enables version comparison and replaces discovery for that run. |
| `published-a`, `published-b` | — | Published results folder (`outdir` or `publishDir`) of run A or run B. |
| `perf-threshold` | — | Percentage change that flags a task metric. The plugin default is `25`. |
| `verbose` | `false` | Also flag fields that always change. |
| `extra-args` | — | Extra arguments, added to the end of the command as they are. |

### Report and result

| Input | Default | Description |
| --- | --- | --- |
| `format` | `md` | Report format: `md`, `html` or `json`. |
| `section` | — | Set to `software` for the focused software changelog; requires `format: md`. |
| `output` | `nf-diff-report.<ext>` | Report path. |
| `fail-on-change` | `false` | Fail the step (exit code `3`) if the runs are not identical. |
| `comment-pr` | `false` | Post the report as a PR comment. Use it with `format: md`. If the report is longer than GitHub's 65,536-character comment limit, the Action posts a short summary and an artifact link. |
| `github-token` | workflow token | Token that posts the PR comment. |
| `upload-artifact` | `true` | Upload the report as a workflow artifact. |
| `artifact-name` | `nf-diff-report` | Name of the uploaded artifact. |

### Setup

| Input | Default | Description |
| --- | --- | --- |
| `setup-java`, `setup-nextflow` | `true` | Install the JDK and Nextflow. Set to `false` if an earlier step installed them. |
| `java-version` | `17` | Temurin JDK version to install. |
| `nextflow-version` | — | Nextflow version to install. The Action also exports it as `NXF_VER`. |
| `plugin-version` | — | nf-diff release to run, for example `1.0.0`. Empty runs the latest release. Needs Nextflow 26.10 or later. |

## Outputs

| Output | Description |
| --- | --- |
| `report-path` | Path to the main report, relative to `dir`. |
| `html-report-path` | Path to the standalone HTML report, relative to `dir`. The Action writes it in the same run as the main report (`--output-html`), so the comparison runs once. With a plugin release older than that option, it runs the comparison a second time for the HTML. |
| `artifact-url` | Download URL of the uploaded report artifact. |
| `artifact-id` | ID of the uploaded report artifact. |
| `exit-code` | Exit code of the command: `0` for success, `3` if the runs differ and `fail-on-change` is set. |
| `identical` | `true` or `false`. Set only when `format: json`. |
