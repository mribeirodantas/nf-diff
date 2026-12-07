# Sample report: a real pipeline upgrade

`report.html` compares two runs of [nf-core/rnavar](https://nf-co.re/rnavar) on its `test` profile: release 1.2.3 (run A) and release 1.3.0 (run B). It is the second sample on the docs [Gallery](https://mribeirodantas.github.io/nf-diff/latest/gallery/).

The synthetic demo in [`../rich-report`](../rich-report/) is built to change every layer. This one shows what a real release upgrade looks like:

- Tool versions that changed, for example samtools 1.22.1 → 1.23.1 and MultiQC 1.33 → 1.35.
- Processes added and removed when the recalibration stats moved into a subworkflow.
- Process wiring read from the lineage store, so it is exact.
- Changed outputs, inputs and logs of each matched task (`--diff-all`). To keep the file small, line diffs show at most 100 lines of each output and 50 of each log.

## Regenerate it

Do this for each nf-diff release, so the sample shows the current report:

```bash
NF_DIFF_VERSION=1.0.0 ./run-compare.sh
```

You need Nextflow 26.10 or later and Docker. The two pipeline runs take about 10–15 minutes each. See the comments in [`run-compare.sh`](run-compare.sh) for the other settings.

The pipelines run in `/tmp/nf-diff-samples/rnavar-upgrade`, not in this folder. The report shows work-directory and launch paths, so the script refuses to run under your home directory.
