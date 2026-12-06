# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.13.0] - 2026-12-06

### Added
- Initial pure Kotlin/JVM port of `obsidianmd/pele` (`1.13.0`) with zero external runtime dependencies.
- Support for all 33 diagram types (`flowchart`, `sequence`, `class`, `state`, `er`, `pie`, `gantt`, `gitGraph`, `mindmap`, `timeline`, `journey`, `xychart`, `quadrantChart`, `requirement`, `c4`, `sankey`, `block`, `packet`, `kanban`, `architecture`, `radar`, `treemap`, `info`, `agentflow`, `usecase`, `railroad`, `treeView`, `venn`, `cynefin`, `wardley`, `swimlane`, `ishikawa`, `eventmodeling`).
- `SvgOutputMode.FLATTENED` with `PelePalette` (`LIGHT`, `DARK`, or custom) and `SvgOutputMode.CSS_VARIABLES` for upstream-compatible themeable output.
- Public `Pele` API (`render`, `parse`, `detectType`, `supports`, selective `register` / `clearRegistry`) and CLI entrypoint (`io.pele.PeleCli`).
- Full Maven publishing metadata (`sourcesJar`, `javadocJar`, POM, JitPack configuration) and GitHub Actions CI.
