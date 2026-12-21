package com.on.ebx.multimodalingestion;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.service.ProcedureContext;
import com.orchestranetworks.service.Session;

/**
 * What a person does with a document: upload it, decide on each value, approve or reject the record proposed. Every
 * operation checks the person's rights first ({@link IngestionAccess}); the module's own rows are then written with the
 * system session, while the target is written with the person's session ({@link TargetRecords#write}).
 */
final class Approval
{
	private Approval()
	{
	}

	// ------------------------------------------------------------------ upload

	/**
	 * Stores an uploaded file and queues it for reading; answers the new document's id.
	 *
	 * @param pType the document type, or null to let the module work it out among {@code pCandidates}
	 * @param pCandidates codes of the types the file may be ("a,b"), or null for every active type
	 * @param pConfidential true: the document is never sent to an AI ({@link AiPolicy})
	 * @param pWorkDataspace the dataspace of a request of {@link ApprovalWorkflow} the document is read in, or null
	 */
	static int upload(final Session pPerson, final Adaptation pDataset, final String pType, final String pCandidates, final String pFileName,
		final byte[] pContent, final boolean pConfidential, final String pWorkDataspace) throws Exception
	{
		final AdaptationHome work = pWorkDataspace == null ? null : pDataset.getHome().getRepository().lookupHome(HomeKey.forBranchName(pWorkDataspace));
		if (pWorkDataspace != null && !ApprovalWorkflow.isRequester(pPerson, work))
		{
			throw new IllegalStateException("Only the person who started this request reads documents in it.");
		}
		if (pWorkDataspace == null && !IngestionAccess.mayUpload(pPerson, pDataset))
		{
			throw new IllegalStateException("You may not upload documents here. A data steward or an administrator can.");
		}
		final int max = Reader.intSetting(pDataset, "maxFileMegabytes", 20);
		if (pContent.length > (long) max * 1024L * 1024L)
		{
			throw new IllegalArgumentException(pFileName + " is larger than " + max + " MB (setting Largest file).");
		}
		final DocumentFiles.Format format = DocumentFiles.detect(pFileName, pContent);
		if (format == null)
		{
			throw new IllegalArgumentException(DocumentFiles.isOldWord(pFileName, pContent)
				? pFileName + " is an old Word file (.doc): save it as .docx and upload it again."
				: pFileName + " cannot be read. Accepted: " + DocumentFiles.ACCEPTED + ".");
		}
		final Adaptation type = pType == null ? null : Records.byKey(pDataset, IngestionPaths.DOCUMENT_TYPE, pType);
		if (pType != null && (type == null || !Records.bool(type, "active")))
		{
			throw new IllegalArgumentException("Choose an active document type.");
		}
		if (type == null && DocumentTypes.candidates(pDataset, pCandidates).isEmpty())
		{
			throw new IllegalArgumentException("No active document type to read " + pFileName + " with.");
		}
		final String name = DocumentFiles.safeFileName(pFileName);
		final int[] id = { 0 };
		Records.write(Reader.systemSession(), pDataset, c -> {
			final Map<String, Object> v = new LinkedHashMap<>();
			v.put("type", type == null ? null : Records.id(type));
			v.put("typeName", type == null ? null : Records.clip(Records.str(type, "name"), 120));
			v.put("typeDetected", Boolean.FALSE);
			v.put("candidateTypes", type == null ? Records.clip(pCandidates, 1000) : null);
			v.put("fileName", name);
			v.put("format", format.code());
			v.put("sizeBytes", Integer.valueOf(pContent.length));
			v.put("status", "RECEIVED");
			v.put("uploadedBy", IngestionAccess.userId(pPerson));
			v.put("uploadedOn", new Date());
			v.put("confidential", Boolean.valueOf(pConfidential));
			v.put("workDataspace", pWorkDataspace);
			v.put("contentHash", Reuse.fingerprint(pContent));
			v.put("requestedBy", Records.clip(IngestionAccess.userId(pPerson), 120));
			v.put("fromImage", Boolean.valueOf(format.isImage()));
			final Adaptation d = Records.create(c, pDataset, IngestionPaths.DOCUMENT, v);
			id[0] = Records.intOf(d, "id");
		});
		final String stored = IngestionPaths.files().store(id[0], name, pContent);
		final Map<String, Object> s = new LinkedHashMap<>();
		s.put("storedFile", stored);
		Records.write(Reader.systemSession(), pDataset, c -> Records.modify(c, Records.byId(pDataset, IngestionPaths.DOCUMENT, id[0]), s));
		Reader.queue(id[0]);
		ModuleLog.get().info("[multimodal-ingestion] " + IngestionAccess.userId(pPerson) + " uploaded " + name + " (document " + id[0] + ", " + format.code() + ")");
		return id[0];
	}

	/** Reads a document again (its proposed record is replaced). Stewards, or the person who started its request. */
	static void reread(final Session pPerson, final Adaptation pDocument) throws Exception
	{
		Approval.requireReviewer(pPerson, pDocument);
		if ("APPROVED".equals(Records.str(pDocument, "status")))
		{
			throw new IllegalStateException("This document is approved: it is not read again.");
		}
		final Adaptation dataset = pDocument.getContainer();
		final int id = Records.intOf(pDocument, "id");
		final Map<String, Object> v = new LinkedHashMap<>();
		v.put("status", "RECEIVED");
		v.put("message", null);
		v.put("requestedBy", Records.clip(IngestionAccess.userId(pPerson), 120));
		Records.write(Reader.systemSession(), dataset, c -> Records.modify(c, Records.byId(dataset, IngestionPaths.DOCUMENT, id), v));
		Reader.queue(id);
	}

	/** Gives a document another document type and reads it again. Stewards (or the requester), before approval. */
	static String changeType(final Session pPerson, final Adaptation pDocument, final String pType) throws Exception
	{
		Approval.requireReviewer(pPerson, pDocument);
		if ("APPROVED".equals(Records.str(pDocument, "status")))
		{
			throw new IllegalStateException("This document is approved: its type no longer changes.");
		}
		final Adaptation dataset = pDocument.getContainer();
		final Adaptation type = pType == null ? null : Records.byKey(dataset, IngestionPaths.DOCUMENT_TYPE, pType);
		if (type == null || !Records.bool(type, "active"))
		{
			throw new IllegalArgumentException("Choose an active document type.");
		}
		final Map<String, Object> v = new LinkedHashMap<>();
		v.put("type", Records.id(type));
		v.put("typeName", Records.clip(Records.str(type, "name"), 120));
		v.put("typeDetected", Boolean.FALSE);
		v.put("status", "RECEIVED");
		v.put("message", null);
		v.put("requestedBy", Records.clip(IngestionAccess.userId(pPerson), 120));
		final int id = Records.intOf(pDocument, "id");
		Records.write(Reader.systemSession(), dataset, c -> Records.modify(c, Records.byId(dataset, IngestionPaths.DOCUMENT, id), v));
		Reader.queue(id);
		ModuleLog.get().info("[multimodal-ingestion] " + IngestionAccess.userId(pPerson) + " set document " + id + " to type " + Records.id(type));
		return Records.str(type, "name");
	}

	// ------------------------------------------------------------------ decisions on values

	/** Accepts, rejects or corrects one value. A correction is checked against the field's kind first. */
	static String decide(final Session pPerson, final Adaptation pValue, final String pDecision, final String pText) throws Exception
	{
		final Adaptation dataset = pValue.getContainer();
		final Adaptation draft = Records.follow(pValue, "draft", IngestionPaths.DRAFT);
		Approval.requireReviewer(pPerson, draft == null ? null : Records.follow(draft, "document", IngestionPaths.DOCUMENT));
		if (draft == null || !"OPEN".equals(Records.str(draft, "status")))
		{
			throw new IllegalStateException("This record is already approved or rejected.");
		}
		final Adaptation fieldRow = Records.follow(pValue, "field", IngestionPaths.TYPE_FIELD);
		final FieldSpec field = fieldRow == null ? null : Target.spec(fieldRow);
		final Map<String, Object> v = new LinkedHashMap<>();
		switch (pDecision)
		{
			case "ACCEPTED":
			{
				final String text = Records.str(pValue, "finalValue") != null ? Records.str(pValue, "finalValue") : Records.str(pValue, "proposedValue");
				if (text == null || text.trim().isEmpty())
				{
					throw new IllegalArgumentException("Nothing was read for this field: type a value, or reject it.");
				}
				final Values.Converted c = field == null ? null : Values.convert(text, field);
				if (c != null && !c.ok())
				{
					throw new IllegalArgumentException(c.problem + " Correct it before accepting.");
				}
				v.put("decision", "ACCEPTED");
				v.put("finalValue", c == null ? text : c.text);
				break;
			}
			case "CORRECTED":
			{
				final Values.Converted c = field == null ? null : Values.convert(pText, field);
				if (c != null && !c.ok())
				{
					throw new IllegalArgumentException(c.problem);
				}
				final String text = c == null ? pText : c.text;
				if (text == null || text.isEmpty())
				{
					v.put("decision", "REJECTED");
					v.put("finalValue", null);
				}
				else
				{
					final String proposed = Records.str(pValue, "proposedValue");
					v.put("decision", proposed != null && field != null && Values.same(proposed, text, field) ? "ACCEPTED" : "CORRECTED");
					v.put("finalValue", text);
				}
				break;
			}
			case "REJECTED":
				v.put("decision", "REJECTED");
				break;
			default:
				throw new IllegalArgumentException("Unknown decision " + pDecision);
		}
		v.put("decidedBy", IngestionAccess.userId(pPerson));
		v.put("decidedOn", new Date());
		Records.write(Reader.systemSession(), dataset, c -> Records.modify(c, pValue, v));
		Summary.update(dataset, Records.follow(draft, "document", IngestionPaths.DOCUMENT));
		return String.valueOf(v.get("decision"));
	}

	/** Accepts every value still to check whose confidence reaches the threshold and that converts. Answers how many. */
	static int acceptConfident(final Session pPerson, final Adaptation pDraft) throws Exception
	{
		final Adaptation dataset = pDraft.getContainer();
		final Adaptation document = Records.follow(pDraft, "document", IngestionPaths.DOCUMENT);
		Approval.requireReviewer(pPerson, document);
		final Adaptation ownType = Records.follow(pDraft, "type", IngestionPaths.DOCUMENT_TYPE);
		final Adaptation type = ownType != null ? ownType : document == null ? null : Records.follow(document, "type", IngestionPaths.DOCUMENT_TYPE);
		final double threshold = type == null ? 0.9 : Reader.threshold(dataset, type);
		int n = 0;
		for (final Adaptation v : Records.select(dataset, IngestionPaths.DRAFT_VALUE, "./draft=" + Records.quote(Records.id(pDraft)) + " and ./decision='PENDING'"))
		{
			final Object conf = v.get(IngestionPaths.field("confidence"));
			if (conf instanceof Number && ((Number) conf).doubleValue() >= threshold && Records.str(v, "proposedValue") != null)
			{
				try
				{
					Approval.decide(pPerson, v, "ACCEPTED", null);
					n++;
				}
				catch (final IllegalArgumentException ex)
				{
					// a value that does not convert stays to check
				}
			}
		}
		// the lines of its table: the AI gives no confidence per cell, so the steward's click is the decision for them
		for (final Adaptation line : Approval.linesOf(dataset, pDraft))
		{
			for (final Adaptation v : Records.select(dataset, IngestionPaths.DRAFT_VALUE, "./draft=" + Records.quote(Records.id(line)) + " and ./decision='PENDING'"))
			{
				if (Records.str(v, "proposedValue") == null)
				{
					continue;
				}
				try
				{
					Approval.decide(pPerson, v, "ACCEPTED", null);
					n++;
				}
				catch (final IllegalArgumentException ex)
				{
					// a value that does not convert stays to check
				}
			}
		}
		return n;
	}

	// ------------------------------------------------------------------ approve, reject

	/** The outcome of an approval, for the review page. */
	static final class Result
	{
		final List<String> problems = new ArrayList<>();
		String record;
		boolean created;
		int written;
		/** Fields with a value read but still To check: approval waits for the steward to decide, or to leave them out. */
		final List<String> pending = new ArrayList<>();
		/** Lines of a table written with the record they belong to. */
		int lines;
		/** Governed mode: where the record went, and whether its workflow started. */
		String governed;
	}

	/** The lines of a table proposed with a record, still open, in their order. */
	static List<Adaptation> linesOf(final Adaptation pDataset, final Adaptation pDraft)
	{
		final List<Adaptation> lines = Records.select(pDataset, IngestionPaths.DRAFT, "./parent=" + Records.intOf(pDraft, "id") + " and ./status='OPEN'");
		lines.sort(java.util.Comparator.comparingInt(d -> Records.intOf(d, "sortOrder")));
		return lines;
	}

	/** The fields of a record proposed with a value read but still To check. */
	private static List<String> pendingOf(final Adaptation pDataset, final Adaptation pDraft)
	{
		final List<String> out = new ArrayList<>();
		for (final Adaptation v : Records.select(pDataset, IngestionPaths.DRAFT_VALUE, "./draft=" + Records.quote(Records.id(pDraft)) + " and ./decision='PENDING'"))
		{
			if (Records.str(v, "proposedValue") != null)
			{
				final Adaptation f = Records.follow(v, "field", IngestionPaths.TYPE_FIELD);
				out.add(f == null ? "?" : Records.str(f, "label") != null ? Records.str(f, "label") : Records.str(f, "name"));
			}
		}
		return out;
	}

	/** The link from a line to the record it belongs to, as the parent type's "Link from a line" names it; a problem or null. */
	private static String addLink(final List<TargetRecords.Write> pWrites, final Target pLines, final Adaptation pParent, final Adaptation pDocument,
		final Adaptation pDataset)
	{
		final Adaptation parentType = Records.follow(pParent, "type", IngestionPaths.DOCUMENT_TYPE) != null
			? Records.follow(pParent, "type", IngestionPaths.DOCUMENT_TYPE)
			: pDocument == null ? null : Records.follow(pDocument, "type", IngestionPaths.DOCUMENT_TYPE);
		final String link = parentType == null ? null : Records.str(parentType, "linesLink");
		final String record = Records.str(pParent, "resultRecord");
		if (link == null || record == null)
		{
			return "The document type does not say which field links a line to its record (Link from a line).";
		}
		final com.orchestranetworks.schema.SchemaNode node = pLines.table.getTableOccurrenceRootNode()
			.getNode(com.orchestranetworks.schema.Path.parse(link.trim().startsWith("./") ? link.trim() : "./" + link.trim().replaceFirst("^/", "")));
		final FieldSpec spec = node == null ? null : Target.fromNode(node, pLines.dataset);
		if (spec == null)
		{
			return "The field " + link + " of the table of lines cannot hold the link to the record.";
		}
		pWrites.add(new TargetRecords.Write(spec, null, Values.convert(record, spec)));
		return null;
	}

	/**
	 * Writes the accepted and corrected values of a record proposed into the target, with the steward's session, then marks
	 * the record approved and the document approved when none of its records is still open.
	 */
	static Result approve(final Session pPerson, final Adaptation pDraft) throws Exception
	{
		return Approval.approve(pPerson, pDraft, false);
	}

	/**
	 * As {@link #approve(Session, Adaptation)}; values read but still To check stop the approval and are listed, unless
	 * the steward chose to leave them out.
	 */
	static Result approve(final Session pPerson, final Adaptation pDraft, final boolean pLeavePending) throws Exception
	{
		final Result result = new Result();
		final Adaptation dataset = pDraft.getContainer();
		final Adaptation document = Records.follow(pDraft, "document", IngestionPaths.DOCUMENT);
		Approval.requireReviewer(pPerson, document);
		if (!"OPEN".equals(Records.str(pDraft, "status")))
		{
			result.problems.add("This record is already " + ("APPROVED".equals(Records.str(pDraft, "status")) ? "approved." : "rejected."));
			return result;
		}
		final Adaptation ownType = Records.follow(pDraft, "type", IngestionPaths.DOCUMENT_TYPE);
		final Adaptation type = ownType != null ? ownType : document == null ? null : Records.follow(document, "type", IngestionPaths.DOCUMENT_TYPE);
		// a line of a table: written after the record it belongs to, with its link to it
		final Object parentId = pDraft.get(IngestionPaths.field("parent"));
		final Adaptation parent = parentId instanceof Integer ? Records.byId(dataset, IngestionPaths.DRAFT, ((Integer) parentId).intValue()) : null;
		if (parentId != null && (parent == null || !"APPROVED".equals(Records.str(parent, "status"))))
		{
			result.problems.add("Approve the record this line belongs to first.");
			return result;
		}
		if (type == null)
		{
			result.problems.add("The document type no longer exists.");
			return result;
		}
		final Target target;
		try
		{
			target = Target.of(type);
		}
		catch (final Target.TargetException ex)
		{
			result.problems.add(ex.getMessage());
			return result;
		}
		final List<TargetRecords.Write> writes = new ArrayList<>();
		final List<Adaptation> values = Records.select(dataset, IngestionPaths.DRAFT_VALUE, "./draft=" + Records.quote(Records.id(pDraft)));
		for (final Adaptation v : values)
		{
			final String decision = Records.str(v, "decision");
			if ("PENDING".equals(decision) && Records.str(v, "proposedValue") != null)
			{
				final Adaptation pendingField = Records.follow(v, "field", IngestionPaths.TYPE_FIELD);
				final String language = Records.str(v, "language");
				result.pending.add((pendingField == null ? "?" : Records.str(pendingField, "label") != null ? Records.str(pendingField, "label")
					: Records.str(pendingField, "name")) + (language == null ? "" : " (" + language + ")"));
			}
			if (!"ACCEPTED".equals(decision) && !"CORRECTED".equals(decision))
			{
				continue;
			}
			final Adaptation fieldRow = Records.follow(v, "field", IngestionPaths.TYPE_FIELD);
			if (fieldRow == null)
			{
				continue;
			}
			final FieldSpec field = Target.spec(fieldRow);
			final String text = Records.str(v, "finalValue") != null ? Records.str(v, "finalValue") : Records.str(v, "proposedValue");
			writes.add(new TargetRecords.Write(field, Records.str(v, "language"), Values.convert(text, field)));
		}
		final List<Adaptation> lines = parent == null ? Approval.linesOf(dataset, pDraft) : new ArrayList<>();
		for (final Adaptation line : lines)
		{
			for (final String field : Approval.pendingOf(dataset, line))
			{
				result.pending.add(Records.str(line, "title").replaceFirst(" · .*", "") + ": " + field);
			}
		}
		if (!result.pending.isEmpty() && !pLeavePending)
		{
			return result; // the steward decides first: nothing is written
		}
		if (parent != null)
		{
			final String linkProblem = Approval.addLink(writes, target, parent, document, dataset);
			if (linkProblem != null)
			{
				result.problems.add(linkProblem);
				return result;
			}
		}
		if (writes.isEmpty())
		{
			result.problems.add("No value is accepted yet: accept or correct at least one value, or reject the document.");
			return result;
		}
		// read in a request of the workflow "Read documents with approval": the record goes to its dataspace
		Target into = target;
		final AdaptationHome work = ApprovalWorkflow.workHome(document);
		if (Records.str(document, "workDataspace") != null)
		{
			if (work == null || !work.isOpenBranch())
			{
				result.problems.add("The request this document was read in is finished: its dataspace is closed.");
				return result;
			}
			try
			{
				into = target.in(work);
			}
			catch (final Target.TargetException ex)
			{
				result.problems.add(ex.getMessage());
				return result;
			}
		}
		// governed mode: the record goes to a child dataspace of the target's, and the type's workflow is started on it
		com.onwbp.adaptation.AdaptationHome child = null;
		if (work == null && (parent == null ? Governed.on(type) : Governed.childOf(parent) != null))
		{
			try
			{
				child = parent == null ? Governed.createChild(pPerson, target, document, pDraft) : Governed.childOf(parent);
				into = target.in(child);
			}
			catch (final com.orchestranetworks.service.OperationException | Target.TargetException | RuntimeException ex)
			{
				result.problems.add("The child dataspace for this record could not be created: " + (ex.getMessage() == null ? ex.toString() : ex.getMessage()));
				return result;
			}
		}
		final Target written = into;
		final TargetRecords records = new TargetRecords(written);
		final String matchedKey = Records.str(pDraft, "matchedRecord");
		final Adaptation matched = matchedKey == null ? null
			: written.table.lookupAdaptationByPrimaryKey(com.onwbp.adaptation.PrimaryKey.parseString(matchedKey));
		final TargetRecords.Outcome outcome = records.write(pPerson, matched, writes, "DOC-" + Records.str(document, "id") + "-" + Records.str(pDraft, "id"));
		result.problems.addAll(outcome.problems);
		if (!result.problems.isEmpty())
		{
			return result;
		}
		result.record = outcome.record;
		result.created = outcome.created;
		result.written = writes.size();
		final String user = IngestionAccess.userId(pPerson);
		final String documentId = Records.id(document);
		String workflowInstance = null;
		if (child != null && parent == null)
		{
			try
			{
				workflowInstance = Governed.launch(pPerson, type, child, Records.str(type, "name") + ": " + Records.str(document, "fileName"));
			}
			catch (final com.orchestranetworks.service.OperationException | RuntimeException ex)
			{
				result.governed = "The workflow could not be started (" + (ex.getMessage() == null ? ex.toString() : ex.getMessage()) + "). The record is in "
					+ "the dataspace " + child.getKey().getName() + ": submit it from there.";
			}
		}
		if (child != null && parent == null && result.governed == null)
		{
			result.governed = "Written in the dataspace " + child.getKey().getName() + (workflowInstance == null ? ", left for a person to submit."
				: ", and its workflow is started.");
		}
		final String childName = child == null ? null : child.getKey().getName();
		final String instance = workflowInstance;
		Records.write(Reader.systemSession(), dataset, c -> {
			final Map<String, Object> d = new LinkedHashMap<>();
			d.put("status", "APPROVED");
			d.put("approvedBy", user);
			d.put("approvedOn", new Date());
			d.put("resultRecord", outcome.record);
			d.put("action", outcome.created ? "CREATE" : "UPDATE");
			d.put("dataspace", childName);
			d.put("workflowInstance", instance == null ? null : Records.clip(instance, 120));
			Records.modify(c, pDraft, d);
			final Map<String, Object> r = new LinkedHashMap<>();
			r.put("result", Records.clip((outcome.created ? "Created " : "Updated ") + target.label() + " " + outcome.record
				+ (childName == null ? "" : " in the dataspace " + childName + (instance == null ? "" : ", workflow started")), 400));
			Records.modify(c, Records.byKey(dataset, IngestionPaths.DOCUMENT, documentId), r);
			Approval.closeDocumentIfDone(c, dataset, documentId);
		});
		for (final Adaptation line : lines)
		{
			final Result r = Approval.approve(pPerson, Records.byId(dataset, IngestionPaths.DRAFT, Records.intOf(line, "id")), pLeavePending);
			final String which = Records.str(line, "title").replaceFirst(" · .*", "");
			for (final String problem : r.problems)
			{
				result.problems.add(which + ": " + problem);
			}
			result.lines += r.problems.isEmpty() ? 1 : 0;
		}
		Summary.update(dataset, Records.byKey(dataset, IngestionPaths.DOCUMENT, documentId));
		ModuleLog.get().info("[multimodal-ingestion] " + user + " approved record proposed " + Records.id(pDraft) + " of document " + documentId + ": "
			+ (outcome.created ? "created " : "updated ") + target.table.getTablePath().format() + " " + outcome.record + " (" + writes.size() + " value(s))");
		return result;
	}

	/** Rejects a document: its open records proposed are rejected, nothing is written to the target. */
	static void reject(final Session pPerson, final Adaptation pDocument) throws Exception
	{
		Approval.requireReviewer(pPerson, pDocument);
		final Adaptation dataset = pDocument.getContainer();
		final String documentId = Records.id(pDocument);
		final String user = IngestionAccess.userId(pPerson);
		Records.write(Reader.systemSession(), dataset, c -> {
			for (final Adaptation d : Records.select(dataset, IngestionPaths.DRAFT, "./document=" + Records.quote(documentId) + " and ./status='OPEN'"))
			{
				final Map<String, Object> v = new LinkedHashMap<>();
				v.put("status", "REJECTED");
				v.put("approvedBy", user);
				v.put("approvedOn", new Date());
				Records.modify(c, d, v);
			}
			final Map<String, Object> v = new LinkedHashMap<>();
			v.put("status", "REJECTED");
			Records.modify(c, Records.byKey(dataset, IngestionPaths.DOCUMENT, documentId), v);
		});
		Summary.update(dataset, Records.byKey(dataset, IngestionPaths.DOCUMENT, documentId));
		ModuleLog.get().info("[multimodal-ingestion] " + user + " rejected document " + documentId);
	}

	private static void closeDocumentIfDone(final ProcedureContext pContext, final Adaptation pDataset, final String pDocument) throws Exception
	{
		if (!Records.select(pDataset, IngestionPaths.DRAFT, "./document=" + Records.quote(pDocument) + " and ./status='OPEN'").isEmpty())
		{
			return;
		}
		final Map<String, Object> v = new LinkedHashMap<>();
		v.put("status", "APPROVED");
		Records.modify(pContext, Records.byKey(pDataset, IngestionPaths.DOCUMENT, pDocument), v);
		if (!Reader.keepDocuments(pDataset))
		{
			final Adaptation doc = Records.byKey(pDataset, IngestionPaths.DOCUMENT, pDocument);
			try
			{
				IngestionPaths.files().delete(Records.str(doc, "storedFile"));
			}
			catch (final java.io.IOException ex)
			{
				ModuleLog.get().warn("[multimodal-ingestion] stored file of document " + pDocument + " not deleted: " + ex.getMessage());
			}
		}
	}

	/** Deletes the records proposed of a document and their values (before a new reading). */
	static void deleteDrafts(final ProcedureContext pContext, final Adaptation pDataset, final String pDocument) throws Exception
	{
		for (final Adaptation d : Records.select(pDataset, IngestionPaths.DRAFT, "./document=" + Records.quote(pDocument)))
		{
			for (final Adaptation v : Records.select(pDataset, IngestionPaths.DRAFT_VALUE, "./draft=" + Records.quote(Records.id(d))))
			{
				pContext.doDelete(v.getAdaptationName(), false);
			}
			pContext.doDelete(d.getAdaptationName(), false);
		}
	}

	/** A steward, or the person who started the request the document was read in. */
	private static void requireReviewer(final Session pPerson, final Adaptation pDocument)
	{
		if (!ApprovalWorkflow.mayDecide(pPerson, pDocument))
		{
			throw new IllegalStateException("Only a data steward, an administrator, or the person who started the request reviews and approves documents.");
		}
	}
}
