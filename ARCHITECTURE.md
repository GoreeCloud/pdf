# Architecture

Authority: GoreeCloud founder | Internal revision: rev.1 | Last edited: 2026-12-15T08:17:49+00:00 | External edition: not assigned

Original validated geometry adapter -> imported layout algorithm -> immutable geometry result. Bound page width, line count and finite ordered coordinates. No PDF bytes are parsed. Algorithm is capped at two columns and assumes a centered gutter and pre-split text lines; not a security decision. Future unified API owns authorization, orchestration, job state, immutable originals, validated derivatives, isolated workers, and replaceable PDF, optimization, rendering, OCR, conversion and standards-validation engines. No network service or persistent storage exists in this baseline.
