---
title: Release
description: Publish a new nf-diff version to the Nextflow plugin registry.
---

Releases go to the [Nextflow plugin registry](https://registry.nextflow.io/). You push a version tag, and `.github/workflows/release.yml` does the rest.

## Version numbers

Between releases, `build.gradle` has the *next* version with a `-dev` suffix, for example `0.9.7-dev`.

This makes sure that a local build never has the same version number as a published release. If they had the same number, Nextflow could use the registry copy in place of the local build. This would affect `make smoke` and the dogfood CI job, which find the plugin by its bare id.

## Make a release

1. In `build.gradle`, remove the `-dev` suffix from `version`. For example, change `0.9.7-dev` to `0.9.7`.
2. In `CHANGELOG.md`, move the Unreleased entries under the new version.
3. Commit the changes.
4. Tag the release and push the tag. The tag is the `build.gradle` version with a `v` prefix:

   ```bash
   git tag v0.9.7
   git push origin v0.9.7
   ```

5. Move the major version tag of the GitHub Action to the release, so `uses: mribeirodantas/nf-diff@v1` gets it. Skip this for a new major version's first pre-release.

   ```bash
   git tag -f v1 v1.0.0
   git push -f origin v1
   ```

   The release workflow runs only on full version tags (`v1.2.3`), so the moving tag does not start a release.

6. In `build.gradle`, set the next development version, for example `0.9.8-dev`. Commit the change.

## What the release workflow does

On a `v*` tag, the workflow:

1. Makes sure the tag matches the `version` in `build.gradle`. A tag can never publish the wrong artifact.
2. Makes sure the version does not end in `-dev`.
3. Runs `make check`.
4. Runs `make release`.

`make release` uses the API token in the `NPR_API_KEY` environment variable. In CI, a repository secret with the same name gives this value.

## One-time setup

1. In the Nextflow plugin registry, go to the **Access tokens** page and make a token.
2. In the GitHub repository, go to **Settings → Secrets and variables → Actions**.
3. Add the token as `NPR_API_KEY`.

To publish from your own computer, set the token before you run `make release`:

```bash
export NPR_API_KEY=<token>
make release
```
