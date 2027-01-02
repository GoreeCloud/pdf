# Architecture

Authority: GoreeCloud founder | Internal revision: rev.5 | Last edited: 2027-01-02T01:23:30+00:00 | External edition: not assigned

Original validated geometry adapter -> imported layout algorithm -> immutable geometry result. Bound page width, line count and finite ordered coordinates. Separate PdfBoxEngine adapter parses controlled PDF bytes, returns bounded metadata and geometry, and rotates a selected page into a separate derivative; reopened output page count, dimensions and rotation are checked. Both hashes are retained in the returned immutable data. Algorithm is capped at two columns and assumes a centered gutter and pre-split text lines; not a security decision. Future unified API owns authorization, orchestration, job state, immutable originals, validated derivatives, isolated workers, and replaceable PDF, optimization, rendering, OCR, conversion and standards-validation engines. No network service or persistent storage exists in this baseline.

## Sandboxed worker

`PdfWorker` checks the size, header, page, rotation and deadline, then hands the document to a fixed Java entry point inside `Sandbox`. The calling process never parses the document. Documents travel through pipes and are never written to the host's disk, so a crash of the host or of the calling process leaves no document behind.

Every layer is required. If one is missing, the result is `SANDBOX_UNAVAILABLE` and the document is not handed over. There is no unsandboxed fallback.

| Layer | What it enforces |
| --- | --- |
| systemd scope (control group) | 640 MiB memory, no swap, 64 tasks, two processors' worth of time, 65 seconds of run time |
| Bubblewrap namespaces | Own user, process, network, IPC, host name and control group view; no capabilities; no further user namespaces |
| Read-only view | Only system libraries, `prlimit`, the Java runtime with its linked settings, and the worker's own classes; 32 MiB of temporary memory storage at `/tmp` is the only writable place |
| Process limits | 2 GiB address space, 120 seconds of processor time, 32 MiB files, 256 open files, 64 processes, no core dumps |
| Java limits | 192 MiB heap, 96 MiB class data, 16 MiB direct memory |

Two checks run before any document byte is sent. The worker confirms from inside that it has no capabilities, no new privileges, no network, no host folders and the expected limits. The caller confirms from outside that the kernel holds the control group limits. Deadline, cancellation and failure end the whole control group, and the call returns only when it is empty. The kernel also ends the job when the calling thread ends, so use a platform thread. The result carries SHA-256 values of the original and the derivative.

Needed on the host: Linux with control groups version 2, a running systemd user manager, Bubblewrap 0.8 or later, util-linux and Java 21. Not covered yet: a system-call filter, a strictly minimal Java runtime, authentication, and durable jobs.

## Page operations

Extract, split and merge build new documents. `PageAssembler` copies each chosen page, opens the result again, and compares page count, boxes, rotation and the unpacked drawing instructions of every page with its source. The original never changes.

- **Removed pages are really gone.** PDFs often share one list of fonts and images between pages. Only entries that a page uses travel with it. Page previews and private editor data are left out.
- **Refused instead of damaged:** encrypted or signed documents, forms, outlines, named destinations, annotations including links, tagged structure, layers, article threads and unknown page entries. Keeping these intact comes later.
- **Not carried over:** page labels, output intents, document-level metadata streams and viewer settings. A result must therefore not be presented as PDF/A. Extract and split keep title, author and subject; merge sets none.
- **Known limit:** a reusable drawing keeps all resources that it brings itself, even unused ones. This is not a redaction tool.

`Frames` carries several documents through one pipe. The caller treats what the worker returns as hostile: counts and lengths are bounded, and nothing may be left over.
