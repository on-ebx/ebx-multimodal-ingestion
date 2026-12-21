# ON EBX Multimodal Data Ingestion

`ebx-multimodal-ingestion` is an accelerator for ON EBX 6.3. It gets data out of documents and into EBX:
spec sheets, supplier forms, certificates, quotes, photos and scans, Word, Excel, XML and JSON files.

1. A data steward drops a document on **Read a document**, from any table, or on the module's upload page.
2. The module works out what kind of document it is. It then reads the document, with your AI model or without AI, and proposes a value for each field of the table. Each value comes with how sure the module is, and the words and page it came from.
3. The steward checks each value next to the document, then accepts, corrects or rejects it.
4. On approval, the record is created or updated in the table. This happens with the steward's own EBX permissions and validation. Nothing reaches the table before that.

The module only gets the data in. Matching, workflows and governance stay with EBX.

Version **1.0.0**. Changes: `CHANGELOG.md`. What comes next: `ROADMAP.md`. Security: `SECURITY.md`.

## Set it up in two minutes

You need:
- ON EBX 6.3 or later, and JDK 17 or later.
- **Layout Designer**, for the module's forms.
- **ebx-connectors** with its `documents` function, to read with AI (see "Reading with AI"). Without it, documents are read without AI.
- Optional: **Tesseract OCR**, a free text-recognition program installed on the server, to read scans and photos without AI.

Steps:

```bash
./build.sh                                                   # builds, runs the offline tests, makes dist/ebx-multimodal-ingestion.war
cp dist/ebx-multimodal-ingestion.war <EBX server>/webapps/   # then restart EBX
```

`build.sh` compiles against the ON EBX jars: set `EBX_LIB_DIR` to the folder of your ON EBX installation that holds `ebx.jar`, for example `EBX_LIB_DIR=/opt/ebx/lib ./build.sh`. If the servlet API is not in that folder, also set `TOMCAT_LIB_DIR` to Tomcat's `lib` folder.

The libraries for reading without AI (PDFBox, POI) are taken from a folder you name with `DOCUMENT_JAR_DIR` (for example the `WEB-INF/lib` folder of the ON EBX Digital Asset Manager add-on, which ships the same versions), or downloaded from Maven Central. Each one is checked against its pinned SHA-256 in `tools/document-jars.sha256`.

On start, the module creates:
- the dataspace and dataset "Multimodal Ingestion";
- the "Multimodal Ingestion" perspective, with its permissions;
- a permission row for each perspective profile on the "Multimodal Ingestion" dataspace (an existing row is never changed);
- the folder `<EBX home>/multimodal-ingestion/documents`, where uploaded files are kept.

Nothing else on the server changes.

**One step for an administrator after the first start.** ON EBX hides a dataset from a profile that has no permission rule on it, and the module does not write dataset rules (there is no public API for them). Open the "Multimodal Ingestion" dataset, choose **Actions › Permissions**, and add a rule for each profile of the perspective: read-write for data stewards, read-only for business users (the module itself writes their uploads). Until this is done, the module's Home page lists, for administrators, the profiles that still need a rule, and the server log says the same at each start.

## First use

The [user guide](docs/USER-GUIDE.md) covers reading, reviewing and approving documents, and the administrator's settings.


1. Open any table, for example your suppliers, and choose **Actions › Read a document**.
2. The first time, an administrator clicks **Set up reading for this table**. This creates a document type with every field of the table. Fields a document never gives can be unticked later, in Multimodal Ingestion › Settings › Document types.
3. Drop one or more files, then click **Read documents**.
4. Open **Review** when a file is ready. Check the values, then click **Approve**.

## How documents are read

The setting **How documents are read** (Multimodal Ingestion › Settings):

| Choice | What happens |
|---|---|
| With AI, without AI when AI is not available (default) | The AI reads the document. If the AI connection fails, the module reads it itself, so a document is never lost. Exact form fields that the AI missed are added. |
| With AI only | Only the AI reads. Files the AI does not take (XML, JSON, Excel, e-mail, TIFF, BMP) are refused with a message. |
| Without AI | The module reads every document itself. No AI is called, and nothing is sent outside the server. |

**Reading without AI** covers:
- PDF text and fillable form fields;
- Word (.docx) paragraphs and tables;
- Excel sheets;
- XML, JSON and CSV;
- text, HTML and e-mail (.eml);
- scans and photos, by text recognition when Tesseract is installed.

It finds labelled values ("Legal name  Harborline Textiles LLC"), ticked boxes, dates and numbers. Every value it finds starts as "To check". It is weaker than AI on running text: on the 10 synthetic samples in `samples/`, it got 80 of 114 values right and 3 wrong.

**The document type** may be left empty at upload, and the module works out which type each file is:
1. First without AI, by which type's labels the document holds.
2. Then by asking the AI, if that is not clear.

The type is shown on the Review page, where a steward can change it and read the file again.

**Reading with AI** uses ebx-connectors:
- start EBX with the option `-Debx.connectors.preview=documents`;
- create a language-model connection with `vision=true`, so photos and scans can be read;
- create a `documents` connection that names it in `llm.connector`.

The module's setting **Documents connection** names that connection. API keys are entered in the connection's own form in EBX, where they are encrypted. The module never stores a key.

## AI and confidential documents

When a document is read with AI, what is allowed to leave the server is sent to the AI model of the ebx-connectors connection: by default the whole file. Three controls decide what may go, and each can only make it stricter:

| Control | Where | Effect |
|---|---|---|
| **How documents are read** | Settings | *Without AI*: nothing is ever sent, for any document. |
| **Confidential** | the upload page, per upload | The files are never sent to an AI, whatever their type allows. |
| **What the AI may see** | each document type | *Whole file* (needed for scans and photos), *Text only, identifiers masked*, or *No AI*. |

**Text only, identifiers masked.** The module takes the text out of the file on the EBX server. It replaces e-mail addresses, IBANs, payment card numbers, tax and social security numbers, VAT and company numbers, phone numbers, and long account or ID numbers with placeholders such as `[IBAN-1]`, and sends only that text. The real values are put back in the answer, so the steward sees them as usual. Images are never sent in this mode, so a scan or photo of a document of this type is read without AI. The starter types *Supplier setup form* and *Non-disclosure agreement* use this mode.

**Every call is recorded.** Before anything is sent, the module writes a row in **AI calls**: the document, for whom, when, the connection, what was sent (whole file or masked text), its size, pages, how many values were masked, and then the outcome, duration and number of values found. If the row cannot be written, nothing is sent. The Review page says what of the document went to an AI. Nobody can change these rows from the screens. Token counts are filled in once ebx-connectors reports them for document reading.

**Choosing a model provider.** The model is the customer's own, set in ebx-connectors, under the customer's contract with the provider. For confidential material, prefer a model in your own cloud tenant (Azure OpenAI, for example) or one hosted on your own servers, where ebx-connectors supports it. With the OpenAI API, data sent is not used for training by default, and it may be kept up to 30 days for abuse monitoring unless your organization is approved for Zero Data Retention. Check the current terms of your provider.

## Read documents with approval

**Actions › Multimodal Ingestion › Read documents with approval** on any table that a document type fills starts the workflow the module delivers: a child dataspace for the request; the person who started it reads and approves documents there with the same pages; **Submit for approval** sends it to the role *Steward*, who compares and approves; the child is merged. The model travels in the war as the archive EBX Staging exported (`workflow/MultimodalIngestionApproval-staging.zip`; `workflow/MultimodalIngestionApproval.json` shows it in readable form): at startup the module imports it and publishes it when it is missing, and never changes it afterwards. An administrator can also import that file with Administration › Staging. Details in the [user guide](docs/USER-GUIDE.md).

## Who does what

| Profile | Can |
|---|---|
| Administrator | everything, including document types, settings, and **Set up reading for this table** |
| Data Steward (`-Debx.multimodalingestion.stewards` names other roles) | read documents, review, change a document's type, approve |
| Business User, Requester | see their own documents; upload only when the setting **Business users may upload** is on (off by default) |
| Anyone (workflow) | **Read documents with approval** on a table: reads and approves into a dataspace of their own; a Steward approves before it is merged |

## Start options

| Option | Default | Meaning |
|---|---|---|
| `-Debx.multimodalingestion.dataspace` | `MultimodalIngestion` | the dataspace key, if that name is taken |
| `-Debx.multimodalingestion.stewards` | `Steward` | the roles that review and approve |
| `-Debx.multimodalingestion.tesseract` | searched in the usual places and on `PATH` | the full path of the Tesseract program; set it on production servers |
| `-Debx.multimodalingestion.ocr.languages` | `eng` | Tesseract languages, for example `eng+fra` |
| `-Debx.multimodalingestion.local.maxAtOnce` | `4` | how many files are read without AI at the same time |
| `-Debx.multimodalingestion.local.maxPages` | `50` | pages (or sheets) read without AI |
| `-Debx.multimodalingestion.perspective=false` | on | do not install the perspective |

## Logs

The module logs to `<EBX home>/multimodal-ingestion.log`, each line tagged `[multimodal-ingestion]`. It never logs a document's content or a key.

## Repository layout

| Path | What |
|---|---|
| `src/main/java/com/on/ebx/multimodalingestion` | the module: services, reading, review, approval |
| `src/main/java/com/on/ebx/multimodalingestion/local` | reading without AI: one processor per kind of file, and the field matcher |
| `src/test/java` | offline tests (`OfflineTests`, `LocalTests`), and `LocalCheck`, which scores reading without AI on `samples/` |
| `tools/` | jar fetching and their SHA-256 pins; `DepsCheck.java` (advisories on OSV, run with the JDK alone) |
| `samples/` | synthetic test documents with their expected values; every name and number is invented |

Working with the code: `CONTRIBUTING.md`. Security: `SECURITY.md`. What comes next: `ROADMAP.md`.

The war embeds Apache PDFBox 3.0.5, Apache POI 5.4.0, their Apache Commons dependencies and Jackson 2.18.12 (all Apache License 2.0), pinned by SHA-256. They are not in the repository: `build.sh` fetches them (`tools/document_jars.sh`, `tools/jackson_jars.sh`) from a local folder or Maven Central.

## Maintainer

[Bala Kandhan](https://github.com/BalaKandhan), ON EBX. Questions and problems: open an [issue](https://github.com/on-ebx/ebx-multimodal-ingestion/issues) with `<EBX home>/multimodal-ingestion.log`.

## Licence

Apache License 2.0 (see LICENSE and NOTICE). Third-party components: THIRD-PARTY-NOTICES.md.
