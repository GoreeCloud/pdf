# Architecture

Authority: GoreeCloud founder | Internal revision: rev.2 | Last edited: 2026-12-15T08:25:37+00:00 | External edition: not assigned

Original validated geometry adapter -> imported layout algorithm -> immutable geometry result. Bound page width, line count and finite ordered coordinates. Separate PdfBoxEngine adapter parses controlled PDF bytes, returns bounded metadata and geometry, and rotates a selected page into a separate derivative; reopened output page count, dimensions and rotation are checked. Both hashes are retained in the returned immutable data. Algorithm is capped at two columns and assumes a centered gutter and pre-split text lines; not a security decision. Future unified API owns authorization, orchestration, job state, immutable originals, validated derivatives, isolated workers, and replaceable PDF, optimization, rendering, OCR, conversion and standards-validation engines. No network service or persistent storage exists in this baseline.
