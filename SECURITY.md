# Security Policy

## Supported Versions

| Version | Supported |
| ------- | --------- |
| 1.13.x  | Yes       |

## Threat Model

Pele Kotlin parses untrusted Mermaid diagram text and emits SVG markup. The library enforces:

- Input size, edge count, recursion depth, and output size limits (`ParseOptions`, `RenderOptions`)
- Strict SVG element, attribute, style property, and URL scheme sanitization (`linkSchemes`, `imageSchemes`)

## Reporting a Vulnerability

Please **do not** report security vulnerabilities through public GitHub issues.

Instead, report vulnerabilities privately via [GitHub Security Advisories](https://github.com/Reaziii/pele_kotlin/security/advisories/new) on this repository. Include:

- A clear description of the vulnerability and affected API/diagram type
- Minimal Mermaid input or reproduction steps
- Impact assessment (e.g., XSS/SVG injection, ReDoS, uncontrolled resource consumption)

We will acknowledge receipt promptly and work on a fix and advisory before public disclosure.
