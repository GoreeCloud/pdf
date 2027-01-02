# GoreeCloud PDF

Authority: GoreeCloud founder | Internal revision: rev.4 | Last edited: 2027-01-02T01:18:04+00:00 | External edition: not assigned


Every document. Every tool. Under your control.

GoreeCloud PDF is a private, local-first PDF processing and document automation product. Development source implements bounded text-column analysis, PDF inspection, and single-page rotation in a sandboxed worker with hash-linked, reopened derivatives. In development; not yet qualified for untrusted PDFs. Merge/split, OCR, conversion, rendering, redaction, services and clients are not implemented.

## Verify
Linux with control groups version 2, a running systemd user manager, Bubblewrap 0.8 or later, util-linux, Java 21, Bash, curl and sha256sum are required. The tests attack the real sandbox, so they fail on a host that cannot provide one. Run `bash scripts/verify.sh`; runtime and test artifacts are retrieved from Maven Central and SHA-256 checked. No document files or credentials are required.

[Architecture](ARCHITECTURE.md) · [Imports](IMPORTS.md) · [Features](docs/FEATURES.md) · [Roadmap](docs/ROADMAP.md) · [Security](SECURITY.md)

## Licensing
Original source and documentation: [MIT](LICENSE). Imported Stirling source and tests retain the [upstream license](imported/stirling/LICENSE). The MIT grant does not license external trademarks, dependencies or future third-party components. No upstream interface or proprietary engine is included.

## Worker

`new PdfWorker().rotate(pdf, page, degrees, deadline, cancelled)` turns one page by 90, 180 or 270 degrees inside a [fail-closed sandbox](ARCHITECTURE.md#sandboxed-worker): no network, no host files, and fixed limits for memory, processor time, processes and output. Deadlines go up to 60 seconds. If the host cannot provide every protection, the document is not opened. Linux only. Tests use synthetic documents only.
