---
title: Build and test
description: Build nf-diff from source, run the tests, and find your way around the code.
---

## Requirements

- **Java 17 or later** to run Gradle.
- **Java 21** to compile. If you do not have it, the build downloads it to `~/.gradle/jdks` the first time.

The project uses Gradle with the `io.nextflow.nextflow-plugin` build plugin.

## Make targets

The `Makefile` wraps the common tasks:

| Command | Effect |
| --- | --- |
| `make compile` | Compile the Groovy sources. |
| `make assemble` | Build the plugin distribution. |
| `make test` | Run the Spock tests. |
| `make check` | Run the full verification: compile, tests and checks. |
| `make dev-repo` | Build a local plugin repository, so Nextflow can find the plugin by its bare id. See [Installation](../../getting-started/installation/#run-from-a-local-build). |
| `make release` | Publish a release. See [Release](../release/). |
| `make clean` | Remove the build outputs. |

## Code layout

The source is in `src/main/groovy/io/seqera/nf/diff/`. Tests are in `src/test/groovy/` and use [Spock](https://spockframework.org/).

### Entry point and loading

| File | Purpose |
| --- | --- |
| `DiffPlugin.groovy` | Plugin entry point. Registers the `diff` command. |
| `DiffCommand.groovy` | Parses arguments and runs the comparison. |
| `RunLoader.groovy` | Reads the history and cache into a `RunSnapshot`. |
| `RunSnapshot.groovy` | Run-level metadata and tasks. |
| `TaskInfo.groovy` | One task record, with formatted and raw values. |

### Comparison

| File | Purpose |
| --- | --- |
| `RunComparator.groovy` | Comparison logic for all layers. |
| `CompareOptions.groovy` | Options for `RunComparator`: filters, thresholds and optional layers. |
| `CommandParams.groovy` | Resolves launch params from the CLI and `-params-file`, with their source. |
| `ConfigLoader.groovy` | Resolves the effective `nextflow.config`, with profiles and `-c`. |
| `GitProvenance.groovy` | Reads the git HEAD and dirty state of the working tree, for the config note. |
| `ProcessFilter.groovy` | Process-name globs for `--only` and `--exclude`. |
| `DiffResult.groovy` | The structured result of the comparison. |
| `LineDiff.groovy` | Line-level diff, for example for task scripts. |

### File layers

| File | Purpose |
| --- | --- |
| `OutputComparator.groovy` | `--diff-outputs`: compares task output files. |
| `PublishedComparator.groovy` | `--published-a`, `--published-b`: compares published results folders. |
| `FileContentComparator.groovy` | Shared size, SHA-256 and line-diff engine for files. |
| `LogComparator.groovy` | `--diff-logs`: compares task `.command.out`, `.command.err` and `.command.log`. |
| `DagComparator.groovy` | `--diff-dag`: rebuilds process wiring from the lineage store or work-directory symlinks. |
| `LineageStore.groovy` | `--diff-dag`: reads the `.lineage/` store. |

### Rendering

| File | Purpose |
| --- | --- |
| `Format.groovy` | Helpers to format values for people. |
| `HtmlReportRenderer.groovy` | Self-contained HTML report. |
| `JsonReportRenderer.groovy` | JSON report for machines. |
| `MarkdownReportRenderer.groovy` | Markdown report for PR comments. |

## Continuous integration

Each push and pull request to `main` runs `make check` on GitHub Actions, with JDK 17 and JDK 21. The workflow is `.github/workflows/ci.yml`.

The workflow uploads the test reports as build artifacts. You can debug a failed build without running it again locally.

## This documentation site

The site uses Astro and Starlight. The source is in `website/`.

- `.github/workflows/docs.yml` deploys it.
- That workflow publishes `/latest/` and the versioned snapshots to the `gh-pages` branch.
