---
title: Collect logs on failure
description: Upload Nextflow logs as an artifact and link them in a PR comment when a pipeline run fails in CI.
---

`nf-diff` reads a run after it finishes. It does not run your pipeline. If a `nextflow run` step or the diff step fails, Nextflow's own logs are the most useful data for debugging.

Add the steps below to your PR workflow. They run **only when a step fails**. They do these three things:

1. Collect the top-level `.nextflow.log`, and the `.command.log`, `.command.err` and `.command.out` of each task.
2. Upload the logs as an artifact that you can download.
3. Post a PR comment that links to the artifact. On later failures, the step updates the same comment.

## Steps

```yaml
      # On failure, collect logs and upload as a downloadable artifact
      - name: Collect logs on failure
        if: failure()
        run: |
          mkdir -p pipeline-logs
          # Top-level Nextflow log
          cp -f .nextflow.log pipeline-logs/ 2>/dev/null || true
          # Per-task command logs, flattened with the work hash in the filename
          find work -type f \( -name '.command.log' -o -name '.command.err' -o -name '.command.out' \) 2>/dev/null | while read -r f; do
            hash=$(basename "$(dirname "$f")")
            cp -f "$f" "pipeline-logs/${hash}_$(basename "$f")"
          done

      - name: Upload logs artifact
        if: failure()
        id: upload-logs
        uses: actions/upload-artifact@v4
        with:
          name: pipeline-logs-${{ github.run_id }}
          path: pipeline-logs
          if-no-files-found: warn
          retention-days: 14

      # On failure, post/update a sticky PR comment linking to the logs
      - name: Comment on PR with failure logs link
        if: failure() && github.event_name == 'pull_request'
        uses: actions/github-script@v7
        with:
          script: |
            const runUrl = `${context.serverUrl}/${context.repo.owner}/${context.repo.repo}/actions/runs/${context.runId}`;
            const artifactUrl = `${{ steps.upload-logs.outputs.artifact-url }}`;
            const marker = '<!-- nf-diff-failure -->';
            const body = [
              marker,
              '### ❌ nf-diff pipeline run failed',
              '',
              'The pipeline run on this PR did not complete, so no baseline diff could be produced.',
              '',
              `📦 **Logs:** \`pipeline-logs-${context.runId}\`` +
                (artifactUrl ? ` — [download](${artifactUrl})` : ''),
              `🔎 **Run summary:** [view logs & artifacts](${runUrl})`,
            ].join('\n');
            const { data: comments } = await github.rest.issues.listComments({
              owner: context.repo.owner,
              repo: context.repo.repo,
              issue_number: context.issue.number,
            });
            const existing = comments.find(c => c.body && c.body.includes(marker));
            if (existing) {
              await github.rest.issues.updateComment({
                owner: context.repo.owner,
                repo: context.repo.repo,
                comment_id: existing.id,
                body,
              });
            } else {
              await github.rest.issues.createComment({
                owner: context.repo.owner,
                repo: context.repo.repo,
                issue_number: context.issue.number,
                body,
              });
            }
```

## How the steps work

- **`if: failure()`** is on all three steps. They add nothing to a successful run.
- **`id: upload-logs`** is on the upload step. The comment step uses it to link to the artifact with `steps.upload-logs.outputs.artifact-url`.
- **Task log names** start with the work-directory hash. This keeps the names different when all logs are in one folder.

## Pipeline in a subfolder

If your pipeline runs in a subfolder, change two values:

1. Set `working-directory:` on the collect step.
2. Set the upload `path:` to the logs in that subfolder, for example `demo/pipeline-logs`.

This repository's own dogfood workflow runs in `demo/` and uses this setup.
