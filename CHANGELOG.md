# Changelog

Authority: GoreeCloud founder | Internal revision: rev.7 | Last edited: 2027-01-02T01:23:30+00:00 | External edition: not assigned

2026-12-15 — Initial isolated geometry-analysis source baseline, upstream tests, original adapter, provenance and verification workflow. No release or deployment.

2026-12-15 — Add PDFBox 3.0.8 pinned core dependencies, preserved notices, controlled PDF inspection, SHA-256 provenance and verified single-page rotation. Eleven synthetic regression tests added; no release.

2026-12-15 — Correct test-only AssertJ security advisory via 3.27.7 pin; add dependency inventory and scoped package-advisory evidence. No release or production qualification.

2026-12-15 — Add bounded transient Maven download retry after hosted HTTP 429; TLS restrictions and exact SHA-256 verification remain unchanged. No bypass or fallback artifact source.

2026-12-15 — Add original controlled-input PdfWorker and internal worker entry point for separate JVM rotation. Ten worker tests cover success, input/hash preservation, pre/in-flight cancellation, deadline, malformed/invalid requests, symlink rejection, private scratch mode, concurrent outputs and cleanup/recovery. 36 total local tests. No dependency additions, OS sandbox, release or deployment.

2027-01-01 — Run the PDF worker only inside a fail-closed Linux sandbox: systemd control group limits, Bubblewrap namespaces, a read-only view without host files, no network, and per-process limits, each checked before the document is sent. Documents no longer touch the host's disk. New results `RESOURCE_LIMIT` and `SANDBOX_UNAVAILABLE`. Breaking: `PdfWorker` no longer takes a scratch folder, and has no mode without the sandbox. 51 tests, 16 of them against the real sandbox. Java's own warnings are kept out of the result channel. No new Java dependencies, release or deployment.

2027-01-01 — Add sandboxed extraction, splitting and merging. Pages are compared with their source after the result is opened again. Fonts, pictures, previews and editor data that the kept pages do not use are left out, so that removed pages are really gone. Documents that would be damaged are refused. 67 tests. No new dependencies, release or deployment.
