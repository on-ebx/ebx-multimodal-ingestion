# Roadmap

This file lists what comes after 1.0. The ideas come from the first review of 1.0 and from the open items of the 0.9 versions. Nothing here is promised; each item becomes an issue when someone takes it.

## Done in 1.1.0

AI governance (what the AI may see per document type, Confidential at upload, masking, AI calls recorded before each call); R1 one document, several records (lines of a table); R2 governed mode (child dataspace and workflow, per document type); the workflow **Read documents with approval** delivered with the module (launched from any table, read in a child dataspace, steward approval, merge); R5 cost tracking on the module side (every call recorded; tokens once ebx-connectors reports them); R6 reuse of identical files and an AI connection per document type; R8 running text and language detection (93 of 114 values on the samples, was 80); polish P1, P2 (new installs), P5 (user guide, French descriptions), P8, P9, P10 (the Close button is set on every page of the module).

## Next (1.2 candidates)

| # | Enhancement | Why | Notes |
|---|---|---|---|
| R3 | **Healthcare interoperability**: FHIR XML (clearinghouse exchanges) mapped to master data | Healthcare exchanges carry master data in FHIR XML. | Builds on the XML reader. Needs a mapping of FHIR resources to fields. |
| R4 | **Batches and large files**: a folder, a mailbox, files of 100 MB; tell the person when reading is done | High-volume onboarding. | Today: 5 files per upload and the setting **Largest file**. ebx-connectors limits a request to 4 MiB (`ebx.connectors.mcp.maxBodyBytes`). |
| R5b | **Token counts and cost** per call, type, table and model | AI cost is a governance question. | The AI calls table has the columns; needs ebx-connectors to report model and tokens for document reading. |
| R7 | **Connectors integration**: an "unstructured data" tile, or a shared mapping between the two modules | Ingestion and connectivity overlap. | Undecided; to be agreed with the ebx-connectors maintainers. |
| R8b | **Lines of a table without AI** | Completes R1. | Lines are read with AI in 1.1.0; the workflow step that reads a document is done. |
| R11 | **Approval step on the module's own page**: the steward sees each document next to the change in the request, instead of the table and Compare; a request sent back returns to its requester only | Smoother approval. | 1.1.0 uses the standard table view and Compare; a request sent back is offered to everyone and only its requester can act on it. |
| R9 | **Realistic sample documents** and more document types out of the box (supplier certificate, nutrition facts, insurance certificate) | Broader out-of-the-box coverage. | Synthetic or customer-approved only. |
| R10 | **Audio and video** | Further kinds of content. | Last: needs transcription and frame sampling. |

## Product polish

| # | Item |
|---|---|
| P3 | The first load of the explorer after a restart can be slow (Layout Designer warming up); belongs to Layout Designer. |
| P4 | The remaining Layout Designer warnings are about Layout Designer's own tables (search strategies), not this module's forms. |
| P5b | French labels on the Java pages (the data model is in English and French). |
| P6 | Refresh the reader jars: PDFBox 3.0.8 is available (no advisory affects 3.0.5). |
| P7 | Code scanners: run the company's scanners once access is granted, and fix their findings. |

## Toward the product

Accelerators may later move to an incubation program, and from there into ON EBX. Keeping to the product's coding standards and security rules now (`CONTRIBUTING.md`, `SECURITY.md`) keeps that path open.
