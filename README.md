# Pele Kotlin

[![CI](https://github.com/Reaziii/pele_kotlin/actions/workflows/ci.yml/badge.svg)](https://github.com/Reaziii/pele_kotlin/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![JitPack](https://jitpack.io/v/Reaziii/pele_kotlin.svg)](https://jitpack.io/#Reaziii/pele_kotlin)

A pure Kotlin/JVM Mermaid diagram parser and SVG renderer with zero external runtime dependencies, ported from [obsidianmd/pele](https://github.com/obsidianmd/pele) (`1.13.0`).

## Features

- **Zero runtime dependencies** — pure Kotlin/JVM (Java 11+ bytecode).
- **33 diagram types** — flowchart, sequence, class, state, ER, C4, Gantt, gitGraph, mindmap, timeline, journey, xychart, quadrantChart, requirement, sankey, block, packet, kanban, architecture, radar, treemap, info, agentflow, usecase, railroad, treeView, venn, cynefin, wardley, swimlane, ishikawa, eventmodeling, plus `flowchart-elk`.
- **Two SVG output modes**:
  - `SvgOutputMode.FLATTENED` (default): Static SVG 1.1 with resolved colors via `PelePalette` (`PelePalette.LIGHT`, `PelePalette.DARK`, or custom palettes) for Android/JVM SVG renderers without CSS variable support.
  - `SvgOutputMode.CSS_VARIABLES`: Themeable SVG using CSS custom properties (`--pele-*` / `--_*`), matching upstream `pele`.
- **Selective registration** — register all diagrams (default) or only the `DiagramType`s you need via `Pele.clearRegistry()` and `Pele.register(...)`.

## Installation

### JitPack

Add JitPack to your repositories in `settings.gradle.kts` (or `build.gradle.kts`):

```kotlin
dependencyResolutionManagement {
  repositories {
    mavenCentral()
    maven { url = uri("https://jitpack.io") }
  }
}
```

Add the dependency:

```kotlin
dependencies {
  implementation("com.github.Reaziii:pele_kotlin:1.13.0")
}
```

### Maven Local

Publish from source to `~/.m2/repository`:

```bash
./gradlew publishToMavenLocal
```

```kotlin
repositories {
  mavenLocal()
  mavenCentral()
}

dependencies {
  implementation("io.pele:pele:1.13.0")
}
```

## Quick Start

```kotlin
import io.pele.Pele
import io.pele.types.PelePalette
import io.pele.types.RenderOptions
import io.pele.types.SvgOutputMode

fun main() {
  val source = """
    flowchart LR
      A[Start] --> B{Valid?}
      B -->|Yes| C[Render SVG]
      B -->|No| D[Report Error]
  """.trimIndent()

  // Static SVG 1.1 with light palette (default)
  val light = Pele.render(source)

  // Static SVG 1.1 with dark palette
  val dark = Pele.render(
    source,
    RenderOptions(
      outputMode = SvgOutputMode.FLATTENED,
      palette = PelePalette.DARK,
    ),
  )

  // Themeable CSS-variable SVG
  val css = Pele.render(
    source,
    RenderOptions(outputMode = SvgOutputMode.CSS_VARIABLES),
  )

  println("${light.type} (${light.width}x${light.height}): ${light.svg.length} chars")
}
```

### Parse & Render Separately

```kotlin
val model = Pele.parse(source)
val light = Pele.render(model, RenderOptions(palette = PelePalette.LIGHT))
val dark = Pele.render(model, RenderOptions(palette = PelePalette.DARK))
```

### Selective Diagram Registration

```kotlin
import io.pele.detect.DiagramType

Pele.clearRegistry()
Pele.register(DiagramType.FLOWCHART, DiagramType.SEQUENCE)
```

## CLI

You can also invoke `io.pele.PeleCli` directly on a `.mmd` file:

```text
io.pele.PeleCli <input.mmd> <output.svg> [--mode css|flattened] [--palette light|dark] [--max-width N] [--now EPOCH_MS]
```

## Building & Testing

```bash
./gradlew check
./gradlew publishToMavenLocal
```

## Contributing & Security

- See [CONTRIBUTING.md](CONTRIBUTING.md) for development guidelines and pull request instructions.
- See [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) for community standards.
- See [SECURITY.md](SECURITY.md) for reporting security vulnerabilities.
- See [CHANGELOG.md](CHANGELOG.md) for release history.

## License

MIT — see [LICENSE](LICENSE).
