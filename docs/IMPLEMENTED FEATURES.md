# Implemented features

Authority: GoreeCloud founder | Internal revision: rev.4 | Last edited: 2027-01-02T01:18:04+00:00 | External edition: not assigned

Imported PageColumnLayout plus original LayoutAnalyzer: finite bounded coordinate validation and immutable output. Local Java 21 tests cover single/two-column recognition and adapter invalid input. See CI and exact revision evidence. Not a PDF parser or redaction engine.

Merged baseline: PdfBoxEngine accepts controlled PDF bytes, inspects page count, media dimensions, rotation, title/author/subject and SHA-256. Rotation 90/180/270 degrees returns a defensive copy of a separate derivative; original bytes unchanged; output reopened and page geometry checked. Eleven new synthetic tests cover preservation, text retention, wrapping, bounds, invalid input, encrypted/form rejection and defensive copying. Local 26/26 tests passed. Not production-qualified or a strict PDF validator; no real-document fidelity certification.

Sandboxed PdfWorker for page rotation (Linux): required control group, Bubblewrap and process limits; no network or host files; documents stay in memory; deadline, cancellation and whole-job termination; limited output; typed results; original and derivative hashes; separate concurrent jobs. 51 tests in total, 16 of them attack the real sandbox. Not covered: a system-call filter, durable jobs, or qualification for strangers' PDFs. See [Sandboxed worker](../ARCHITECTURE.md#sandboxed-worker).
