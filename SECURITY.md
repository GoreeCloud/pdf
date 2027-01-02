# Security

Authority: GoreeCloud founder | Internal revision: rev.6 | Last edited: 2027-01-02T08:00:58+00:00 | External edition: not assigned

Initial layout component accepts bounded text coordinates. PDFBoxEngine accepts controlled development PDF inputs only: 16 MiB input, 32 MiB output, 500 pages, 4096-character metadata bounds; rejects encryption and selected complex structures during rotation. These checks are not a sandbox, strict conformance validator, or proof that arbitrary PDFs are safe. Parsing occurs before page/metadata limits; parser expansion, actions, signatures, hidden content and resource use require separately qualified process isolation and policy enforcement. No untrusted upload interface. No server, authentication, redaction, external calls or production deployment. Do not use the layout heuristic for security-critical decisions. Qualify parser sandboxing, resource limits, tenant boundaries, signature handling, permanent redaction validation, encrypted storage, egress policy, privacy and backup/recovery before broader processing. Report security problems to GoreeCloud Support, as described under [Report a problem](#report-a-problem). Do not publish document samples, secrets or personal data.

2026-12-15: OSV package-level assessment returned GHSA-rqfh-9r24-8c9r for test-only AssertJ 3.27.6; upgraded to 3.27.7. All six exact direct package queries returned no matching records after upgrade. The prior Trivy run did not identify Java artifacts; no clean bill of health is inferred from it. Apache PDFBox security model expressly excludes certain resource-exhaustion conditions; independent worker/process isolation, full dependency and embedded-component assessment, and release security review remain mandatory. Controlled development input only.

2027-01-01: PdfWorker now runs only inside an operating-system sandbox and refuses to work without it. See [Sandboxed worker](ARCHITECTURE.md#sandboxed-worker) for the layers. This replaces the earlier child process, which could reach the host's files and network. Tests play a taken-over worker and try to read host files, write outside the temporary folder, reach the host's network, see host processes and variables, exhaust threads, heap, native memory and output, leave child processes behind, and survive a killed caller. Each attempt must fail. Missing tools, missing host limits and a shared network must each stop the job before the document is handed over.

Remaining risk: the sandbox shares the host's kernel and has no system-call filter yet, so a kernel flaw could still be used to get out. The job runs as the caller's own system user, mapped into a separate user namespace. Self-reviewed by the author's side; no independent assessment. Do not open an upload path for strangers' PDFs, and do not use this alone as a border between people, until the system-call filter, authentication and the full dependency assessment are done.

## Report a problem

Security problems in PDF go to **GoreeCloud Support**, like those of every GoreeCloud product. Please don't open a public issue.

1. Open the [private form](https://github.com/GoreeCloud/support/security/advisories/new). Only GoreeCloud can read what you write there. You need a GitHub account.
2. Write "PDF", and the version or the commit.
3. Say what happens and how to make it happen again. Leave out passwords, keys and personal data, yours and those of other people.

Support has no server of its own yet. Until it has, this form on GitHub takes its place.
