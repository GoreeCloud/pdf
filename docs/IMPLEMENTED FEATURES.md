# Implemented features

Authority: GoreeCloud founder | Internal revision: rev.3 | Last edited: 2026-12-15T08:47:10+00:00 | External edition: not assigned

Imported PageColumnLayout plus original LayoutAnalyzer: finite bounded coordinate validation and immutable output. Local Java 21 tests cover single/two-column recognition and adapter invalid input. See CI and exact revision evidence. Not a PDF parser or redaction engine.

Merged baseline: PdfBoxEngine accepts controlled PDF bytes, inspects page count, media dimensions, rotation, title/author/subject and SHA-256. Rotation 90/180/270 degrees returns a defensive copy of a separate derivative; original bytes unchanged; output reopened and page geometry checked. Eleven new synthetic tests cover preservation, text retention, wrapping, bounds, invalid input, encrypted/form rejection and defensive copying. Local 26/26 tests passed. Not production-qualified or a strict PDF validator; no real-document fidelity certification.

Development candidate: separate-process PdfWorker for controlled PDF rotation; ten additional synthetic tests, 36 total locally. Private scratch directory, isolated JVM heap setting, explicit deadline/cancellation, input/output byte bounds, typed outcomes, original and derivative hashes, concurrent-job separation and cleanup. Actual OS sandbox/egress, native resource bounds, process-tree containment and durable job recovery remain unqualified.
