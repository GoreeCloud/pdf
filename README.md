# GoreeCloud PDF

Authority: GoreeCloud founder | Internal revision: rev.5 | Last edited: 2027-01-02T01:23:30+00:00 | External edition: not assigned


Every document. Every tool. Under your control.

GoreeCloud PDF is a private, local-first PDF processing and document automation product. Development source implements bounded text-column analysis, PDF inspection, and page rotation, extraction, splitting and merging in a sandboxed worker with hash-linked, reopened derivatives. In development; not yet qualified for untrusted PDFs. OCR, conversion, rendering, redaction, services and clients are not implemented.

## Verify
Linux with control groups version 2, a running systemd user manager, Bubblewrap 0.8 or later, util-linux, Java 21, Bash, curl and sha256sum are required. The tests attack the real sandbox, so they fail on a host that cannot provide one. Run `bash scripts/verify.sh`; runtime and test artifacts are retrieved from Maven Central and SHA-256 checked. No document files or credentials are required.

[Architecture](ARCHITECTURE.md) · [Imports](IMPORTS.md) · [Features](docs/FEATURES.md) · [Roadmap](docs/ROADMAP.md) · [Security](SECURITY.md)

## Licensing
Original source and documentation: [MIT](LICENSE). Imported Stirling source and tests retain the [upstream license](imported/stirling/LICENSE). The MIT grant does not license external trademarks, dependencies or future third-party components. No upstream interface or proprietary engine is included.

## Worker

`PdfWorker` runs every operation inside a [fail-closed sandbox](ARCHITECTURE.md#sandboxed-worker): no network, no host files, and fixed limits for memory, processor time, processes and output. Deadlines go up to 60 seconds. If the host cannot provide every protection, the document is not opened. Linux only. Tests use synthetic documents only.

| Call | Result |
| --- | --- |
| `rotate(pdf, page, degrees, …)` | The same document with one page turned by 90, 180 or 270 degrees |
| `extract(pdf, pages, …)` | A new document with the chosen pages in the chosen order; also reorders and removes pages |
| `split(pdf, parts, …)` | One new document for each list of pages |
| `splitEvery(pdf, count, …)` | One new document for every so many pages |
| `merge(pdfs, …)` | One document from 2 to 50 documents |

Each call also takes a deadline and a cancellation check. Limits: 16 MiB input, 32 MiB output and 500 pages. Documents with features that would be damaged are [refused](ARCHITECTURE.md#page-operations).
