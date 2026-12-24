<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# DevToolbox Changelog

## [0.7.4-stable] - 2026-12-24

- REST Services: fix IDE-wide freeze when double-clicking an endpoint whose target file is not yet open — navigation no longer holds a read lock while `FileEditorManager` pumps the EDT (`WriteIntentReadAction can not be called from ReadAction` loop)
- Jasypt: resolve profiles with a missing secret key without scanning project configs on the EDT — config detection now runs on a pooled thread and resumes the detect/edit flow on the EDT
- Docs: record the read-action navigation deadlock gotcha in `AGENTS.md`

## [0.7.3-stable] - 2026-12-22

- Jasypt: unify profile creation and editing into `JasyptProfileDialog` (environment name, secret key, PasswordSafe toggle, 2.x/3.x preset, profile-aware project `Detect`, and collapsible advanced options), persisting keys to `PasswordSafe` only on save
- Jasypt: streamline the tool window into a compact environment bar with clickable preset and key-status badges, auto-prompting and resuming encrypt/decrypt when a key is missing, with live synchronization across all entry points
- Jasypt: add cursor-anchored right-click profile picker (with SpeedSearch, filename match / independent last-action pre-selection, and `+ New Profile...`) when multiple profiles exist, while keeping single-profile actions instant
- Jasypt: add in-place error recovery for all right-click actions — live environment switching and editing inside the decrypt preview dialog, retry/recovery dialog for failed single/batch operations, and clickable `Decrypt Remaining` / `Edit` actions on partial batch failures

## [0.7.2-stable] - 2026-12-21

- REST Services: eliminate horizontal scrolling, switch list items to a 2-line layout (full-width path on line 1, summary/location and right-aligned module badge on line 2), highlight matched search substrings across both lines, and prevent `All methods` dropdown truncation
- Jasypt: fix `ClassNotFoundException: org.jasypt.salt.RandomSaltGenerator` on the IntelliJ EDT by instantiating salt/IV generators with the plugin classloader and wrapping crypto execution with the plugin context classloader
- Jasypt: show decrypted single-value/selection results in a preview dialog with `Copy`, `Replace in Editor`, and `Close` actions instead of silently replacing text in place, and allow decrypting in read-only editors

## [0.7.1-stable] - 2026-12-21

- Fix `NullPointerException` when opening the Dev Toolbox tool window caused by `SegmentedSwitch.SegmentButton` extending `AbstractButton()` without initializing `font` or `model`

## [0.7.0-stable] - 2026-12-21

- Remove JSON Tools and Text Diff tabs to focus the toolbox on REST mapping navigation and Jasypt config utilities
- Add Jasypt encrypt/decrypt tool (`org.jasypt:jasypt:1.9.3`) with single-value and batch YAML/`.properties` modes, `jasypt-spring-boot` 2.x/3.x presets, per-project multi-environment profiles (`dev`/`test`/`prod`, editable, metadata in local `workspace.xml`, secrets encrypted in IDE `PasswordSafe`), automatic project config detection (`jasypt.encryptor.*` and starter version), and editor context menu actions (`Jasypt`) that auto-match the active file's Spring profile name
- Optimize REST search: replace fuzzy char-by-char matching with strict contiguous substring + multi-token AND + HTTP method prefix matching, add relevance ranking (exact > prefix > segment > substring > location), fix `processNames` early-termination bug, deduplicate identical PSI targets, highlight exact matched substrings, and right-align module badges
- Redesign tool window UI in a quiet dark-first style (`ToolboxUi`): rounded hairline cards, segmented switches, collapsible Jasypt advanced options, pill HTTP method badges in a fixed column, and subtle status dot indicator
- Redesign logo and icons as adaptive light/dark SVGs (`pluginIcon.svg`/`_dark.svg`, `devtoolbox.svg`/`_dark.svg`, `endpoint.svg`/`_dark.svg`), replacing the pure-black `search.png` that was invisible on dark tool window stripes

## [0.6.1-stable] - 2026-08-28

- Icons: replace the old magnifier with the Tabler "tools" icon (crossed wrench + screwdriver) for the plugin icon and the Dev Toolbox tool window / Search Everywhere icons

## [0.6.0-stable] - 2026-08-28

- Text Diff: rebuilt on the IDE's own diff viewer — line numbers, changed-line and intra-line word highlighting, gutter markers, change navigation and side swapping come from the platform; both panes stay editable with live re-diff, and both sides switching to valid JSON enables syntax coloring
- JSON Tools: add collapsible JSON tree view (expand/collapse all, node selection highlights the source range) and multi-document sub-tabs (per-tab close button, "+" button placed inline right after the open tabs)
- JSON Tools: editor upgraded to line-numbered, syntax-colored editor; minify/indent rewritten as value-tree serializers (fixes minify being a no-op and format double-indenting already-formatted input)
- REST Services: resolve endpoint path from the method javadoc ("GET /path" line) when a mapping annotation carries no value/path (bare-annotation Feign clients)

## [0.5.0-stable] - 2026-08-28

- Rename plugin to DevToolbox (fork of RestfulHelper, self-use)
- Add Dev Toolbox tool window with JSON tools (format / minify / escape / unescape)
- Add text diff tool window

- Resolve [issue-51](https://github.com/Nayacco/RestfulHelper/issues/51)

## [0.4.4-stable] - 2024-11-17

- Support IntelliJ IDEA 2024.3
- Upgrade Kotlin to 2.0.21
- Upgrade org.jetbrains.intellij.platform to 2.1.0
- Upgrade platformVersion to 2024.3

## [0.4.3-stable]

- Support IntelliJ IDEA 2024.2
- Upgrade Gradle to 8.9
- Upgrade Kotlin to 1.9.24
- Upgrade org.jetbrains.intellij.platform to 2.0.0
- Remove deprecated api org.apache.commons.lang.StringEscapeUtils
- Upgrade Java to 21

## [0.4.2-stable]

- Support IntelliJ IDEA 2024.1

## [0.4.0-stable]

- Support IntelliJ IDEA 2023.3

## [0.3.0-stable]

- Support IntelliJ IDEA 2023.2
- Add module name to location

## [0.2.8-stable]

- Support IntelliJ IDEA 2023.1
- Upgrade Gradle to 8.0.2
- Upgrade org.jetbrains.kotlin.jvm to 1.8.10
- Upgrade org.jetbrains.intellij to 1.13.3

## [0.2.7-stable]

- Support IntelliJ IDEA 2022.3
- Upgrade org.jetbrains.intellij to 1.10.0

## [0.2.6-stable]

- Support IntelliJ IDEA 2022.2
- Upgrade Java to 17
- Remove deprecated api
- Upgrade Gradle to 7.5
- Upgrade org.jetbrains.intellij to 1.7.0
- Upgrade org.jetbrains.changelog to 1.3.1

## [0.2.5-stable]

- Support IntelliJ IDEA 2022.1
- Upgrade Gradle to 7.4.2
- Upgrade org.jetbrains.intellij to 1.5.2
- Upgrade org.jetbrains.kotlin.jvm to 1.6.20

## [0.2.4-stable]

- Remove deprecated api
- Fix the problem of incorrectly identifying mybatis annotations

## [0.2.2-stable]

- Support IntelliJ IDEA 2021.3

## [0.2.1-stable]

### Fix

- Support IntelliJ IDEA higher than 2021.2

## [0.2.0-stable]

### Fix

- remove internal api

## [0.1.0-stable.1]

### Added

- 🎉 release for 2021.2

[Unreleased]: https://github.com/Nayacco/RestfulHelper/compare/v0.4.4-stable...HEAD
[0.4.4-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.4.3-stable...v0.4.4-stable
[0.4.3-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.4.2-stable...v0.4.3-stable
[0.4.2-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.4.0-stable...v0.4.2-stable
[0.4.0-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.3.0-stable...v0.4.0-stable
[0.3.0-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.2.8-stable...v0.3.0-stable
[0.2.8-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.2.7-stable...v0.2.8-stable
[0.2.7-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.2.6-stable...v0.2.7-stable
[0.2.6-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.2.5-stable...v0.2.6-stable
[0.2.5-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.2.4-stable...v0.2.5-stable
[0.2.4-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.2.2-stable...v0.2.4-stable
[0.2.2-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.2.1-stable...v0.2.2-stable
[0.2.1-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.2.0-stable...v0.2.1-stable
[0.2.0-stable]: https://github.com/Nayacco/RestfulHelper/compare/v0.1.0-stable.1...v0.2.0-stable
[0.1.0-stable.1]: https://github.com/Nayacco/RestfulHelper/commits/v0.1.0-stable.1
