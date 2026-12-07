#!/usr/bin/env bash
#
# Regenerate the nf-diff "real pipeline upgrade" sample report.
#
# Runs nf-core/rnavar twice with its test profile, release A then release B,
# from one launch directory, then compares the two runs with nf-diff and
# writes report.html next to this script. The docs Gallery shows that report.
#
#   NF_DIFF_VERSION=1.0.0 ./run-compare.sh
#
# Settings (environment variables):
#   NF_DIFF_VERSION  nf-diff release to render with (required). Runs
#                    `nf-diff@<version>:diff` from the plugin registry, which
#                    needs Nextflow 26.10 or later.
#   RNAVAR_A         rnavar release for run A (default 1.2.3).
#   RNAVAR_B         rnavar release for run B (default 1.3.0).
#   RUN_DIR          where the pipelines run (default /tmp/nf-diff-samples/
#                    rnavar-upgrade). The report shows work-directory and
#                    launch paths, so keep it outside your home directory.
#                    It is deleted and recreated on every run.
#
# Prereqs: a `nextflow` binary on PATH (26.10+) and Docker running. Each
# pipeline run takes about 10-15 minutes on a laptop.

set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

: "${NF_DIFF_VERSION:?set NF_DIFF_VERSION to the nf-diff release to render with, e.g. 1.0.0}"
RNAVAR_A="${RNAVAR_A:-1.2.3}"
RNAVAR_B="${RNAVAR_B:-1.3.0}"
RUN_DIR="${RUN_DIR:-/tmp/nf-diff-samples/rnavar-upgrade}"

case "$RUN_DIR" in
  "$HOME"|"$HOME"/*)
    echo "rnavar-upgrade: RUN_DIR is under your home directory; its path would appear in the published report." >&2
    exit 2
    ;;
esac

# A private Nextflow home, so the pipeline clones and the plugin live under
# RUN_DIR too (the report names the pipeline's config files), and the chosen
# plugin release is the one used.
export NXF_HOME="$RUN_DIR/.nxf-home"
unset NXF_PLUGINS_TEST_REPOSITORY

echo "rnavar-upgrade: preparing $RUN_DIR"
rm -rf "$RUN_DIR"
mkdir -p "$RUN_DIR"
cd "$RUN_DIR"
# Lineage gives nf-diff the exact process wiring of each run.
printf 'lineage.enabled = true\n' > lineage.config

run() {
  local rev="$1"
  echo "rnavar-upgrade: running nf-core/rnavar $rev"
  nextflow run nf-core/rnavar -r "$rev" -profile test,docker -c lineage.config \
    --outdir "results-$rev" -name "rnavar-${rev//./-}" -ansi-log false
}
run "$RNAVAR_A"
run "$RNAVAR_B"

echo "rnavar-upgrade: comparing with nf-diff $NF_DIFF_VERSION"
# Nearly all of the report is line diffs of changed outputs, inputs and logs.
# Shorter diffs keep the published file near 3 MB instead of 5 MB.
nextflow plugin "nf-diff@${NF_DIFF_VERSION}:diff" \
  "rnavar-${RNAVAR_A//./-}" "rnavar-${RNAVAR_B//./-}" \
  --diff-all --outputs-max-lines=100 --logs-max-lines=50 \
  --output="$HERE/report.html"

echo "rnavar-upgrade: done — open $HERE/report.html"
