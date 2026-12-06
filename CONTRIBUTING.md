# Contributing to Pele Kotlin

Thank you for considering contributing to **Pele Kotlin**!

## Development Setup

- **JDK**: Java 17 or newer to run Gradle (library targets Java 11 bytecode)
- **Build & Test**:

```bash
./gradlew check
```

To publish a local snapshot for testing in another Gradle project:

```bash
./gradlew publishToMavenLocal
```

## Guidelines

1. **Zero external runtime dependencies**: Keep `implementation` dependencies empty so `io.pele:pele` remains a standalone pure-Kotlin library.
2. **Upstream parity**: Diagram syntax, layout, and `SvgOutputMode.CSS_VARIABLES` output should remain faithful to upstream [`obsidianmd/pele`](https://github.com/obsidianmd/pele).
3. **Safety & invariants**: Any parser or SVG change must preserve `SecurityAndApiTest` guarantees (no `NaN`/`Infinity`, no disallowed tags/attributes/URLs, bounded recursion and edge limits).
4. **Tests**: Ensure `./gradlew test` passes completely (including oracle, layout, flattener, security, and stress tests), and add unit tests for new behavior or bug fixes.

## Pull Requests

1. Fork the repository and create a branch from `main`.
2. Make focused, well-tested changes.
3. Run `./gradlew check` locally before pushing.
4. Open a pull request describing the motivation, changes, and verification steps.
