# Third-party software

ON EBX Multimodal Data Ingestion bundles these libraries in `WEB-INF/lib`, used only by the reader without AI.
They are not stored in the source repository: `tools/document_jars.sh` copies them from the add-ons of the ON EBX
distribution (Digital Asset Manager, AI Assistant) or downloads them from Maven Central, and checks each one against
`tools/document-jars.sha256`.

| Library | Version | Use | License |
|---|---|---|---|
| Apache PDFBox (pdfbox, pdfbox-io, fontbox) | 3.0.5 | PDF text, form fields, page images for OCR | Apache License 2.0 |
| Apache POI (poi, poi-ooxml, poi-ooxml-lite) | 5.4.0 | Word (.docx) and Excel (.xlsx, .xls) files | Apache License 2.0 |
| Apache XMLBeans | 5.3.0 | needed by POI | Apache License 2.0 |
| Apache Commons IO | 2.18.0 | needed by POI | Apache License 2.0 |
| Apache Commons Compress | 1.26.1 | needed by POI | Apache License 2.0 |
| Apache Commons Collections | 4.4 | needed by POI | Apache License 2.0 |
| Apache Commons Math | 3.6.1 | needed by POI | Apache License 2.0 |
| Apache Commons Codec | 1.19.0 | needed by POI | Apache License 2.0 |
| Apache Commons Logging | 1.3.5 | needed by PDFBox | Apache License 2.0 |
| Apache Log4j API | 2.25.5 | needed by POI (API only, no logging back end) | Apache License 2.0 |
| SparseBitSet | 1.3 | needed by POI | Apache License 2.0 |
| curvesapi | 1.08 | needed by POI | BSD 3-Clause |

Jackson (`jackson-databind`, `jackson-core`, `jackson-annotations`, Apache License 2.0) is also bundled; see
`tools/jackson_jars.sh`.

Text recognition of scans and photos calls **Tesseract OCR** (Apache License 2.0) when it is installed on the server.
It is not bundled: without it, scans and photos are read only with AI.
