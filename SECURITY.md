# Security

## Reporting

Report a suspected vulnerability privately to the maintainers (ON EBX accelerators team), not in a public issue.

## What the module does to stay safe

**Untrusted files.** Every uploaded file is treated as hostile.
- **File kind:** recognized from its bytes, not its name. A file named `.pdf` that holds text is refused. Old Word `.doc` and unknown binaries are refused.
- **Time:** reading without AI runs in its own thread, with a time limit, and is stopped between pages when its time is up.
- **Concurrency:** at most `ebx.multimodalingestion.local.maxAtOnce` (4) files are read without AI at once. A file that will not stop holds one place, never the server.
- **Size and pages:** at most 50 pages or sheets, 400,000 characters, and 5,000 rows per sheet. Uploads are capped by the setting **Largest file** (20 MB).
- **PDF:** PDFBox buffers into temporary files, not memory.
- **Office files:** an entry that inflates more than 100 times, or one over 100 MB once inflated, is refused (zip bombs). POI refuses duplicate zip entries (CVE-2025-31672).
- **XML:** the parser forbids DTDs, external entities and XInclude, and uses secure processing (no XXE). Depth and pair counts are limited.
- **OCR:** Tesseract runs as a separate program, with a time limit. Its output goes to temporary files, which are deleted afterwards, and the process is killed when its time is up. The language setting is checked before use.

**Stored files.**
- Files are kept under `<EBX home>/multimodal-ingestion/documents/<id>/`.
- File names are cleaned of paths and reserved characters.
- A stored path is checked to stay inside that folder when read back.

**Web pages.**
- Every value is HTML-escaped. JavaScript strings are escaped.
- Page actions are sent by POST.
- Every action checks the person's role on the server: stewards decide and approve (in a request of the workflow, its requester too, in its dataspace), administrators set up document types.

**Writes.**
- Nothing reaches a target table before a steward approves.
- Approval writes with the steward's own session, so EBX's permissions, triggers and validation apply.
- Values still "To check" stop an approval until the steward decides on them.
- **Read documents with approval:** the person who started a request (recorded by the module at launch, not taken from the page) reviews and approves, but only into the request's own child dataspace, with their own EBX rights. The master changes only when a member of the role Steward approves the step and the workflow merges. The workflow model the module installs never replaces one that exists.

**Secrets.**
- The module stores no API key. Keys live in the ebx-connectors connection, encrypted by EBX.
- No key, password or document content is written to the logs.

**Data sent outside.**
- Only `AiGateway` calls an AI model, through ebx-connectors. It sends what `AiPolicy` allows: the whole file, the text with identifiers masked (`Masking`), or nothing. The setting *Without AI*, the *Confidential* tick and each document type's *What the AI may see* can only make this stricter.
- Each call is written to the **AI calls** table before anything is sent; if that write fails, nothing is sent. The rows are read-only on screen.
- Masking patterns are bounded (no nested repetition), so a hostile text cannot make them slow; card and IBAN candidates are checked with their own keys.
- With "Without AI", nothing leaves the server.

**Integration with ebx-connectors.** The module calls the ebx-connectors documents engine through the in-JVM MBean that ebx-connectors publishes for other modules (`com.on.ebx.connectors:type=InJvmMcp`, operation `handle`), with one JSON-RPC message per call. It is a public, documented contract of ebx-connectors, not an internal class. The call is made as the system user after the module's own permission checks, because the engine requires the Connectors MANAGE right that stewards should not hold.

**Running Tesseract.** Text recognition without AI starts the Tesseract program with `ProcessBuilder`: no shell, a fixed executable (`-Debx.multimodalingestion.tesseract`, a usual install path, or `tesseract` on `PATH`), arguments built by the module (never from a file name or a document), a language setting checked against `[A-Za-z_]{2,20}(\+[A-Za-z_]{2,20}){0,5}`, temporary input and output files, and a time limit after which the process is killed. A code scanner may report the process start; this is the reviewed, intended use.

**Public ON EBX API only.** No internal EBX class and no reflection. Dataset permissions, for which there is no public API, are left to an administrator, and the module says which profiles need a rule (`AccessCheck`).

## Third-party libraries

Bundled jars are listed, with their licenses, in `THIRD-PARTY-NOTICES.md`. Each is pinned by SHA-256 (`tools/document-jars.sha256`).

`java -cp "src/main/webapp/WEB-INF/lib/*" tools/DepsCheck.java` lists the jars and asks OSV (https://osv.dev) for the advisories published against them. Only coordinates and versions are sent. `tools/DEPS-KNOWN.txt` lists advisories that were reviewed and accepted.

**Audit of 2026-12-18:** no published advisory affects the bundled versions.

| Library | Version | Advisories checked | Status |
|---|---|---|---|
| PDFBox, FontBox, PDFBox-io | 3.0.5 | CVE-2026-23907 and CVE-2026-33929 are in `pdfbox-examples` only, which is not bundled; older CVEs are fixed in 2.0.24 | not affected. 3.0.8 is available: take it at the next jar refresh |
| POI, POI-OOXML, POI-OOXML-lite | 5.4.0 | CVE-2025-31672, fixed in 5.4.0 | not affected |
| XMLBeans | 5.3.0 | CVE-2021-23926, fixed in 3.0.0 | not affected |
| Commons Compress | 1.26.1 | CVE-2024-25710 and CVE-2024-26308, fixed in 1.26.0 | not affected |
| Commons IO | 2.18.0 | CVE-2024-47554, fixed in 2.14.0 | not affected |
| Jackson core and databind | 2.18.12 | the 2026 advisories (CVE-2026-54512/-54513/-68494/-68497/-83557) are fixed by 2.18.10; the module uses no polymorphic typing | not affected |
| Log4j API | 2.25.5 | CVE-2026-49844, fixed in 2.25.5 | not affected |
| Commons Codec, Collections4, Logging, Math3, SparseBitSet, curvesapi | as pinned | none found | not affected |

Run `java -cp "src/main/webapp/WEB-INF/lib/*" tools/DepsCheck.java --require-osv` on a machine that can reach OSV before each release.

## Known limits

- Without `-Debx.multimodalingestion.tesseract`, Tesseract is searched for on `PATH`. Set the property on production servers.
- The ebx-connectors document reader is not yet hardened against hostile files (its known issue C3-01). The setting **Business users may upload** is off by default for that reason.
