---
title: Installation
description: Requirements for nf-diff, and how to run it from the plugin registry or from a local build.
---

`nf-diff` is a Nextflow plugin. You do not install it by hand. Nextflow downloads it the first time you run the `diff` command.

## Requirements

- **Nextflow** `>= 25.04.0`.
- **Java** 17 or later, as your Nextflow version requires.
- **Two runs** to compare. Each run must be in one of these places:
  - The local `.nextflow/history` of the project.
  - The [central run archive](../../guides/run-archive/).

## Run from the plugin registry

When the plugin is in the [Nextflow plugin registry](https://www.nextflow.io/docs/latest/plugins.html), Nextflow resolves it automatically:

```bash
nextflow plugin nf-diff:diff <runA> <runB>
```

## Run from a local build

Use a local build when the plugin is not yet published, or to test a change.

1. Build a local plugin repository:

   ```bash
   make dev-repo
   ```

2. Tell Nextflow to use that repository:

   ```bash
   export NXF_PLUGINS_TEST_REPOSITORY="file://$PWD/build/plugin-repo/plugins.json"
   ```

3. Run the command with the bare plugin id:

   ```bash
   nextflow plugin nf-diff:diff <runA> <runB>
   ```

:::caution[Use the bare id `nf-diff:diff`]
Do not pin a version on the command line.

- Nextflow's `plugin` command finds the plugin by its bare id.
- `nf-diff@<version>:diff` starts the plugin, then fails with `Cannot find target plugin: nf-diff@<version>`.
- The `dev-repo` step gives the bare id a source that advertises the plugin's version.

This rule applies only to the `nextflow plugin` command. In a `plugins { }` block you pin a version, as for any other plugin.
:::

## Next step

Go to the [Quickstart](../quickstart/) to compare your first two runs.
