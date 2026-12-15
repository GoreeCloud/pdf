# GoreeCloud PDF

Authority: GoreeCloud founder | Internal revision: rev.3 | Last edited: 2026-12-15T08:47:10+00:00 | External edition: not assigned


Every document. Every tool. Under your control.

GoreeCloud PDF is a private, local-first PDF processing and document automation product. Development source implements bounded text-column analysis, controlled-input PDF inspection and single-page rotation with hash-linked, reopened derivatives. Not qualified for untrusted PDFs. Merge/split, OCR, conversion, rendering, redaction, services and clients are not implemented.

## Verify
Java 21, Bash, curl and sha256sum are required. Run `bash scripts/verify.sh`; runtime and test artifacts are retrieved from Maven Central and SHA-256 checked. No document files or credentials are required.

[Architecture](ARCHITECTURE.md) · [Imports](IMPORTS.md) · [Features](docs/FEATURES.md) · [Roadmap](docs/ROADMAP.md) · [Security](SECURITY.md)

## Licensing
Original source and documentation: [MIT](LICENSE). Imported Stirling source and tests retain the [upstream license](imported/stirling/LICENSE). The MIT grant does not license external trademarks, dependencies or future third-party components. No upstream interface or proprietary engine is included.

Controlled-input Linux/POSIX worker: run selected-page rotation in a separate Java 21 process via PdfWorker.rotate, with a trusted operator-provided scratch directory, positive deadline up to 60 seconds and cooperative cancellation callback. No untrusted-document support, OS sandbox or network API. Tests use synthetic documents only.
