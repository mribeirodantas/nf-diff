#!/usr/bin/env bash
#
# Regenerate the nf-diff rich-report demo.
#
# Runs the demo pipeline twice from this directory — a `baseline` run and a
# `changed` run engineered to differ across every nf-diff report layer — then
# renders the standalone HTML report (and a JSON sibling) comparing the two.
#
# The two runs differ in:
#   * parameters & options   (profile, aligner, tool tags, resources)
#   * resolved configuration (ALIGN cpus/memory, per-process containers)
#   * software & versions    (ALIGN + QC images swapped; MARKDUP added)
#   * process topology + DAG (MARKDUP inserted: ALIGN→QC becomes ALIGN→MARKDUP→QC)
#   * performance            (ALIGN sleeps longer in the changed run)
#   * failure rollup         (sampleB's QC gate exits 1 in the changed run)
#   * outputs (--diff-outputs) and logs (--diff-logs)
#
# Prereqs: a `nextflow` binary on PATH, Docker running, and a local plugin repo
# built from the repo root (`make dev-repo`). The image tags referenced in
# nextflow.config are ordinary biocontainers/wave images — pulled on first use.
#
# The docs Gallery shows this report, so regenerate it for each release with
# the published plugin instead of a local build:
#
#   NF_DIFF_VERSION=1.0.0 ./run-demo.sh
#
# That runs `nf-diff@<version>:diff` from the plugin registry, which needs
# Nextflow 26.10 or later, and needs no `make dev-repo`.

set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$HERE/../.." && pwd)"

if [[ -n "${NF_DIFF_VERSION:-}" ]]; then
  # A published release, from the plugin registry.
  PLUGIN="nf-diff@${NF_DIFF_VERSION}:diff"
  unset NXF_PLUGINS_TEST_REPOSITORY
else
  # The local build, resolved by its bare id from the dev repo.
  PLUGIN="nf-diff:diff"
  : "${NXF_PLUGINS_TEST_REPOSITORY:=file://$REPO_ROOT/build/plugin-repo/plugins.json}"
  export NXF_PLUGINS_TEST_REPOSITORY
fi
# Hermetic plugin home so the chosen plugin is always the one used.
export NXF_HOME="$REPO_ROOT/build/nxf-home-demo"

cd "$HERE"

echo "demo: cleaning previous run state"
rm -rf .nextflow* work .lineage report.html report.json

# Nextflow caches extracted plugins by version under NXF_HOME, so a rebuilt
# plugin with an unchanged version is ignored. Drop the extracted copy so this
# run always picks up the freshly assembled `make dev-repo` build.
rm -rf "$NXF_HOME/plugins/nf-diff-"*

echo "demo: run A (baseline)"
nextflow run main.nf -profile baseline

echo "demo: run B (changed)"
# The changed run intentionally fails one QC task (errorStrategy 'ignore' keeps
# the run going), so its exit status is non-zero; don't let that abort the demo.
nextflow run main.nf -profile changed || true

echo "demo: rendering HTML report (all opt-in layers)"
nextflow plugin "$PLUGIN" --last --diff-outputs --diff-logs --diff-dag --output=report.html

echo "demo: rendering JSON report"
nextflow plugin "$PLUGIN" --last --diff-outputs --diff-logs --diff-dag --format=json --output=report.json

echo "demo: done — open $HERE/report.html"
