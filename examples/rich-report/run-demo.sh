#!/usr/bin/env bash
#
# Regenerate the nf-diff rich-report demo.
#
# Runs the demo pipeline twice — a `baseline` run and a `changed` run
# engineered to differ across every nf-diff report layer — then renders the
# standalone HTML report (and a JSON sibling) comparing the two, next to this
# script.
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
#
# Settings (environment variables):
#   RUN_DIR  where the pipeline runs (default /tmp/nf-diff-samples/rich-report).
#            The report shows work-directory and launch paths, so keep it
#            outside your home directory. It is deleted and recreated on
#            every run.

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
RUN_DIR="${RUN_DIR:-/tmp/nf-diff-samples/rich-report}"
case "$RUN_DIR" in
  "$HOME"|"$HOME"/*)
    echo "demo: RUN_DIR is under your home directory; its path would appear in the published report." >&2
    exit 2
    ;;
esac
# Hermetic plugin home so the chosen plugin is always the one used. It lives
# under RUN_DIR, which is recreated below, so a rebuilt plugin with an
# unchanged version is never shadowed by an older extracted copy.
export NXF_HOME="$RUN_DIR/.nxf-home"

echo "demo: preparing $RUN_DIR"
rm -rf "$RUN_DIR"
mkdir -p "$RUN_DIR"
cp "$HERE/main.nf" "$HERE/nextflow.config" "$RUN_DIR/"
rm -f "$HERE/report.html" "$HERE/report.json"
cd "$RUN_DIR"

echo "demo: run A (baseline)"
nextflow run main.nf -profile baseline

echo "demo: run B (changed)"
# The changed run intentionally fails one QC task (errorStrategy 'ignore' keeps
# the run going), so its exit status is non-zero; don't let that abort the demo.
nextflow run main.nf -profile changed || true

echo "demo: rendering HTML report (all opt-in layers)"
nextflow plugin "$PLUGIN" --last --diff-outputs --diff-logs --diff-dag --output="$HERE/report.html"

echo "demo: rendering JSON report"
nextflow plugin "$PLUGIN" --last --diff-outputs --diff-logs --diff-dag --format=json --output="$HERE/report.json"

echo "demo: done — open $HERE/report.html"
