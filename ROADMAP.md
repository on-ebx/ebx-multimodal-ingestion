# Roadmap

This file lists what comes after 1.0. The ideas come from the first review of 1.0 and from the open items of the 0.9 versions. Nothing here is promised; each item becomes an issue when someone takes it.

## Next (1.1 candidates)

| # | Enhancement | Why | Notes |
|---|---|---|---|
| R1 | **One document, several records**: quote lines, product variants, child tables, foreign keys | Documents often feed more than one table. | The data model already has drafts per document. Resolve ids the way the Kafka connector does for nested JSON. |
| R2 | **Governed mode**: read into a child dataspace and start the table's governance workflow; a workflow step that reads a document | Some customers want every change in a child dataspace with an approval cycle; others want the reader kept separate from governance. | Keep it a choice, invoked from a workflow, and never built into the reader. |
| R3 | **Healthcare interoperability**: FHIR XML (clearinghouse exchanges) mapped to master data | Healthcare exchanges carry master data in FHIR XML. | Builds on the XML reader in 1.0. Needs a mapping of FHIR resources to fields. |
| R4 | **Batches and large files**: a folder, a mailbox, files of 100 MB; tell the person when reading is done | High-volume onboarding. | Today: 5 files per upload and the setting **Largest file**. ebx-connectors limits a request to 4 MiB (`ebx.connectors.mcp.maxBodyBytes`). |
| R5 | **AI cost tracking (FinOps)**: tokens and cost per document type, table and model | AI cost is a governance question. | Needs usage figures from ebx-connectors. |
| R6 | **Prompt and token optimization**: shorter field lists per type, cached answers for identical files, model choice per type (Sol, Luna, Terra) | Lower cost and faster reading. | Measure with the accuracy runs. |
| R7 | **Connectors integration**: an "unstructured data" tile, or a shared mapping between the two modules | Ingestion and connectivity overlap. | Undecided; to be agreed with the ebx-connectors maintainers. |
| R8 | **Better reading without AI**: running text, tables with several rows, language detection for translatable fields | The 1.0 score on the samples is 80 of 114 values | `LocalCheck` measures it. |
| R9 | **Realistic sample documents** and more document types out of the box (supplier certificate, nutrition facts, insurance certificate) | Broader out-of-the-box coverage. | Synthetic or customer-approved only. |
| R10 | **Audio and video** | Further kinds of content. | Last: needs transcription and frame sampling. |

## Product polish

| # | Item |
|---|---|
| P1 | The Review page cuts off its right column on a narrow window. |
| P2 | Two menu entries are named "Documents" (the explorer and the table); rename the table's entry "All documents". |
| P3 | The first load of the explorer after a restart can be slow (Layout Designer warming up). |
| P4 | Review the Layout Designer warnings (the forms are valid, with 0 errors). |
| P5 | French labels on the Java pages, and a user guide in English and French. |
| P6 | Refresh the reader jars when needed: PDFBox 3.0.8 is available (no advisory affects 3.0.5). |
| P7 | Code scanners: run the company's scanners once access is granted, and fix their findings. |
| P8 | The Review page shows "This format is not shown here" for XML, JSON, CSV and text files: show their text beside the values. |
| P9 | A translatable field read without AI takes the document's text in the type's first language, even when that text is in another language (seen with a PIM description): detect the language before choosing. |
| P10 | "Read a document" on a table: check that the Close button is always shown (it was missing on one test page). |

## Toward the product

Accelerators may later move to an incubation program, and from there into ON EBX. Keeping to the product's coding standards and security rules now (`CONTRIBUTING.md`, `SECURITY.md`) keeps that path open.
