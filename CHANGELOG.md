# Changelog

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
  - `tools/deps_check.py` (OSV advisories) and `SECURITY.md`, with the dependency audit.

**Fixed**
- Approve silently left out the values still "To check", and could create a record with almost nothing in it (seen with a scanned supplier form). It now lists those values and writes nothing until the steward decides, or chooses "Approve without them".
- Reading a scanned PDF by text recognition found only the title on boxed forms. Tesseract now tries automatic page layout first.
- Upload accepted files only by a few first bytes. It now uses the same content-based recognition as the reader.
- Lists of values (status, decision, kind of value, how documents are read, and the others) showed blank labels in EBX's own forms. Enumeration labels are now written the way EBX reads them.

## 0.9 (2026-12-17 and 18, internal)

- Review side by side with the document, the confidence and source of each value, and approval into any table or a PIM product.
- Layout Designer forms and explorer, the perspective, synthetic samples and accuracy runs.
