# Changelog

## 1.1.0 (2026-12, not yet released)

**Read documents with approval (workflow)**
- A new action on every table a document type fills, for business users, stewards and administrators: it starts the workflow *[Multimodal Ingestion] Read documents with approval*, which the module installs and publishes at startup when it is missing (the model is in the war as an EBX Staging archive).
- The person who started it reads documents in a child dataspace of their own with the usual pages, approves into that dataspace, finishes reading and submits; the role Steward compares and approves; the child dataspace is merged. Sent back, it returns to the requester; cancelled, its dataspace is closed.
- Existing workflows are not changed. Public API only (`WorkflowEngine`, `ProcessLauncher`, `WorkflowPublisher`, `ArchiveImportSpec`, `SessionInteraction`).

**AI governance**
- **What the AI may see**, per document type: the whole file, only its text with identifiers masked, or no AI. The setting *How documents are read* and the new **Confidential** tick at upload can only make it stricter.
- **Masking**: e-mail addresses, IBANs, payment card numbers, tax, social security, VAT and company numbers, phone numbers and long account numbers are replaced by placeholders before the text is sent; the real values are put back in the answer, with their page.
- **AI calls**: a new table records every call before it is made (document, for whom, connection, what was sent, size, pages, values masked), then its outcome and duration. No record, no call. Read-only for everyone.
- The Review page says what of the document was sent to an AI.

**Cost**
- An identical file already read with AI reuses that reading and type, with no new call.
- A document type can name its own AI connection.
- Model and token counts are recorded as soon as ebx-connectors reports them.

**One document, several records**
- A document type can read the lines of a table (a quote and its lines) as another document type: one record per line, linked to the document's record. The starter Quote type reads its lines into Quote lines. Lines are read with AI.

**Governed mode**
- An option per document type, off by default: approval writes in a new child dataspace of the target's, owned by the steward, and starts the workflow the administrator names.

**Reading without AI**
- Running text: the parties of an agreement, its governing law, who signed, when it starts, a duration under its heading (in the field's unit), an option or yes/no named in the title. On the synthetic samples: 93 values right instead of 80.
- A translatable value goes to the document's own language (English or French).

**Pages**
- No inline script or style: one script and one stylesheet served by the module through EBX's public UI API.
- The Review page keeps the document on the left and the values on the right in a wide window, one above the other in a narrow one. The script and stylesheet carry a fingerprint of their content, so a browser never keeps an old copy after an upgrade.
- XML, JSON, CSV, text and e-mail are shown as text next to the values.
- The module's menu entry for the documents table is "All documents (table)"; "AI calls" is a new entry (new installs).
- A user guide (`docs/USER-GUIDE.md`); French descriptions for every field of the data model.

**Fixes**
- Choosing the document type with AI never got an answer; it does now, among the plausible types only.
- *Business users may upload* was on by default, contrary to the documentation; it is now off by default.

**Standards**
- Public ON EBX API only: the internal call that set dataset permissions is removed. An administrator adds the dataset rules once; the inbox and the log say which profiles still need one.
- The Python tools are replaced by Java (`tools/DepsCheck.java`, layout checks in the offline tests).
- 178 offline checks.

**Upgrading from 1.0.0**: deploy the war and restart. Forms are updated by the module. The perspective is not changed: add the AI calls entry by hand if wanted. Set *What the AI may see* on existing document types where needed (existing types keep the whole file).

## 1.0.0 (2026-12-18)

The first version for collaboration. The accelerator is renamed from `ebx-doc-ingestion` to **ON EBX Multimodal Data Ingestion** (`ebx-multimodal-ingestion`).

**New**
- **Read a document from any table**: an action on every table of every dataset. The table gives the target. The first time, an administrator sets up reading for the table in one click; every field of the table is listed.
- **No document type to pick**: leave it empty and the module works out which type each file is, first without AI, then with AI if that is not clear. The Review page shows the type, and a steward can change it and read the file again.
- **Drag and drop** on the upload pages, next to Choose files.
- **Reading without AI**, in Java: PDF text and form fields, Word, Excel, XML, JSON, CSV, text, HTML, e-mail, and scans and photos when Tesseract is installed. A new setting, **How documents are read**, has three choices: with AI and without AI when AI is not available (the default), with AI only, or without AI.
- **More file kinds accepted**: Excel (.xlsx, .xls), XML, JSON, e-mail (.eml), TIFF and BMP, recognized from their content.
- **Plain messages**:
  - "Nothing in this document matched…", with what to do next;
  - "read without AI";
  - "the AI could not read this document, so it was read without AI".
- **Security**:
  - a time limit and a limit on parallel readings for untrusted files, with protection against zip bombs;
  - OCR output kept out of pipes;
  - page actions sent by POST;
  - a dependency check against OSV advisories and `SECURITY.md`, with the dependency audit.

**Fixed**
- Approve silently left out the values still "To check", and could create a record with almost nothing in it (seen with a scanned supplier form). It now lists those values and writes nothing until the steward decides, or chooses "Approve without them".
- Reading a scanned PDF by text recognition found only the title on boxed forms. Tesseract now tries automatic page layout first.
- Upload accepted files only by a few first bytes. It now uses the same content-based recognition as the reader.
- Lists of values (status, decision, kind of value, how documents are read, and the others) showed blank labels in EBX's own forms. Enumeration labels are now written the way EBX reads them.

## 0.9 (2026-12-17 and 18, internal)

- Review side by side with the document, the confidence and source of each value, and approval into any table or a PIM product.
- Layout Designer forms and explorer, the perspective, synthetic samples and accuracy runs.
