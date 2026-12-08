# Changelog

All notable changes to `nf-diff` are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Fixed

- **Renames that also changed the tag or a file name are detected.** A
  process renamed together with its task tag, such as nf-core/rnavar's
  `REMOVE_UNKNOWN_REGIONS` → `REMOVEUNKNOWNREGIONS` (tag `genome` →
  `testdata.nf-core.rnavar`), showed as one process removed and an unrelated
  one added. Its tasks could not be paired by tag, the scripts then had to be
  identical, and Nextflow caches only the process's own (often one-line)
  script, where one changed file name made two lines count as nothing in
  common. Now tasks whose tags changed are paired by script similarity, the
  task's tag is masked like the process name, and a changed line counts by its
  character similarity. The existing rule that a near-identical script also
  needs a similar name still keeps processes that share only boilerplate apart.

### Changed

- **Readable wiring diagrams on large pipelines.** The Wiring section no longer
  shrinks a wide graph to the page width, which made labels unreadable. It
  shows the graph at its natural size in a scrolling box, with zoom buttons
  (Fit, 1:1, +/−), Ctrl/⌘ + scroll to zoom and drag to pan. Nodes are labelled
  by the process's own name, with its subworkflow on a second line (the prefix
  every process shares is dropped) and the full name in the tooltip. Clicking
  or hovering a process highlights everything upstream and downstream of it.
  On large graphs the Changes tab opens on a new **Changes only** view: the
  processes on changed edges stay, and runs of unchanged processes fold into
  one node each (click one to open the full graph).

## [1.0.0] - 2026-12-07

### Added

- **`plugin-version` input for the GitHub Action.** Pin the nf-diff release
  the Action runs, for example `plugin-version: '1.0.0'`. Empty (the default)
  still runs the latest release. Pinning needs Nextflow 26.10 or later, the
  first launcher that accepts `nf-diff@<version>:diff`; with an older one the
  step fails with a clear message. The docs now recommend
  `mribeirodantas/nf-diff@v1`, a tag that moves to each 1.x release.

- **Several report formats from one run.** `--output-html`, `--output-json`
  and `--output-md` write the report in that format as well as the main
  `--output`, from the same comparison. The GitHub Action uses `--output-html`
  for its HTML artifact, so it no longer runs the whole comparison twice; with
  `diff-all` (the default), every output file used to be hashed twice. With
  a plugin release older than this option, the Action falls back to two runs.
- **`--lineage-dir`, `--lineage-dir-a` and `--lineage-dir-b`.** Point `nf-diff`
  at the lineage store to read, for both runs or for one. The flag overrides
  the run's `lineage.store.location` and the default `.lineage/`, so a store
  that was moved, or copied down from remote storage, can still be used. The
  directory must exist.
- **Point `nf-diff` at Nextflow files that moved.** `--cache-dir` (the
  `.nextflow/` history and cache), `--config` (used in place of the project's
  `nextflow.config`) and `--log` (the Nextflow log, for the version), each with
  `-a`/`-b` forms for one run. Without them, `nf-diff` now honours Nextflow's
  own `NXF_CACHE_DIR`, `NXF_LOG_FILE` and the run's `-log` option.
- **Missing files are named.** A `-c` file from a run's launch command that
  no longer exists is listed in the Configuration layer's note instead of being
  skipped silently, and a run whose Nextflow version cannot be found says which
  log was searched.

### Changed

- **New look and logo.** The HTML report and the documentation site use the
  new nf-diff design system: a light ("Unified") and dark ("Phosphor") theme
  with flat, hairline surfaces, Mona Sans for text and Monaspace Argon for
  data. The report loads these fonts from Google Fonts and jsDelivr — its only
  network requests — and falls back to system fonts offline. The new wordmark
  — the Nextflow icon beside "nf±diff" set in Mona Sans — heads the report, the docs site and
  the README, and a matching favicon is embedded in the report. The header
  toggles use icons instead of emoji, and the report no longer embeds a
  background photo.
- **Colour-blind-safe run colours throughout the report.** Run A is blue and
  Run B orange everywhere — badges, bars, plots, "only in A/B" pills, DAG
  edges and text-diff lines — and every run mention carries its lettered
  badge, so the separate colour-blind palette toggle has been removed. Status
  uses green ✓ / red ✕ only alongside the words "succeeded" / "failed", and a
  run Nextflow marked as succeeded is shown as succeeded even when some of its
  tasks failed under `errorStrategy 'ignore'`.
- **Report reworked as one long page.** The sections are no longer paginated:
  the report scrolls top to bottom with a full-height sticky sidebar that
  highlights the section being read. The top bar centres both runs with the
  verdict beside them and shows the Nextflow icon next to the wordmark (the
  favicon is now the official Nextflow icon). The summary opens with a
  take-home sentence and a short note on what the report is and how to read
  it, then the run cards (tasks, processes, failed tasks and wall-clock time,
  with up/down change pills), a tasks-by-process grid (capped, with identical
  processes hidden behind a button) and a "what changed" table. Sidebar counts
  are amber with a warning sign. Every "About" note sits behind a button beside
  its heading and opens smoothly.
- **Word-level diffs, unified or split.** Config, task scripts and
  containers, outputs and logs share one diff view with a Unified / Split
  switch (remembered between visits; unified on phones) and highlight the
  changed words within each line. Unified lines wrap and stay right of the
  gutter; split lines do not wrap, and each side scrolls sideways.
- **Jump links and line numbers.** Each square in the summary's task grid
  links to its task (opening it), each process name to its row in Processes,
  and the performance plot's process and task labels do the same. Diffs show
  line numbers (a config key's position in the resolved config) and separate
  hunks with a "⋯" row, like a GitHub diff. Expandable rows use the same caret
  and Show / Hide button as folded groups, and the Unified / Split switch sits
  beside the first diff of each expanded task, output or log. Task names in
  Failures link to their task too.
- **Shorter, plainer text.** The summary opens with just the verdict and an
  icon; the explanatory paragraphs are gone. Section headings are larger with
  more space between sections, and each "About" note is a short bullet list.
  CLI flags, file names and paths in these notes are shown as inline code.
- **Version in the report.** The sidebar footer and the page footer show the
  nf-diff version that wrote the report, and the logo links to the homepage.
- **Lists instead of panels.** Tasks, outputs and logs are tables whose rows
  expand to show details; nothing is expanded by default, identical items are
  in a collapsed group at the end (the "hide unchanged" checkbox is gone), and
  logs keep their natural order instead of putting failures first. Metadata,
  config and process folds read "6 always differ" / "N identical" with a clear
  Show / Hide control. Processes describe software changes in words ("new tool
  version", "image rebuilt") and drop Wave image hashes. Performance pills name
  the run ("B 2.4× slower"). In the wiring diagram, processes only in B sit
  below the others so removed A edges stay visible.
- **Mobile layout.** On narrow screens the section nav moves behind a menu
  button in the top bar, tables turn into stacked row cards, and the
  performance page shows its values table instead of the plot.
- **Performance plot shows direction.** The diverging-bar chart is replaced by
  one plot per metric: an arrow from the Run A value to the Run B value on a
  shared log scale, grouped by process, with the label beside B giving the
  values and the fold change in words ("2.4× slower", "9.5× faster").
### Fixed

- **The lineage store is read once, and a partial read is reported.** The
  store was walked and parsed up to six times per diff (the environment and
  the wiring of each run). It is now read once into an index that every lookup
  shares. A store with more than 200,000 records is still read only in part,
  but the process-wiring note now says so (**Incomplete**) instead of calling
  the graph complete; before, only the log mentioned it.
- **Large line diffs no longer run out of memory.** The line diff built an
  n×m table, so raising `--outputs-max-lines` or `--logs-max-lines` to around
  20,000 exhausted a 512 MB heap, and 10,000 lines already took 5 s per file.
  It now trims the shared start and end and uses Myers' algorithm, whose cost
  grows with the number of changed lines instead: 100,000 lines with 400
  changes take about 0.5 s. When more than 2,000 lines differ, the changed
  block is shown whole and marked **block diff** (`approximate` in JSON).
- **A custom `lineage.store.location` is now honoured.** `nf-diff` only looked
  for the lineage store in `<launchDir>/.lineage`, so a run that stored its
  lineage elsewhere silently lost its authoritative process wiring and its
  Environment fields (Nextflow version, container engine, Wave, Fusion). The
  store is now found from the run's resolved config, including `-profile` and
  `-c`, and archived runs record the absolute path. A configured store that is
  missing, or on remote storage, is reported in the log and the wiring note.
- **The GitHub Action no longer fails on pull requests from forks.** GitHub
  gives those runs a read-only token, so `comment-pr` could not post and the
  step failed even though the report was produced. The action now warns and
  writes the report to the job summary instead.

## [0.9.7] - 2026-11-12

### Added

- **Compare each task's input files.** `--diff-inputs` (also part of
  `--diff-all`) follows the input links Nextflow staged into each matched
  task's work directory and compares the files they point at, so when a
  result changed you can see whether its inputs did. Inputs both runs took
  from the same file are unchanged without being read; the rest are compared
  like outputs, including line diffs and staged folders.

- **Gzipped outputs are compared by content.** `--diff-outputs` and
  `--published-a`/`-b` used to compare `.gz` files byte for byte, but `gzip`
  writes a timestamp and file name into its header, so identical results
  showed as changed (and failed `--fail-on-change`). Gzip and BGZF files
  (`.vcf.gz`, `.fastq.gz`, …) are now compared by decompressed content, and a
  changed gzipped text file gets a line diff of its decompressed text.

- **Renamed processes are matched instead of shown as removed + added.** When
  a process exists only in run A and another only in run B (e.g. `EXAMPLEFOO`
  → `EXAMPLE_FOO`), nf-diff now compares what they ran — task scripts, tags,
  task count, container/Conda environment and name similarity — and reports
  a match as one *renamed* process, with the evidence. Its tasks are then
  compared field by field across the rename in every layer. Turn it off
  with `--detect-renames=false`.

- **Nextflow version is compared even without a lineage store.** When a run
  has no `.lineage/` record, the Nextflow version and build are now recovered
  from the launch directory's rotated `.nextflow.log*` files, matched on both
  session id and run name so `-resume` runs stay distinct. Nextflow keeps only
  the ten most recent logs, so older runs still show no version row.

- **Ignore expected differences in outputs.** `--outputs-ignore=<globs>` leaves
  files that differ on every run by design (timestamped reports,
  `versions.yml`, `pipeline_info/`) out of `--diff-outputs` and
  `--published-a`/`-b`, so they no longer fail `--fail-on-change`. Patterns
  follow `.gitignore`-style rules; the report says how many files were skipped.

- **Numeric tolerance for text outputs.** `--numeric-tolerance=<x>` treats
  numbers in changed text files as equal when `|a − b| ≤ x × max(1, |a|, |b|)`,
  so floating-point noise (`0.30000000000000004` vs `0.3`) no longer counts as
  a change in outputs, published results or inputs, and line diffs show only
  real changes. Numbers inside identifiers (`chr1`) must still match exactly.

### Fixed

- **The HTML report now fits phone screens.** Below 820 px wide, the content
  area could grow as wide as its longest unbreakable value (a path, command
  or hash) and the overflow was clipped out of reach. It now always matches
  the screen width. Long values in tables and task headers wrap at every
  width. On narrow screens the run cards stack, tables use less padding, and
  side-by-side script/log diffs stack vertically.

- **Sub-second tasks no longer show as `+∞%` runtime regressions.** Nextflow
  times tasks with the container's `date`; in BusyBox-based images (many
  biocontainers) that has whole-second resolution, so a sub-second task records
  a `realtime` of `0` and any later non-zero reading looked like an infinite
  slowdown. A `realtime` change must now also be at least 1 s to be flagged.

## [0.9.6] - 2026-11-03

### Fixed

- **`nextflow plugin nf-diff:diff` works again on Nextflow 26.10.** Nextflow
  26.10 changed the plugin-command entry point from
  `exec(Launcher, String, String, List)` to `exec(String, String, List[, Map])`,
  so 0.9.5 failed immediately with *"Receiver class
  io.seqera.nf.diff.DiffPlugin does not define or inherit an implementation of
  the resolved method 'int exec(java.lang.String, java.lang.String,
  java.util.List, java.util.Map)'"*. `DiffPlugin` now implements
  `PluginExecAware` directly, declaring every signature instead of relying on
  the `PluginAbstractExec` trait (whose methods are fixed at compile time), so
  one build runs on 25.04 through 26.10.
- **The configuration layer resolves on Nextflow 26.10.** 26.10 moved
  `setOptions`/`setCmdRun`/`setUserConfigFiles`/`buildConfigObject` from
  `ConfigBuilder` to the new `ConfigCmdAdapter`. Without this fix, `diff` failed
  with *"ConfigBuilder.setOptions(nextflow.cli.CliOptions)"*. The adapter is
  now used when present, with a fallback to `ConfigBuilder` on older lines.

## [0.9.5] - 2026-10-11

### Fixed

- **`-resume` runs sharing a session id are now archived, resolved and enriched
  independently** ([#14](https://github.com/mribeirodantas/nf-diff/issues/14)).
  Archive entries are keyed `<sessionId>_<runName>` (legacy `<sessionId>.json`
  still readable), lineage environment and DAG edges are scoped to the named run,
  and passing a session id that spans several runs now asks for the run name
  instead of a longer session id.

### Added

- **CI: the nf-diff dogfood workflow now tests the PR's own plugin build**
  ([#38](https://github.com/mribeirodantas/nf-diff/issues/38)). The *Compare two
  demo runs* job used to resolve `nf-diff` from the public registry, so its PR
  comment showed the released plugin's behaviour rather than the code under
  review. It now builds the plugin from the checkout (`make dev-repo`), points
  `NXF_PLUGINS_TEST_REPOSITORY` at it for every later step (including the
  composite action), and fails unless the loaded plugin's classes are
  byte-identical to the build output. The action itself is unchanged.
- **CI: pipeline logs are uploaded as a downloadable artifact when the nf-diff
  dogfood workflow fails.** On failure, the workflow now collects the top-level
  `.nextflow.log` and each task's `.command.log`/`.command.err`/`.command.out`
  (flattened with the work-dir hash in the filename) and uploads them as the
  `pipeline-logs-<run_id>` artifact (14-day retention), making failed PR-diff
  runs easier to debug.

### Changed

- **`--help` now prints usage to stdout and exits `0`**
  ([#22](https://github.com/mribeirodantas/nf-diff/issues/22)). An explicit
  `-h`/`--help` used to be treated as a usage error (usage text on stderr, exit
  code `2`), so it looked like a failure in scripts and CI and could not be
  piped into a pager. Running the verb with no arguments at all is still a usage
  error (stderr, exit `2`) and now says so: `no arguments given: expected two
  run identifiers, or --last`. Scripts that relied on `--help` returning `2`
  will now see `0`.
- **A differing number of cached tasks no longer breaks the "identical"
  verdict** ([#20](https://github.com/mribeirodantas/nf-diff/issues/20)). The
  run-level *Cached tasks* row is now treated as context (like run name, session
  id and the per-task cache hash), so a run compared with its own `-resume` is
  reported identical and no longer trips `--fail-on-change` on that alone. The
  row is still shown, and `--verbose` still flags it.
- **`--last` offsets count finished runs only**
  ([#21](https://github.com/mribeirodantas/nf-diff/issues/21)). Runs still in
  progress or killed (no `OK`/`ERR` status in `.nextflow/history`) are skipped
  and logged, so `--last` no longer picks a live run whose cache is locked or a
  killed run with a partial task set. Failed (`ERR`) runs are still eligible.

### Fixed

=======
- **`--only`/`--exclude` now filter the run-level task counts**
  ([#13](https://github.com/mribeirodantas/nf-diff/issues/13)). "Task count",
  "Cached tasks" and "Distinct processes" were computed from every task, so
  changes in filtered-out processes still made the runs non-identical and
  tripped `--fail-on-change`. Under a filter they are computed from the
  filtered tasks and labelled "(filtered)".
- **Tasks sharing a name (retries, untagged tasks) are no longer silently
  dropped or mismatched.** Retried attempts are collapsed to the final attempt
  (earlier ones stay in the failure rollup, which now records each failure's
  `attempt`). A warning, shown in the log and in the HTML, Markdown and JSON
  reports, is raised when tasks have multiple attempts or when a process has
  several untagged tasks matched by submission index (set `tag` to match them
  reliably).
- **The configuration layer now loads a remote pipeline's own `nextflow.config`,
  applies CLI params, and honours `-C`.** Config for `nextflow run org/repo` is
  read from the local asset checkout (`~/.nextflow/assets`), `--params` and
  `-params-file` values are passed to `ConfigBuilder` so `params.*`-dependent
  expressions resolve to the run's values, and `-C` replaces the default config
  files. Each run's own commit clone (`.repos/<org>/<repo>/clones/<commit>`) is
  used when present, falling back to the legacy `assets/<org>/<repo>` checkout;
  when that checkout is on a different revision than the run's `-r`, the config
  note says so.
- **The config-provenance "different git revision" warning no longer fires on
  practically every comparison**
  ([#9](https://github.com/mribeirodantas/nf-diff/issues/9)). It compared each
  run's history `revisionId` with the git `HEAD` of `--dir`, but Nextflow
  records `commitId ?: scriptId` there: a hash of the script text for a local
  `nextflow run main.nf`, or a commit of the `~/.nextflow/assets` checkout for a
  remote pipeline, neither of which is a commit of the launch directory. Drift
  is now reported only when the recorded revision is a commit of that repository
  (checked with `git cat-file`) and differs from `HEAD`; other values are not
  treated as evidence of drift. The dirty-working-tree warning is unchanged.
  When both runs drifted to the same commit, the warning now names it once
  instead of implying the runs differ (`A: x, B: x`).
- **`--format=json` no longer crashes when a task metric grows from a zero
  baseline** ([#7](https://github.com/mribeirodantas/nf-diff/issues/7)). A
  metric going from `0` to a non-zero value (common for `peak_rss` on very short
  tasks) has an unbounded percentage change, internally `±Infinity`, which
  `JsonOutput` refuses to serialise, aborting the report with exit code 1. Such
  regressions are now emitted with `"pctDelta": null` and a new
  `"unbounded": true` flag (direction is still given by `"regression"`); finite
  deltas are unchanged and carry `"unbounded": false`.
- **The HTML regression chart no longer collapses to 1px bars when a delta is
  unbounded** ([#8](https://github.com/mribeirodantas/nf-diff/issues/8)). The
  chart was scaled by the largest absolute change, which became `Infinity`
  whenever a metric grew from a zero baseline, so every finite bar shrank to
  nothing and the unbounded bar became `NaN`. Scaling now uses finite deltas
  only, and unbounded ones are drawn at full length (still labelled
  `+∞%`/`−∞%`).
- **`--perf-threshold=0` no longer flags unchanged metrics**
  ([#19](https://github.com/mribeirodantas/nf-diff/issues/19)). A `0.0%` change
  was never below a zero threshold, so every unchanged metric was listed as a
  regression; `0` now means "flag any measurable change", as documented.
- **GitHub Action: the `format` input is case-insensitive**
  ([#23](https://github.com/mribeirodantas/nf-diff/issues/23)), matching the
  plugin. Previously `format: JSON` wrote the report to `nf-diff-report.html`
  (then overwritten by the HTML render) and left the `identical` output empty,
  and `format: Markdown` was posted to the PR as a fenced text block.
- **GitHub Action: the report artifact is no longer the whole working directory
  when the diff step fails early**
  ([#18](https://github.com/mribeirodantas/nf-diff/issues/18)). If the diff step
  never ran or exited before recording its report paths (e.g. missing
  `run-a`/`run-b`), the upload paths collapsed to `<dir>/`; the upload is now
  skipped in that case.
- **GitHub Action: user-provided inputs can no longer inject shell commands**
  ([PR #40](https://github.com/mribeirodantas/nf-diff/pull/40)). Values used by
  embedded Bash scripts are passed through environment variables, and command
  arguments are assembled as quoted arrays rather than interpolated into shell
  source.
- **GitHub Action: the sticky PR comment no longer overwrites unrelated
  comments** ([#11](https://github.com/mribeirodantas/nf-diff/issues/11)). It
  used `gh pr comment --edit-last`, which edits the token's most recent comment
  of any kind (e.g. a coverage bot's). The action now updates the latest comment
  carrying the `<!-- nf-diff -->` marker, and posts a new one if none is found
  or the update fails.
- **CI: the nf-diff dogfood workflow passes again**
  ([#10](https://github.com/mribeirodantas/nf-diff/issues/10)). A temporary
  forced task failure, added to exercise the failure log-collection steps, had
  been left in the demo pipeline, so the PR-diff check failed on every pull
  request.

## [0.9.1] - 2026-09-21

### Fixed

- Bump Gradle plugin version

## [0.9.0] - 2026-09-21

### Added

- **Central run archive for comparing runs after their project directories are
  gone.** When a pipeline opts in with `diff.archive.enabled = true`, an
  end-of-run trace observer snapshots each finished run into a shared archive
  directory, and `diff` transparently falls back to that archive whenever a
  requested run is no longer in the local `.nextflow/history`. The observer is
  off by default and inert unless enabled, so existing users see no behaviour
  change. `mode = 'lightweight'` (default) stores run and per-task metadata;
  `mode = 'complete'` also copies each task's output and `.command.*` log files
  (staged input symlinks are skipped). The archive location resolves from
  `diff.archive.dir` / `--archive-dir`, then `NXF_DIFF_ARCHIVE_DIR`, then the
  default `$NXF_HOME/nf-diff/archive`. Archiving is best-effort and never fails
  the pipeline run.

### Fixed

- **File-content comparison now decides identity on the full SHA-256 digest,
  not a truncated 12-character prefix.** Two same-size files that differed only
  beyond the first 48 bits of their digest could previously collide and be
  misreported as `UNCHANGED` — and such a change would not count toward
  `--fail-on-change`. The equality decision now compares full digests; the
  12-character prefix is retained only for compact display in the report, so
  HTML/JSON output is unchanged. Affects `--diff-outputs` and the
  `--published-a`/`--published-b` comparison.

### Documentation

- **Documented the central run archive** (`diff.archive.*` config, the
  `--archive-dir` option, `NXF_DIFF_ARCHIVE_DIR`, and the lightweight/complete
  modes) in the usage guide and website docs.
- **Documented that archiving requires the plugin to be active for the run.**
  The archive section now shows the `plugins { id 'nf-diff@<version>' }`
  declaration (or `-plugins nf-diff@<version>`) needed so the end-of-run
  observer is loaded — `diff.archive.enabled = true` alone has no effect unless
  the pipeline loads the plugin.

## [0.8.0] - 2026-09-18

### Added

- **The GitHub Action now enables `diff-all` by default.** Action users get
  task output, log, and DAG-wiring comparisons without adding the flag;
  setting `diff-all: 'false'` restores the opt-out behavior.
- **The GitHub Action's PR comment now falls back to a short summary when the
  full report would exceed GitHub's 65,536-character comment limit.** The
  fallback keeps the summary/runs tables and links to the uploaded HTML
  report artifact for the complete diff, instead of failing to post.

### Documentation

- **GitHub Action examples now link to a working demo pull request** in the
  `demo-nf-pipeline` repository, making the CI integration easier to try and
  verify.
- **GitHub Action examples now enable Nextflow data lineage for compared runs.**
  The cache-backed examples pass a shared `lineage.config` file to both
  pipeline runs and cache the `.lineage` store alongside `.nextflow`. The
  dual-run example enables lineage for both directories, and the documentation
  explains that lineage must be enabled before execution for authoritative DAG
  and runtime metadata comparison.
- **Documented that Nextflow lineage is optional.** When no `.lineage` store is
  available, `nf-diff` falls back to work-directory symlinks where needed; the
  documentation also explains when to enable lineage and that cache-backed
  workflows should preserve `.lineage` alongside `.nextflow`.

## [0.7.0] - 2026-09-12

### Added

- **A reusable composite GitHub Action (`action.yml`) that wraps the
  `nf-diff:diff` verb for CI.** It resolves the plugin from
  `registry.nextflow.io` (no build or `plugins {}` config needed), optionally
  sets up a JDK and Nextflow, runs the comparison against a project's existing
  `.nextflow/history`, uploads the report as an artifact, and can post/edit a
  Markdown pull-request comment. Typed inputs surface the common flags
  (`last`, `run-a`/`run-b`, `format`, `fail-on-change`, `only`/`exclude`,
  `perf-threshold`, the `diff-*` work-dir layers, `verbose`, `dir`,
  `dir-a`/`dir-b`, and `published-a`/`published-b`) with an `extra-args`
  passthrough, and it exposes `report-path`, `html-report-path`, `artifact-url`,
  `artifact-id`, `exit-code`, and `identical` outputs. When commenting on PRs
  with Markdown, it automatically generates and uploads the standalone HTML
  report dashboard and prepends a direct download link to the PR comment.
  The action honours the plugin's launcher contract —
  bare id (`nf-diff:diff`, never pinned) and inline `--output=` — and maps its
  exit codes so `1`/`2` fail immediately while `3` (runs differ +
  `--fail-on-change`) is deferred until after the report is uploaded and
  commented.
- **A dogfood workflow (`.github/workflows/nf-diff.yml`)** that generates two
  real runs from a trivial demo pipeline and compares them with the local
  action (`uses: ./`) on pull requests, exercising the action wiring
  end-to-end against the published plugin.
- **An `actionlint` job in CI** that lints every workflow (and shellchecks the
  embedded run-step scripts) via rhysd's official install script.
- **The HTML report's "Resolved configuration" section now offers a git-style
  diff view alongside the table.** The section is now a tabset with three views
  of the same resolved config: **Table** (the existing key / Run A / Run B
  grid, still the default), **Full diff** (every key as `key = value` lines,
  unchanged keys shown as context and changed keys shown as a `-` Run A / `+`
  Run B pair — keys present on only one side render a lone `-`/`+`), and
  **Changes** (the same diff with the unchanged context lines dropped). The diff
  reuses the report's existing `.cl` line-diff styling, so it inherits the
  colorblind-safe palette. The DAG section's tab machinery was generalized from
  `.dag-tab*` / `data-dag` to shared `.tabset` / `.tab` / `.tab-panel` /
  `data-tab` classes (with a single generic tab-switching script) so both
  sections drive off the same code. `HtmlReportRenderer` only; the Markdown /
  JSON / terminal renderers are unchanged.

- **A new published-outputs layer compares two runs' result directories
  directly.** Pass `--published-a=<dir>` and `--published-b=<dir>` to diff each
  run's `outdir` / `publishDir` tree instead of — or alongside — the per-task
  work-dir outputs (`--diff-outputs`). Files are keyed by their path relative to
  each published root and classified by size, then SHA-256 for same-size files,
  then a line-level diff for changed text files, reusing the same
  `FileContentComparator` engine as the work-dir layer. Symlinks are followed,
  so it works whether `publishDir` copied or symlinked. Unlike `--diff-outputs`,
  this reads the *durable* published results, so it still works after the work
  directories are gone (cleaned up, or on remote object storage). A published
  file change counts as a difference for `isIdentical()` / `--fail-on-change`.
  Implemented by `PublishedComparator` → `DiffResult.PublishedDiff`, wired
  through `CompareOptions`, `DiffCommand`, and `RunComparator`, and rendered by
  all four output formats (HTML, JSON, Markdown, terminal).

### Fixed

- CommandParams.parse swallowed negative-number values (CommandParams.groovy)
    A flag whose value was a negative number (--min_log2fc -1.5, --seed -42, --scale -1e-3) was misread — the parser saw the leading -, treated the number as another option, and recorded the flag as boolean true. Now isNumericValue() recognizes signed decimals/integers/scientific notation as legitimate values. Impact: high — silently wrong parameter diffs for any pipeline using signed numeric params.
- DiffResult.failedExit counted the NO_EXIT sentinel as a failure (DiffResult.groovy)
    Nextflow writes Integer.MAX_VALUE to a task's exit field when it never produced one. The old check only excluded 0, so 2147483647 was treated as a non-zero failure. Now it excludes the sentinel explicitly. Impact: high — false-positive failures in the log/failure layers.
- Format.pctDelta dropped zero-baseline regressions (Format.groovy)
    A 0 → N change (a metric appearing from nothing) returned null and was silently discarded instead of ranking as a regression. Now 0→0 is 0.0 and 0→N is ±Infinity, with signedPct rendering it as ±∞%. Verified the threshold check and worst-first sort in RunComparator handle infinity correctly. Impact: medium.
- OutputComparator skipped nested files sharing a control-file name (OutputComparator.groovy)
    Control files (.command.sh, etc.) were matched by leaf name anywhere in the tree, so a genuine output like results/.command.sh was dropped. Now only work-dir-root entries (nameCount == 1) are skipped. Impact: low–medium.
- ConfigLoader.configFilesFrom could consume a following option as the -c path (ConfigLoader.groovy)
    A bare -c followed by another flag mis-consumed it, which could drop a real later -c config. Now it only consumes a non-- token. Impact: low.
- Duplicate java.nio.file.Path import (DagComparator.groovy) — cosmetic cleanup.
    Each fix has a dedicated regression test (new DiffResultTest.groovy plus cases added to FormatTest, CommandParamsTest, ConfigLoaderTest, OutputComparatorTest), and the full suite passes. Nothing is committed — the changes are staged in your working tree for you to review.


## [0.6.0] - 2026-09-10

### Added

- **The report's vertical section nav now flags which sections hold
  differences.** Each `.sidenav` entry whose section carries a change gets a
  trailing warning icon (`.nav-alert`, colored with the shared `--changed`
  token), so the reader can see at a glance where the runs diverge without
  opening every page. The flag reuses each section's own "changed" predicate
  and respects the verbose (`--verbose`) view for the metadata / parameters /
  configuration layers; purely informational sections (Summary, Efficiency)
  never alert. `renderNav` now routes every link through a `navLink` helper.

- **The report header now shows each run's `main.nf` path and puts the verdict
  on the heading row.** When a run's `.lineage/` store recorded the main
  script's absolute path (`scriptFile`), it is threaded through
  `LineageStore.RunEnv` → `RunSnapshot.pipelinePath` and rendered dimmed
  beneath the pipeline name in the run chip (and as a hover tooltip), so the
  reader can see exactly which file ran. The "These runs differ" / "identical"
  verdict badge moved from a separate band below the heading into a flex row
  (`.hero-title`) beside the `Run comparison` title, so it reads immediately
  without spending extra vertical space.

### Changed

- **Under `--verbose`, a flagged performance regression now counts as a
  difference.** In the default meaningful-changes view the performance-
  regressions layer stays informational (it is derived from always-changing
  numeric metrics), but the verbose view promotes always-changing fields to
  meaningful — so `DiffResult.isIdentical()` now also requires
  `regressionCount() == 0` when `showObvious` is set, keeping the layer
  consistent with the rest of the verbose verdict.

- **The HTML report's cards get a softer, uniform surface and lose their
  colored accent bars.** The flat 1px-outline treatment is replaced by shared
  CSS tokens — `--radius` (14px), a near-invisible `--hair` border, and layered
  `--elev` / `--elev-hover` shadows (defined for both themes) — applied across
  every card surface (`.card`, `.run-chip`, `.summary-headline`, `.disp`,
  `.rp-plot`, `.dag-graph`, `.task`, tables, `.warn-note`); interactive cards
  gain a subtle hover lift. The status/run colored *accent borders* are removed
  in favour of the color cues already present elsewhere: the active section-nav
  item is now a solid brand pill (not a soft fill with a left bar); task cards
  drop their 4px colored left bar (the header pill already states status);
  summary stat cards drop the inset bottom-bar shadow (the status-colored
  numeral stays); and the warning note drops its left bar (amber tint kept).
  Run cards drop the `.run-chip::before` left bar and instead render the run
  name as an inline pill badge colored by run — green (Run A) / blue (Run B).
  Per-line diff gutters and the DAG tab underline are kept as line/tab markers.
  `HtmlReportRenderer` (CSS + `runChip`) and the regenerated demo report only;
  no `DiffResult` accessors or comparison logic changed.

- **The HTML report is paginated instead of long-scroll.** Sections render one
  at a time (`.section` defaults to hidden, `.is-active` reveals it) inside a new
  `.layout` wrapper. A bottom pager (`renderPager`) steps through the visible nav
  entries, labelling its Previous/Next buttons from the adjacent sections and
  disabling at the ends. The page JS drives selection from the nav, keeps the URL
  hash in sync via `history.replaceState`, responds to `hashchange`, and scrolls
  to top on each page change, so deep links to a section anchor still land on the
  right page.

- **The report navigation is now a vertical sidebar.** The sticky horizontal
  `.tabs` strip is replaced by a `.sidenav` column (sticky, own scroll, active
  item marked with a left border). Below 820px it collapses back to a horizontal
  scrolling strip so narrow screens keep their content width. The old scroll-spy
  is gone — active state follows the shown page.

- **Run status now uses Nextflow / Seqera Platform vocabulary everywhere.** The
  terse `OK`/`ERR` history-file tokens were still surfaced raw in the Metadata
  table's Status row, even though the header pill already mapped them to
  `SUCCEEDED`/`FAILED`. The mapping now lives once on
  `RunSnapshot.statusLabel()`; `RunComparator.compareMetadata()` and
  `HtmlReportRenderer` both delegate to it, so the reader is never left
  guessing what "OK" means and the two views can't drift apart. Resource-efficiency
  pills are relabelled for the same reason: `over` → `over-provisioned` and the
  neutral `ok` → `right-sized` (class names and colours unchanged).

- **The Performance regressions section now leads with a diverging-bar plot.**
  A new `HtmlReportRenderer.regressionPlot()` emits a self-contained inline-SVG
  chart — one row per flagged metric (worst first, as the comparator already
  orders them), bars growing right for regressions (Run B slower/heavier, red)
  and left for improvements (green), scaled to the largest absolute delta, with
  a zero axis, per-bar signed-percentage labels, dashed outlines on same-work
  rows (identical cache hash), and a legend. Like the DAG diagram it needs no
  JavaScript or external assets. The existing table stays beneath as the exact
  A/B detail and large-list fallback.

- **The process-wiring section gains per-run DAG views.** Alongside the union
  "Changes" diagram, new "Run A (before)" / "Run B (after)" tabs project the
  union DAG down to each run's own edges (`runEdges`) and render them neutrally
  (`dagSvg` gained a `diffLegend` flag; `dagPanel` handles the empty case). A
  small self-contained tab script switches panels.

- **Run chips now show a facts list.** Each run chip gained a Started timestamp
  (via a new `Format.datetime()`) and, when a `.lineage/` store recorded it, the
  run's Nextflow version. The Nextflow row is omitted rather than padded with a
  placeholder when the version is unknown.

### Fixed

- **Two independent runs of the same pipeline are no longer reported as
  differing solely because of their task cache hashes.** Nextflow folds the
  per-run session UUID into every task's cache hash, so two *independent* runs
  always compute a different hash for every task even when the script, inputs
  and container are byte-identical. The task `hash` field was compared but not
  marked "obvious", so each matched task was flagged `changed` and the verdict
  flipped to "These runs differ" — e.g. comparing two plain `nextflow run
  hello` runs. `hash` is now part of `RunComparator.OBVIOUS_TASK_FIELDS`, so a
  bare hash change is shown for context (and still surfaced as the **recompute
  count**) but never flips the "identical" verdict or trips `--fail-on-change`
  on its own. Under `--verbose` it is flagged like any other obvious field.

## [0.5.0] - 2026-09-10

### Added

- **Run metadata now compares the Nextflow version and runtime environment.**
  A run's Nextflow version can change between two runs and silently explain a
  behaviour difference, but it was never surfaced. `RunLoader` now reads the
  run's data-lineage `WorkflowRun` record (via a new
  `LineageStore.environmentForSession()`) and populates `RunSnapshot` with the
  Nextflow `version` and `build`, the container engine, and whether Wave and
  Fusion were enabled. `RunComparator.compareMetadata()` adds these as metadata
  rows (version/engine/Wave/Fusion are meaningful changes; the build number is
  treated as context via `OBVIOUS_METADATA`), so they render in every report
  through the existing metadata table with no renderer-specific plumbing. Rows
  appear only when a run recorded the value, so runs without a `.lineage/` store
  (`lineage.enabled=true`, Nextflow 25.04+) are not padded with blanks.
  Per-run **plugin versions are deliberately not compared** — Nextflow does not
  persist them in the lineage store, the history file, or the task cache — and
  the HTML metadata section now says so explicitly.

- **The task layer now compares I/O counters and reports execution hardware.**
  `RunComparator.TASK_FIELDS` gained the disk-I/O counters (`read_bytes`,
  `write_bytes`, `syscr`, `syscw`, `vol_ctxt`, `inv_ctxt`) and the
  execution-environment fields (`cpu_model`, `hostname`, `native_id`). These are
  already present in every `TraceRecord` Nextflow writes to the cache, so no new
  data source is needed — the report simply stopped throwing them away. All nine
  are added to `OBVIOUS_TASK_FIELDS`, so they surface for context (notably,
  `cpu_model`/`hostname` explain a performance regression the perf layer already
  flags — run B's task landing on a slower CPU) without flipping the "identical"
  verdict or tripping `--fail-on-change` unless `--verbose` is set.

### Changed

- **The Parameters note now explains where non-launch params go.** The HTML
  report's params section only ever lists values from the launch command and
  `-params-file`; params left at their defaults or set inside `nextflow.config`
  / an activated profile were silently absent, which read as "unset". The note
  now states those are resolved config, not launch input, and links to the
  Configuration layer where they actually appear.

- **`--help` now documents the full exit-code contract.** `DiffPlugin.dispatch()`
  maps outcomes to four exit codes — `0` success, `1` runtime error, `2` usage
  error, `3` `--fail-on-change` on a difference — but `usage()` only mentioned
  `3` (buried in the `--fail-on-change` entry). A CI author reading `--help` had
  no way to tell `2` ("I typed the command wrong") from `1` ("the diff itself
  failed"). A new `Exit codes:` block in `usage()` spells out all four; doc-only,
  no behaviour change.

- **The process-wiring section now leads with a node-link diagram of the DAG,
  not just a table of changed edges.** `renderDag()` already had the full union
  of process&rarr;process edges tagged `UNCHANGED`/`ADDED`/`REMOVED`
  (`RunComparator` builds it), but the report threw the unchanged edges away and
  listed only added/removed rows — so the reader never saw *where* in the
  topology a change sat. A new `dagSvg()` helper lays the union graph out with a
  lightweight longest-path (Kahn) layering — columns = topological depth — and
  emits a self-contained inline SVG: unchanged edges are neutral hairlines,
  added edges solid green, removed edges dashed red, and a process appearing in
  only one run gets a matching node outline. The layout is computed in Groovy so
  the SVG needs no JavaScript or external assets (preserving the report's
  no-network-assets guarantee), and the existing per-edge table is kept beneath
  it as the precise detail and large-graph fallback. On the rich-report demo the
  `ALIGN→QC` edge is now visibly rerouted through the newly inserted `MARKDUP`
  node. Only `HtmlReportRenderer` and its test changed; no `DiffResult`
  accessors or other renderers were touched.

### Changed

- **HTML report summary reorganised from a flat wall of boxes into a scannable
  hierarchy.** The summary section previously rendered up to 14 identical,
  equal-weight `statCard`s in a single `auto-fit` grid — the reader had to read
  every box one by one to find the answer, with no cue that the first five were
  a single task distribution and the rest were per-layer change counts.
  `renderSummary()` now leads with a headline number (total task-level
  differences, coloured by the identical/different verdict), collapses the four
  mutually-exclusive task buckets (Changed / Only in A / Only in B / Unchanged)
  into one stacked proportion bar with a counted legend — with `Recomputed`
  demoted to an annotation since it is a cross-cut of `changed`, not a fifth
  bucket — and groups the remaining diff-layer counts under labelled
  **Failures** and **Changes by layer** bands. New `statGroup()` and
  `dispositionBar()` helpers plus supporting CSS (`.summary-headline`,
  `.card-group`, `.disp*`) reuse the existing colour tokens; no counts,
  `DiffResult` accessors, or other renderers changed.

### Fixed

- **Report percentages are now locale-independent.** `Format.signedPct()` and
  `HtmlReportRenderer.fmt()` formatted floating-point values with
  `String.format('%.1f', …)` / `String.format('%.2f', …)`, which use the JVM's
  default `Locale`. Under a comma-decimal locale (e.g. `pt_BR`, `de_DE`) the
  report emitted values like `+12,5%` and `1,50` instead of `+12.5%` and
  `1.50`, corrupting the rendered percentages and breaking any downstream
  numeric parsing that expects `.` as the decimal separator. Both call sites
  now pass `Locale.ROOT` so output is stable regardless of the host locale.

- **The lineage-derived DAG now reads the `lineage/v1beta1` store Nextflow
  actually writes, instead of silently falling back to the symlink heuristic.**
  `LineageStore` parsed a pre-`v1beta1` *flat* record shape — discriminator
  `type`, with `sessionId`/`name`/`input` at the top level. Current Nextflow
  (25.04+) instead writes a `lineage/v1beta1` envelope whose discriminator is
  `kind` and whose payload is nested under `spec`. Every record therefore failed
  the `type != 'TaskRun'` guard, `edgesForSession()` returned `null`, and
  `DagComparator` fell back to reconstructing edges from work-dir input symlinks
  — so the authoritative-provenance path this class exists to provide was dead
  against any real store, with nothing logged above debug level. `LineageStore`
  now reads the discriminator via `kindOf()` (`kind`, falling back to `type`)
  and the payload via `specOf()` (the `spec` map, falling back to the record
  itself), so both the current envelope and legacy flat stores reconstruct. The
  existing unit tests were green only because they encoded the same obsolete
  flat shape; a new fixture of real `v1beta1` records captured from a
  `rich-report` run (`src/test/resources/lineage/rich-report`) now pins the
  end-to-end `INDEX_REF→ALIGN→MARKDUP→QC→MULTIQC` reconstruction, alongside
  direct `v1beta1` envelope cases. The `examples/rich-report` report was
  regenerated so its DAG layer reflects the authoritative lineage.

## [0.4.0] - 2026-09-09

### Fixed

- **`--fail-on-change` now actually exits `3` when invoked via `nextflow
  plugin`.** The documented CLI exit-code contract (1 runtime error, 2 usage
  error, 3 `--fail-on-change` on a difference) is the whole reason
  `--fail-on-change` exists — a CI job keys off it. But the `nextflow plugin
  <id>:<verb>` launcher (`CmdPlugin`, on Nextflow's `void` `Launcher.run()`
  path) invokes the plugin's `exec()` and then **discards its returned int**, so
  every invocation exited `0` no matter what — verified on 26.04.1, where two
  `identical:false` runs still exited `0`. `DiffPlugin.exec()` now forces the
  process exit code itself via `System.exit(code)` for any non-zero result
  (flushing stdout/stderr first, since that path skips the trait's session
  teardown), so 1/2/3 reach the shell regardless of whether the launcher
  propagates the value. The exit-code mapping was split into a package-visible
  `dispatch()` so it stays unit-testable without the terminal `System.exit()`,
  and `e2e/smoke.sh` now asserts the real `3` end to end instead of noting the
  bug as a known limitation.

### Added

- **`-q` / `--quiet` / `--summary-only` prints just the summary block and skips
  the report body.** Every invocation rendered and wrote (or streamed) the full
  HTML/JSON/Markdown report, even when a CI gate only cares about the one-line
  `N changed, …` signal — so the report body was pure noise in the job log (and
  a wasted file write). The new flag suppresses rendering entirely (`content` is
  never computed) and prints the summary to stdout regardless of `--output`; the
  summary's `Report:` line reads `(suppressed by --summary-only)`. Exit-code
  behaviour is unchanged, so `--summary-only --fail-on-change` is now the leanest
  CI gate. Accepts the launcher-injected `--flag true`, inline `=`, and explicit
  `=false` forms like the other boolean flags.
- **Apache-2.0 license headers on every source file.** The repository ships an
  Apache-2.0 `LICENSE`, but none of the 40 Groovy sources (`src/main` +
  `src/test`) carried the per-file SPDX/copyright header that the license text
  itself recommends and that a registry-published plugin wants for clean
  provenance. The canonical Nextflow header (`Copyright 2026, Seqera Labs`) is
  now prepended to each file above its `package` declaration.
- **End-to-end smoke test that drives the real `nextflow plugin nf-diff:diff`
  launcher.** The Spock suite exercises every component in isolation, but
  nothing resolved the plugin by its bare id and ran the actual CLI verb
  against a genuine `.nextflow/history` + LevelDB cache — the exact path where
  the internal Nextflow APIs the plugin reuses (`HistoryFile`, `CacheDB`/
  `DefaultCacheStore`, `ConfigBuilder`) can drift between Nextflow lines. The
  CI matrix already pinned `NXF_VER` to both `25.04.0` and `26.04.0` for this
  reason, yet only compiled and unit-tested against them. A new `e2e/smoke.sh`
  (wired in as `make smoke`) now runs a trivial pipeline twice to produce two
  real runs, then invokes the plugin verb and asserts exit codes and report
  content (JSON `schemaVersion`/`summary`, a standalone HTML document, and the
  documented exit code `3` for `--fail-on-change` when the runs differ). CI
  installs the matrix Nextflow version via `get.nextflow.io` (which honours
  `NXF_VER`) and runs it on every matrix leg, so drift is caught at the launcher
  layer where it actually surfaces.
- **`--format=json` output now carries a top-level `schemaVersion` field.**
  The JSON model emitted `generatedAt`, `identical`, `runA`/`runB`, `summary`
  and the layers but no version marker, so a downstream `jq` assertion in a CI
  pipeline, PR bot or dashboard — the very consumers the README markets JSON to
  — had no way to detect a breaking shape change. `schemaVersion: "1"` is now
  emitted as the first key of the document, establishing an explicit contract
  that can be bumped when the shape changes incompatibly.

### Changed

- **The opt-in work-dir layers now share one executor instead of one pool
  each.** `--diff-outputs`, `--diff-logs` and `--diff-dag` each fan their
  independent, read-only work-dir I/O across a bounded thread pool — but
  `mapMatchedInParallel`/`runInParallel` created (and `shutdownNow()`-tore-down)
  a fresh pool *per layer*, so `--diff-all` paid for three create/destroy cycles
  in a single comparison. `RunComparator.compare` now builds one daemon-threaded
  pool (sized to `availableProcessors()`) up front — only when at least one of
  the three layers is enabled — threads it through the three `compute*` methods,
  and shuts it down once in a `finally`. Results still return in `result.tasks`
  order, and the single-pair sequential fast path (which never touches the pool)
  is unchanged, so reports are byte-for-byte identical.
- **HTML report restyled to match the `nf-docs` design language.** The report
  previously leaned on a dark-by-default, gradient-heavy look (radial body/hero
  "glows", gradient-filled cards and chips, a gradient logo, 16px radii). The
  internal `nf-docs`-generated pages use a flat, light-by-default documentation
  aesthetic — a slate palette (`slate-50/100/200` surfaces in light,
  `slate-900/800/700` in dark) with the shared Seqera primary green `#0DC09D` as
  the sole brand accent, bordered white cards with only a hairline `0 1px 2px`
  shadow, and tighter geometry. The report's inline CSS now adopts those exact
  tokens: both theme palettes were re-mapped to slate + `#0DC09D`, the radial
  gradients and gradient fills were removed in favour of flat bordered surfaces,
  card/table radii dropped from 16px to 10px, the body gained
  `line-height:1.625` and a `ui-sans-serif, system-ui, …` stack, the page title
  is now primary-green, and table rows gained a `:hover` highlight. Accent
  colours (pills, row highlights, verdict, code-diff, warn-note, source badges)
  were re-based onto the green/blue/`green-500`/`red-500`/`yellow-500` system,
  with darker `a16207`/`dc2626`/`16a34a` variants in light mode for contrast on
  white. Only the inline `CSS` constant changed — the report markup, JavaScript,
  `data-theme` toggle mechanism and every existing class name are untouched, and
  the report remains self-contained (no web fonts or external assets).
- **Derived summary counts now live on `DiffResult`, not inline in each
  renderer.** The "software changed", "regressions", "outputs changed" and
  "logs changed" stats were each recomputed inline in the HTML, JSON and
  Markdown renderers (`diff.software.count { it.changed }`,
  `diff.regressions.count { it.regression }`, etc.). `DiffResult` already
  exposed peer accessors for the same class of derived count
  (`failedCountA()`, `newFailureCount()`, `dagEdgesAdded()`,
  `overProvisionedA()`) — these four just weren't pulled in, so if the
  `changed`/`regression`/`hasChanges` predicate ever shifted the three
  renderers could silently disagree. New `softwareChangedCount()`,
  `regressionCount()`, `outputsChangedCount()` and `logsChangedCount()`
  accessors sit next to the existing ones as the single source of truth, and
  all three renderers now call them.
- **`RunComparator` now takes a single `CompareOptions` value object instead of
  a twelve-argument positional constructor.** The old signature interleaved four
  `boolean`s (`showObvious`, `diffOutputs`, `diffLogs`, `diffDag`) and three
  numeric limits (`outputsMaxBytes`, `logsMaxLines`, `outputsMaxLines`), so only
  argument *order* told them apart and a transposition compiled silently under
  `@CompileStatic` — the classic long-parameter-list hazard, made worse because
  adding a layer meant threading a new positional through every call site. The
  new `CompareOptions` names each knob and defaults each to the constructor's old
  default, so `DiffCommand` sets them by name and `new RunComparator()` still
  reproduces the no-argument behaviour. Future layers become one added field, not
  a signature change at every call site.

### Added

- **Direct unit tests for the `ArgCursor` parsing primitive.** A new
  `ArgCursorTest` pins the cursor's contract in isolation from `parse()`: inline
  `--key=value` splitting, the token-consumption semantics that the old manual
  `if( inlineVal == null ) i++` bookkeeping encoded (`requireValue`/`boolValue`
  consume the space-separated value; a bare or non-boolean-followed flag does
  not), the shared numeric parse/floor helpers (`intValue`/`longValue`/
  `doubleValue`), and `peek`/`consumePeeked` iteration. `ArgCursor` was widened
  from `private` to package-visible for this.
- **`--diff-all` convenience flag** enables the three opt-in work-dir layers
  (`--diff-outputs`, `--diff-logs`, `--diff-dag`) at once. They share the same
  precondition — the tasks' work directories must still exist — and are commonly
  wanted together. The flag only enables, never forces off, so a later explicit
  `--diff-<layer>=false` still opts an individual layer back out.
- **Direct unit tests for `RunLoader`'s pure helpers.** `RunLoader` is the
  riskiest component (it reuses Nextflow's internal `HistoryFile`/`CacheDB`) yet
  had no test. A new `RunLoaderTest` pins the pieces that are pure and
  standalone — transient-lock detection (`isLockError`), the trace-store value
  coercions (`asLong`/`asString`), and session-id shortening (`shortId`) — which
  required only making those static helpers package-visible.
- **Fixture-backed test for `RunLoader.lastPair`.** `lastPair` reads only
  `.nextflow/history` (no LevelDB cache), so `RunLoaderTest` now writes a
  hand-built history fixture and exercises the real selection logic end to end:
  the default-B single-offset form, the explicit `A:B` pair form (and its
  equivalence to `A:0`), and the out-of-range guards (negative B, `A <= B`, and
  too few runs in history).

### Changed

- **Argument parsing is centralised behind an `ArgCursor`.** `DiffCommand.parse`
  previously hand-rolled, for every option, the inline `--key=value` split, the
  space-separated `--key value` fallback with its manual `if( inlineVal == null )
  i++` index bookkeeping, and — for each numeric flag — a duplicated
  parse/`NumberFormatException`/range-check block. A private `ArgCursor` now owns
  position tracking and exposes `requireValue`/`boolValue`/`intValue`/`longValue`/
  `doubleValue` helpers, so each option case collapses to a single assignment and
  the off-by-one hazard in the repeated `i++` dance is gone. Behaviour is
  unchanged (all forms — inline, space-separated, and launcher-injected
  `--flag true`/`--last N`/`--last A:B` — parse exactly as before); only the
  numeric-validation messages are now generated from a shared template.
- **`--last` gained an explicit `A:B` pair form and clearer docs.** A single
  `--last=N` still compares the run N positions before the latest against the
  latest — but that silently *skips* the runs in between, which was easy to
  misread as "the N most recent runs". You can now name an exact pair by their
  offsets back from the latest (`0` = latest, requiring `A > B >= 0`): e.g.
  `--last=2:1` compares the run two back against the run one back. The bare
  `--last` and single-integer forms are unchanged (`--last=N` ≡ `--last=N:0`).
  The `-h` text now spells out the skip behavior, and the info line logged at
  selection names each side's offset explicitly.
- **Per-task `raw` trace map is no longer deep-copied.** `RunLoader.toTaskInfo`
  built each `TaskInfo` with `raw = new LinkedHashMap<>(store)`, duplicating the
  entire trace store on top of the already-copied `display` map — roughly
  doubling per-task memory on large runs. `CacheDB.eachRecord` deserializes a
  fresh `TraceRecord` (and store map) per iteration and the record is discarded
  immediately, so nothing can mutate or reuse it; the defensive copy bought no
  isolation. `TaskInfo` now references the store map directly.
- **Cache-lock detection is no longer coupled to a single literal message.**
  `RunLoader.isLockError` — which decides whether a failed cache open is a
  transient lock contention worth retrying — previously matched exactly one
  string (`Unable to acquire lock`). A phrasing change in LevelDB or Nextflow
  would silently disable the retry loop. It now matches a small, case-insensitive
  allow-list of known lock signatures (still lock-specific, so unrelated failures
  are never retried pointlessly) while continuing to walk the cause chain.
- **The opt-in work-dir layers now compare tasks in parallel.** `--diff-outputs`
  and `--diff-logs` previously walked matched task pairs one at a time, so a
  pipeline with many tasks and large outputs paid for single-threaded
  SHA-256/log I/O. Because each matched pair is independent, read-only work-dir
  I/O, `RunComparator` now fans the comparisons out across a bounded pool (sized
  to the smaller of the work size and the available processors) while still
  returning results in `result.tasks` order, so the report is byte-for-byte
  unchanged. `--diff-dag` likewise reconstructs both runs' graphs concurrently.
  Failures propagate unchanged (the underlying exception is unwrapped from the
  executor), and pool threads are daemon so a stuck read never keeps the JVM
  alive.
- **Command-line tokenisation now has a single source of truth.** `ConfigLoader`
  previously carried its own copy of the quote-aware command tokenizer that
  "mirrored" `CommandParams`'; the two could silently drift. `CommandParams.tokenize`
  is now shared and `ConfigLoader` delegates to it, so `-c`/`-config` extraction
  and flag parsing always split commands identically.

## [0.3.0] - 2026-09-08

### Added

- **Lineage-backed DAG reconstruction (`--diff-dag`)** — when a run's project
  directory has a Nextflow data-lineage store (`.lineage/`, produced with
  `lineage.enabled = true` on Nextflow 25.04+), the process wiring is now read
  from the **authoritative** provenance Nextflow persisted instead of being
  inferred from work-dir symlinks. A new `LineageStore` reads each `.data.json`
  record directly off disk (no compile-time dependency on the `nf-lineage`
  module), indexes the run's `TaskRun` records by their session id, and
  reconstructs producer→consumer edges from each task's recorded `input` LID
  references (`lid://<producerTaskHash>/…`). Because it reads what Nextflow
  recorded, this needs **no work directories** and is unaffected by cleanup.
  `DagComparator.graphOf` now takes the run's project directory and prefers the
  lineage store, falling back to the existing best-effort symlink
  reconstruction (`symlinkGraphOf`) when no lineage store recorded the run. Each
  run's `RunGraph` carries a `source` (`LINEAGE` / `SYMLINK` / `NONE`), and the
  wiring layer's note now states whether the graph is authoritative (lineage) or
  best-effort (symlinks), including the mixed case. The layer remains
  informational only — it never affects the "identical" verdict or
  `--fail-on-change`. Only the default `<projectDir>/.lineage` store location is
  auto-detected; a custom `lineage.store.location` still falls back to symlinks.

### Changed

- **Unknown plugin command now exits with the usage code (2), not 1.** An
  unrecognized verb (anything other than `diff`) is a usage error, in the same
  class as bad arguments, so it now returns `2` — matching the documented
  exit-code table — instead of `1` (which is reserved for runtime errors). The
  message also notes that only `diff` is supported.
- **Help summary lists all current diff layers.** The one-line description shown
  by `-h`/`--help` still read "metadata, processes, and per-task
  resources/scripts" from the 0.1.0 days; it now enumerates the always-on layers
  (parameters, configuration, software & versions, failure rollup, performance
  regressions, resource-efficiency) and the three opt-in flags.
- **`--diff-dag` no longer requires work directories when lineage is enabled.**
  Previously the wiring layer always needed the tasks' work directories to still
  exist locally; with a lineage store present it is reconstructed from persisted
  provenance instead.

- **Continuous integration & tag-based releases** — a GitHub Actions CI
  workflow (`.github/workflows/ci.yml`) now runs the full verification suite
  (`make check`) on every push and pull request to `main`, across JDK 17 and 21,
  uploading test reports as build artifacts. A companion release workflow
  (`.github/workflows/release.yml`) publishes to the
  [Nextflow plugin registry](https://registry.nextflow.io/) when a `v*` version
  tag is pushed: it verifies the tag matches `build.gradle`'s `version` (so a tag
  can never publish a mismatched artifact), runs `make check`, then `make
  release`, authenticating with an `NPR_API_KEY` repository secret. See the
  README's "Continuous integration" and "Releasing" sections for setup and the
  tagging flow.
- **DAG (process wiring) diff (`--diff-dag`)** — a new opt-in layer that
  reconstructs each run's process;process wiring and diffs the two edge
  sets, so nf-diff surfaces topology changes the task-count-per-process view
  cannot see — e.g. a pipeline rewired from `A → C` to `A → B → C`. Nextflow
  does not persist DAG edges in its history or cache, so there is no
  authoritative edge list to read; what it *does* leave on disk is every task's
  staged inputs, materialised as symbolic links inside the task's work
  directory. `DagComparator` walks each task's work dir, resolves every input
  symlink, and attributes any target that resolves into another task's work dir
  (walking the parent chain so a link into a nested output subdir still
  attributes to the producer) as a producer;consumer edge; links that
  resolve outside every work dir are external inputs and yield no edge. Because
  it walks work directories, this layer needs them to still exist locally (like
  `--diff-outputs` / `--diff-logs`) and is a best-effort reconstruction: if some
  work dirs were cleaned up, the recovered wiring is incomplete, and a note
  reports how many task work dirs were missing so a partial diff is not read as
  authoritative. Surfaced in all three report formats (HTML "Process wiring
  (DAG)" section + nav link, Markdown section, and a `dag` block with
  `dagEdgesAdded`/`dagEdgesRemoved` in JSON). Because the reconstruction is
  best-effort, this layer is informational only and never affects the
  "identical" verdict or `--fail-on-change`.
- **Failure rollup (top-level "what failed and why")** — a new always-on layer
  that answers, at a glance, which tasks failed and why, instead of leaving that
  scattered across per-task detail. Failed tasks are detected from the cached
  `status`/`exit` fields (an explicit `FAILED`/`ABORTED` status, or a non-zero
  exit code — the `NO_EXIT` sentinel and blanks are ignored), so the layer reads
  straight from the run cache and needs no work directories. Failures are rolled
  up by their `(process, status, exit)` signature and counted per run, sorted by
  biggest blast radius first; a signature seen only in Run B is flagged **new**
  (a regression), one present in Run A but gone in Run B is **resolved**, and one
  in both is **persistent**. The layer also surfaces a run-level error state
  (history `status` starting `ERR` or equal to `FAILED`/`ABORTED`/`KILLED`) even
  when no individual task failure was recorded. Surfaced in all three report
  formats (HTML "Failure rollup" section + nav link + summary cards, Markdown
  section, and a `failures` block with `failedA`/`failedB`/`newFailures`/
  `resolvedFailures` summary counts in JSON). Because the meaningful identity
  signal — a task whose status or exit changed — is already carried by the task
  field diffs, this rollup is informational only and never separately affects
  `isIdentical()` / `--fail-on-change`.
- **Resource-efficiency layer (requested vs. measured-peak provisioning)** — a
  new always-on layer that, per process, compares what each run *requested*
  (`cpus`, `memory`) against what it actually *peaked* at (`%cpu`, `peak_rss`).
  Both requested and peak values are read straight from the run cache trace and
  taken as the max across a process's tasks (a retried task that used more, or
  was bumped a higher request, is the honest worst case), so the layer needs no
  work directories and is always computed. The efficiency ratio is
  measured-peak / requested; each process is classified per run as **over**
  (below 50% — wasted allocation, e.g. "requested 32 GB, peaked at 4 GB"),
  **tight** (90%+ — risk of OOM kills or CPU throttling), or **ok** in between.
  Surfaced in all three report formats (HTML section + an "Over-provisioned (B)"
  summary card, Markdown table, and an `efficiency` array plus
  `overProvisionedA`/`overProvisionedB` and `tightA`/`tightB` summary counts in
  JSON). Because provisioning is a tuning signal rather than a correctness
  change, this layer is informational only — it never affects `isIdentical()` /
  `--fail-on-change`.
- **Cross-project comparison (`--dir-a` / `--dir-b`)** — the two runs no longer
  have to live in the same project. Previously a single `--dir` resolved both
  runs' `.nextflow/` history, cache, config and params, so you could not compare
  "the same pipeline in two checkouts" (or on two machines). `--dir-a=<dir>` and
  `--dir-b=<dir>` now set each run's project directory independently; each falls
  back to `--dir` when omitted, so existing invocations are unchanged. Run A is
  loaded from and resolved against `dir-a`, run B against `dir-b`: the parameters
  layer reads each run's own `-params-file`, and the configuration layer rebuilds
  each run's effective `nextflow.config` from its own working tree, so a
  `-profile docker` in project A is diffed against project B's config. The
  git-provenance caveat became per-tree: `ConfigProvenance` now carries a
  `crossProject` flag plus each side's directory, current HEAD and dirty state,
  and its warning describes the two working trees separately (`currentRevisionB`,
  `dirtyB`, `dirA`, `dirB` are surfaced in the JSON report). `--last` still needs
  a single history, so it is rejected when combined with differing
  `--dir-a`/`--dir-b`.

### Fixed

- **Diff errors with no message printed a blank line.** `DiffPlugin.exec()`
  reported a caught throwable via `e.message` only, so a message-less exception
  (notably `NullPointerException`) produced a bare `nf-diff:` line with nothing
  after it, while the stack trace went only to the debug-gated log. It now falls
  back to the exception's simple class name, so both the stderr line and the log
  always name the failure.
- **Cache-lock retry backoff was not interruptible.** The backoff between
  attempts to open a contended run cache used Groovy's `sleep()`, which swallows
  `InterruptedException` and clears the interrupt flag, so a `Ctrl-C` during a
  contended open was ignored and the loop kept retrying. It now uses
  `Thread.sleep()`, restoring the interrupt flag and aborting the retry on
  interruption.
- **`GitProvenance` subprocess timeout was ineffective** — the git subprocess's
  stdout/stderr were read inline with `getText()` *before* the timed `waitFor`,
  which blocks until the process exits, so a hung `git` could never be timed out.
  Both streams are now drained on background threads started before `waitFor`, so
  the 5s timeout actually fires and a chatty command cannot deadlock on a full
  pipe buffer.

## [0.2.0] - 2026-09-08

### Added

- **Line-level output diffing** — under `--diff-outputs`, a file classified as
  *changed* that is text on both sides is now additionally diffed line by line
  (reusing the same `LineDiff` engine as `--diff-logs`), so the report answers
  *what* changed rather than merely *that* it changed — a VCF, CSV, JSON, or
  report file shows its added/removed lines inline. `OutputComparator` sniffs
  the head of each changed file for a NUL byte; binary files fall back to the
  existing size/hash verdict and produce no line diff. Reads are bounded: the
  first `--outputs-max-lines` lines (new option, default `1000`) and a hard byte
  cap, so a huge file never blows up memory, with a `truncated` marker when a
  cap dropped content. Surfaced in all three report formats (HTML unified-diff
  pane with an added/removed line count, Markdown fenced `diff` block, and
  `diff`/`linesAdded`/`linesRemoved`/`truncated` fields on each output file in
  JSON). This enriches the existing layer only — an output change still counts
  toward the "identical" verdict and `--fail-on-change` exactly as before.
- **Config-provenance caveat** — the configuration layer now inspects the git
  state of the working tree it resolves config from and warns when that tree has
  drifted from the revision a run was actually launched at. Because
  `ConfigLoader` rebuilds each run's effective config from the files *as they
  exist now*, a run launched at commit A and re-run at commit B have their
  configs both resolved against whatever is checked out now — silently masking
  config differences driven by code changes between those revisions. The
  metadata layer already records each run's `revisionId`; this compares it to
  the current `HEAD` (via `git rev-parse`, prefix-matching abbreviated ids) and
  also flags an uncommitted (dirty) working tree. When either run drifted, or
  the tree is dirty, a prominent caveat is surfaced in all three report formats
  (HTML warning banner, Markdown blockquote, and a `configProvenance` object
  with `driftedA`/`driftedB`/`workingTreeDirty`/`warning` fields in JSON). Git
  state is inspected best-effort — a non-git project, missing `git`, or a
  command timeout degrades to "unknown" without breaking the diff. The caveat is
  informational only: it never affects the "identical" verdict or
  `--fail-on-change`.
- **Software & versions diffing** — a new always-on layer that compares, per
  process, the distinct container image(s) and Conda package spec(s) that
  process's tasks ran with in each run. Both values are read straight from the
  run cache's trace records, so the layer needs no work directories and is
  always computed. It answers "did a tool version change?" directly — e.g.
  `biocontainers/fastqc:0.11.9` → `biocontainers/fastqc:0.12.1` — instead of
  leaving it buried in the per-task container field. A process present in only
  one run is added/removed; a process in both whose container or Conda set
  differs is flagged changed. A changed software environment counts toward the
  "identical" verdict and `--fail-on-change`, which also makes a Conda-only
  change (previously invisible to the task layer) break identity. Surfaced in
  all three report formats (HTML section + summary card, Markdown section +
  summary column, and a `software` array with a `softwareChanged` summary count
  in JSON).
- **Output-file diffing** — a new opt-in `--diff-outputs` layer that compares
  the files each task matched in both runs wrote to its work directory,
  classifying them as added / removed / changed / unchanged. Files are compared
  by size first, then by a streamed SHA-256 for same-size files. Staged inputs
  (symlinks) and Nextflow control files (`.command.*`, `.exitcode`) are skipped;
  cache-resumed tasks that share a work directory short-circuit as identical.
  Unlike the performance-regressions layer, an output-file change counts toward
  the "identical" verdict and `--fail-on-change`, so this is the layer that
  answers "did my pipeline actually produce different results?".
- **`--outputs-max-bytes=<n>`** — caps the size of same-size files that are
  hashed under `--diff-outputs`; larger files are reported content-unverified.
  Default `0` means no limit.
- Output diffs are surfaced in all three report formats (HTML, JSON, Markdown),
  with an `outputsChanged` count in the JSON/HTML summary.
- **Failure / log diffing** — a new opt-in `--diff-logs` layer that compares the
  standard log files (`.command.out`, `.command.err`, `.command.log`) each
  matched task wrote to its work directory, line by line. It surfaces the
  exit-code and status change alongside the log contents, so a task that went
  from exit 0 to exit 1 can be inspected side by side — answering not *that* a
  task failed but *what it printed* before it did. Reads are bounded (tailed to
  a line cap and a hard byte cap) so an enormous log never blows up memory, and
  tasks sharing a work directory (cache-resumed) short-circuit as identical.
  Because task stdout/stderr legitimately varies between runs (timestamps,
  paths, ordering), this layer is **informational only**: it never affects the
  "identical" verdict or `--fail-on-change` — the exit-code change already
  captured by the per-task diff does that.
- **`--logs-max-lines=<n>`** — keeps only the last `<n>` lines of each log file
  before diffing under `--diff-logs` (default `200`).
- Log diffs are surfaced in all three report formats (HTML, JSON, Markdown),
  with a `logsChanged` count in the JSON/HTML summary.

### Fixed

- **`--last` and bare boolean flags dropped by the plugin launcher** — Nextflow's
  `plugin` launcher rewrites forwarded arguments before they reach the verb: a
  bare `--flag` arrives as `--flag true`, and `--opt=value` arrives
  space-separated as `--opt value`. The `diff` parser assumed the inline `=`
  form survived, so `nextflow plugin nf-diff:diff --last` reached it as
  `['--last', 'true']` and the injected `true` leaked into the positional list,
  tripping the "--last cannot be combined with explicit run identifiers" guard.
  The same latent bug affected `--last=N` and every bare boolean flag
  (`--fail-on-change`, `--verbose`, `--diff-outputs`, `--diff-logs`). The parser
  now tolerates the launcher-normalized forms, consuming an injected/inline
  `true`/`false` (or an integer for `--last N`) instead of treating it as a
  positional run identifier.

## [0.1.0] - 2026-09-08

First release. `nf-diff` is a Nextflow plugin that adds a `diff` CLI verb to
compare two runs from the local `.nextflow/history` and cache, and render a
readable report of what changed. It never re-executes anything — each run is
reconstructed entirely from local state via Nextflow's own history and cache
APIs.

### Added

- **`diff` command** — `nextflow plugin nf-diff:diff <runA> <runB>`, resolving
  runs by name or session-id prefix from `.nextflow/history`.
- **Five comparison layers:**
  - **Run metadata** — run-level field diffs (status, revision, command, …).
  - **Parameters & options** — the resolved launch flags, splitting Nextflow
    options (`-profile`, `-r`) from pipeline params (`--genome`, `--input`)
    and diffing them flag by flag. `-params-file` (JSON/YAML) contents are
    parsed, flattened to dotted keys, and merged under the command line with
    Nextflow's precedence; each value is tagged by source (`CLI`, `file`,
    `CLI+file`).
  - **Resolved configuration** — the effective `nextflow.config` rebuilt with
    Nextflow's `ConfigBuilder` (applying each run's `-profile`/`-c`), flattened
    to dotted keys (`process.cpus`, `docker.enabled`) and diffed.
  - **Process topology** — task counts per process, classified as
    added / removed / changed / unchanged.
  - **Per-task detail** — tasks matched across runs (by name, falling back to
    process + tag) with per-field diffs of status, exit code, container,
    script, requested resources, and measured usage.
- **Performance-regressions layer** — derived from matched tasks' numeric trace
  metrics (`realtime`, `peak_rss`); flags each metric that moved by at least
  `--perf-threshold` percent (default `25`), sorted worst-regression first, and
  notes whether both tasks shared a cache hash ("same work"). Informational
  only — never affects the "identical" verdict or `--fail-on-change`.
- **Recompute count** — matched tasks whose cache hash differs, i.e. work
  re-executed rather than resumed.
- **Meaningful-change filtering** — fields that always differ between two runs
  (run name, session id, timestamps, work dir, wall/real time, resource usage,
  and noisy options like `-name`, `-resume`, `-with-tower`) are shown for
  context but excluded from change detection unless `--verbose` is set.
- **Output formats** — self-contained HTML report (inline CSS/JS/SVG, light/dark
  theme, no network assets) by default; `--format=json` for machine-readable
  output and `--format=md` for a Markdown report suited to PR comments.
- **CLI options:**
  - `-l`, `--last[=N]` — compare recent runs from history (bare `--last`
    compares the two most recent; `--last=N` compares the run N-before-latest
    against the latest).
  - `--only=<globs>` / `--exclude=<globs>` — restrict the comparison by
    process-name globs (`*` spans `:` scopes).
  - `--perf-threshold=<pct>` — threshold for the performance-regressions layer.
  - `--output=<file>` — report path; `-` streams the report to stdout (the
    human summary is redirected to stderr to keep the stream clean).
  - `--dir=<dir>` — project directory containing `.nextflow/`.
  - `--fail-on-change` — exit with code `3` when the runs are not identical
    (for CI).
  - `-v`, `--verbose`, `--all` — flag always-changing fields too.
- **Exit codes** — `0` success, `1` runtime error, `2` usage error, `3` runs
  differ with `--fail-on-change`.

### Requirements

- Nextflow `>= 25.04.0`
- Java 17+

[0.1.0]: https://github.com/mribeirodantas/nf-diff/releases/tag/v0.1.0
