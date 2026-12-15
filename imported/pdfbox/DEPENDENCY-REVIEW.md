# Dependency review — controlled PDF processing

Authority: GoreeCloud founder | Internal revision: rev.1 | Last edited: 2026-12-15T08:35:36+00:00 | External edition: not assigned

Review date: 2026-12-15. Scope: actual four runtime JARs and two test JARs identified using Syft, exact Maven coordinates queried via OSV querybatch, no private input sent.

| Maven coordinate | Version | Scope | OSV matches after correction |
| --- | --- | --- | --- |
| org.apache.pdfbox:pdfbox | 3.0.8 | runtime | none returned |
| org.apache.pdfbox:pdfbox-io | 3.0.8 | runtime | none returned |
| org.apache.pdfbox:fontbox | 3.0.8 | runtime | none returned |
| commons-logging:commons-logging | 1.4.0 | runtime | none returned |
| org.junit.platform:junit-platform-console-standalone | 1.13.4 | test | none returned |
| org.assertj:assertj-core | 3.27.7 | test | none returned |

AssertJ 3.27.6 returned GHSA-rqfh-9r24-8c9r; replaced by fixed 3.27.7 and publisher SHA-1 matched. SHA-256 c4a445426c3c2861666863b842cc4ec7bbb1c4226fefd370b6d2fe83d6c4ff0f. Prior Trivy scan had zero recognized language files, so it is not evidence of clearance. No JARs distributed. Embedded components in standalone JARs, signature verification, comprehensive source review, OS/JDK, actual runtime isolation and release-specific security review remain outstanding. PDFBox explicitly warns that resource limits and sandboxing are needed for untrusted documents. No production deployment.

References: https://osv.dev/vulnerability/GHSA-rqfh-9r24-8c9r ; https://pdfbox.apache.org/security.html ; https://api.osv.dev/v1/querybatch.
