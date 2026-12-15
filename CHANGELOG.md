# Changelog

Authority: GoreeCloud founder | Internal revision: rev.5 | Last edited: 2026-12-15T08:47:10+00:00 | External edition: not assigned

2026-12-15 — Initial isolated geometry-analysis source baseline, upstream tests, original adapter, provenance and verification workflow. No release or deployment.

2026-12-15 — Add PDFBox 3.0.8 pinned core dependencies, preserved notices, controlled PDF inspection, SHA-256 provenance and verified single-page rotation. Eleven synthetic regression tests added; no release.

2026-12-15 — Correct test-only AssertJ security advisory via 3.27.7 pin; add dependency inventory and scoped package-advisory evidence. No release or production qualification.

2026-12-15 — Add bounded transient Maven download retry after hosted HTTP 429; TLS restrictions and exact SHA-256 verification remain unchanged. No bypass or fallback artifact source.

2026-12-15 — Add original controlled-input PdfWorker and internal worker entry point for separate JVM rotation. Ten worker tests cover success, input/hash preservation, pre/in-flight cancellation, deadline, malformed/invalid requests, symlink rejection, private scratch mode, concurrent outputs and cleanup/recovery. 36 total local tests. No dependency additions, OS sandbox, release or deployment.
