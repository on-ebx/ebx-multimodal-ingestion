# Multimodal Ingestion — user guide

For data stewards, business users and administrators of ON EBX. Setting up the module is in the [README](../README.md).

## For everyone: read a document

1. Open the table the document is about (for example your suppliers) and choose **Actions › Multimodal Ingestion › Read a document**. You can also use **Upload documents** in the Multimodal Ingestion perspective.
2. Drop one or more files on the page, or click **choose files**. PDF, Word, Excel, XML, JSON, CSV, text, e-mail and images (photos, scans) are accepted.
3. Leave **Document type** empty: the module works out which kind of document each file is.
4. Tick **Confidential** when the files must never be sent to an AI. They are then read on the EBX server only.
5. Click **Read documents**. Each file shows *Reading*, then *Ready for review*.

Business users see only their own documents, and can upload only when an administrator allows it.

## Read documents with approval (workflow)

For anyone who should not write to the master directly, a business user included: nothing reaches the table before a data steward approves it.

1. Open the table and choose **Actions › Multimodal Ingestion › Read documents with approval**. It is offered on every table that a document type fills. A request starts: a dataspace of your own, a copy of the table's dataspace, and its first step opens.
2. Drop the documents and click **Read documents**, as above. Open each one with **Review**: accept or correct the values, then **Approve**. What you approve goes into the request's dataspace only. **Back to the request** returns to the list.
3. When every document is approved or rejected, click **Finish reading**, then **Submit for approval** at the top (or **Cancel the request**: its dataspace is closed and nothing is kept).
4. A data steward gets the step **Approve the documents read** in their work items. It opens the table in the request's dataspace, where **Compare** with the parent dataspace shows each change. **Approve and merge** merges the request into the master; **Send back** returns it to you with a comment.

Only the person who started a request reads documents in it. The request uses your own EBX rights: if you cannot change the table, you cannot change it in the request either.

## For data stewards: review and approve

Open a document marked *Ready for review* (**Review**, or **Review the next document** on the inbox).

- **The document is on the left.** PDFs and images are shown as they are; XML, JSON, CSV, text and e-mail are shown as text.
- **Each value is on the right**, with how sure the module is (*Sure · 99%*, *Check · 85%*, *Not found*), the words it came from and the page. Click the page link to go to that page.
- **Accept**, **Reject**, or type a correction (the value is then *Corrected*). **Accept all sure values** accepts every value the AI was sure of.
- **The line under the title says what left the server:** nothing, the whole file, or only its text with identifiers masked, when and through which connection.
- **Wrong type?** Choose another one and click **Read again as this type**.
- **Approve and create record** (or *update record*) writes the record with your own EBX rights, validation and history. If values are still *To check*, nothing is written: they are listed, and you decide on them or click **Approve without them**.
- **Reject document** when the file is not usable. **Next document to review** opens the next one waiting.

A value read without AI always starts as *To check*. A value read from a photo or a scan is never marked sure.

## For administrators

### Document types
**Settings › Document types** holds one row per kind of document: what it fills (a table, or a PIM product with its family), the languages read, the confidence to pre-accept, and:

- **What the AI may see:** *Whole file*, *Text only, identifiers masked*, or *No AI*. Use masked text for documents holding tax numbers, bank details or personal data; use No AI for documents that must never leave the server.
- **AI connection:** leave empty to use the module's setting, or name another ebx-connectors documents connection (for example a smaller model for simple forms).
- **Fields read:** the fields of the type, with a hint for the AI and whether each is included. Untick fields a document never gives: shorter lists cost less.

The first time a document is read from a table that has no type yet, click **Set up reading for this table**: a type is created with every field of the table.

### Settings
- **How documents are read:** with AI and without AI as a fallback (default), with AI only, or without AI (nothing ever leaves the server).
- **Documents connection:** the ebx-connectors connection used by default.
- **Confidence to pre-accept**, **largest file**, **time limit per document**, **keep documents after approval**.
- **Business users may upload** (off by default).

### The workflow "Read documents with approval"

The module installs the workflow model **[Multimodal Ingestion] Read documents with approval** (`MultimodalIngestionApproval`) and publishes it at startup, when it is missing. The model is in the war as an EBX Staging archive, so nothing else is deployed. An existing model or publication is never changed: adapt it in Workflow models, your version is kept.

- Everyone may launch it (*Launch workflows*: Everyone); the action is shown only on tables a document type fills.
- Its approval step is offered to the role **Steward** (profile `RSteward`). Put your data stewards in it: with nobody in the role, a request stops at that step, and the module's log says so at startup.
- The request's dataspace is created from the table's dataspace with its permissions, closed and deleted when the request ends.

### AI calls
**AI calls** lists every call the module made to an AI model: the document, for whom, when, the connection, whether the whole file or masked text was sent, its size, how many identifiers were masked, the outcome and the time taken. The row is written before the call: if it cannot be written, nothing is sent. Nobody can change these rows. An identical file already read with AI is not sent again: its reading is reused, with no new call.

### Permissions
After the first start, add a rule for each profile of the perspective in the Multimodal Ingestion dataset's **Actions › Permissions**: read-write for data stewards, read-only for business users. Until this is done, the inbox lists, for administrators, the profiles that cannot open the module yet.
