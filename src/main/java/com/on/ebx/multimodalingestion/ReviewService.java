package com.on.ebx.multimodalingestion;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onwbp.adaptation.Adaptation;
import com.orchestranetworks.service.ServiceKey;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.ui.UIButtonSpec;
import com.orchestranetworks.ui.selection.RecordEntitySelection;
import com.orchestranetworks.userservice.UserService;
import com.orchestranetworks.userservice.UserServiceAjaxContext;
import com.orchestranetworks.userservice.UserServiceAjaxResponse;
import com.orchestranetworks.userservice.UserServiceDisplayConfigurator;
import com.orchestranetworks.userservice.UserServiceEventContext;
import com.orchestranetworks.userservice.UserServiceEventOutcome;
import com.orchestranetworks.userservice.UserServiceNext;
import com.orchestranetworks.userservice.UserServiceObjectContextBuilder;
import com.orchestranetworks.userservice.UserServicePaneWriter;
import com.orchestranetworks.userservice.UserServiceProcessEventOutcomeContext;
import com.orchestranetworks.userservice.UserServiceSetupDisplayContext;
import com.orchestranetworks.userservice.UserServiceSetupObjectContext;
import com.orchestranetworks.userservice.UserServiceValidateContext;

/**
 * "Review", on a document: the document on the left, the values read on the right, each with how sure the AI is and the
 * words it came from (a click shows the page). The steward accepts, corrects or rejects each value, then approves: only
 * then is the record created or updated in the target, with the steward's own rights. Everything happens on this page,
 * with the next action offered (next document to review). A person who is not a steward sees the page read only.
 */
final class ReviewService implements UserService<RecordEntitySelection>
{
	static final String NAME = "Review";

	private Adaptation document;
	/** A message to show once (result of the last action). */
	private Flash flash;
	private Integer nextDocument;

	@Override
	public void setupObjectContext(final UserServiceSetupObjectContext<RecordEntitySelection> pContext, final UserServiceObjectContextBuilder pBuilder)
	{
		if (pContext.isInitialDisplay())
		{
			this.document = pContext.getEntitySelection().getRecord();
		}
	}

	@Override
	public void setupDisplay(final UserServiceSetupDisplayContext<RecordEntitySelection> pContext, final UserServiceDisplayConfigurator pConfigurator)
	{
		final Adaptation doc = this.fresh();
		pConfigurator.setTitle(doc == null ? "Review" : "Review “" + Records.str(doc, "fileName") + "”");
		pConfigurator.setDetectionOfLostModificationDisabled(true);
		pConfigurator.setContent((com.orchestranetworks.userservice.UserServicePane) (pPane, pWriter) -> this.write(pWriter, pContext.getSession()));
		if (doc != null && Records.str(doc, "workDataspace") != null && ApprovalWorkflow.step(pContext.getSession()) != ApprovalWorkflow.Step.NONE)
		{
			pConfigurator.setLeftButtons(pConfigurator.newSubmitButton("Back to the request", this::backToRequest));
		}
		pConfigurator.setRightButtons(pConfigurator.newCloseButton());
	}

	/** In a request's step: back to its page, which lists its documents and submits it. */
	private UserServiceEventOutcome backToRequest(final UserServiceEventContext pContext)
	{
		final Adaptation doc = this.fresh();
		final Adaptation type = doc == null ? null : Records.follow(doc, "type", IngestionPaths.DOCUMENT_TYPE);
		final com.onwbp.adaptation.AdaptationHome work = ApprovalWorkflow.workHome(doc);
		if (type == null || work == null)
		{
			return null;
		}
		try
		{
			return UserServiceNext.nextService(ServiceKey.forModuleServiceName(IngestionPaths.MODULE_NAME, UploadService.TABLE_NAME), Target.of(type).in(work).table);
		}
		catch (final Target.TargetException ex)
		{
			this.flash = new Flash(ex.getMessage(), false);
			return null;
		}
	}

	/** The document as stored now (a reading or a decision may have changed it since the page was opened). */
	private Adaptation fresh()
	{
		if (this.document == null)
		{
			return null;
		}
		final Adaptation d = Records.byId(this.document.getContainer(), IngestionPaths.DOCUMENT, Records.intOf(this.document, "id"));
		return d == null ? this.document : d;
	}

	private void write(final UserServicePaneWriter pWriter, final Session pSession)
	{
		Html.assets(pWriter);
		final Adaptation doc = this.fresh();
		if (doc == null || !IngestionAccess.maySee(pSession, doc))
		{
			pWriter.add("<div class='didx'><div class='msg ko'>This document cannot be shown to you.</div></div>");
			return;
		}
		final boolean steward = ApprovalWorkflow.mayDecide(pSession, doc); // a steward, or the person who started the request it was read in
		final Adaptation dataset = doc.getContainer();
		final Adaptation type = Records.follow(doc, "type", IngestionPaths.DOCUMENT_TYPE);
		final double threshold = type == null ? 0.9 : Reader.threshold(dataset, type);
		final String status = Records.str(doc, "status");
		final String url = pWriter.getURLForAjaxRequest(this::ajax);
		final UIButtonSpec refresh = pWriter.newSubmitButton("Refresh", e -> null);
		refresh.setId("didx_refresh");
		final UIButtonSpec next = pWriter.newSubmitButton("Next", this::goNext);
		next.setId("didx_next");

		final StringBuilder h = new StringBuilder("<div class='didx'>");
		h.append("<div class='bar'>").append(Html.status(status)).append(" <span class='muted'>").append(Html.esc(type == null ? "" : Records.str(type, "name")))
			.append(" · uploaded by ").append(Html.esc(Records.str(doc, "uploadedBy")))
			.append(Records.intOf(doc, "pages") > 0 ? " · " + Records.intOf(doc, "pages") + " page(s)" : "")
			.append(Records.bool(doc, "fromImage") ? " · read from an image: every value needs a look" : "").append("</span>")
			.append(Records.bool(doc, "confidential") ? " <span class='badge warn'>Confidential: never sent to an AI</span>" : "").append("</div>");
		h.append(ReviewService.aiCalls(dataset, Records.intOf(doc, "id")));
		if (this.flash != null)
		{
			h.append(this.flash.html());
			this.flash = null;
		}
		final String message = Records.str(doc, "message");
		if (message != null)
		{
			h.append("<div class='msg ").append("FAILED".equals(status) ? "ko" : "info").append("'>").append(Html.esc(message)).append("</div>");
		}
		if ("READING".equals(status) || "RECEIVED".equals(status))
		{
			h.append("<div class='msg info'>The document is being read. This page updates by itself.</div>");
			h.append(Html.page("reading", url));
			pWriter.add(h.toString());
			pWriter.add("<div class='didx-hide'>");
			pWriter.addButton(refresh);
			pWriter.add("</div></div>");
			return;
		}
		final List<Adaptation> drafts = Records.select(dataset, IngestionPaths.DRAFT, "./document=" + Records.quote(Records.id(doc)));
		drafts.sort(Comparator.comparingInt(d -> Records.intOf(d, "sortOrder")));
		// the actions on the whole document
		h.append("<div class='bar'>");
		final boolean open = drafts.stream().anyMatch(d -> "OPEN".equals(Records.str(d, "status")));
		if (steward && open)
		{
			final Adaptation first = drafts.stream().filter(d -> "OPEN".equals(Records.str(d, "status"))).findFirst().get();
			final boolean update = "UPDATE".equals(Records.str(first, "action"));
			final String what = type != null && "PIM_PRODUCT".equals(Records.str(type, "targetKind")) ? "product" : "record";
			h.append(Html.action("btn", "Approve and " + (update ? "update " : "create ") + what, "approve", "draft", Records.id(first)));
			h.append(Html.action("btn sec", Approval.linesOf(dataset, first).isEmpty() ? "Accept all sure values" : "Accept all sure values and the lines",
				"acceptAll", "draft", Records.id(first)));
			h.append(Html.action("btn warn", "Reject document", "reject", "confirm", "Reject this document? Nothing will be written."));
		}
		if (steward && !"APPROVED".equals(status))
		{
			h.append(Html.action("btn sec", "Read again", "reread"));
		}
		h.append(Html.action("btn sec", "Next document to review", "next"));
		h.append("</div>");
		ReviewService.typeBar(h, doc, type, steward && !"APPROVED".equals(status));
		h.append("<div class='split'><div class='viewer' id='didx_viewer'><div class='muted'>Loading the document…</div></div><div class='fields'>");
		if (drafts.isEmpty())
		{
			h.append("<div class='msg info'>Nothing was proposed from this document.</div>");
		}
		for (final Adaptation draft : drafts)
		{
			ReviewService.draft(h, draft, steward, threshold);
		}
		h.append("</div></div></div>");
		h.append(Html.page("review", url));
		pWriter.add(h.toString());
		pWriter.add("<div class='didx-hide'>");
		pWriter.addButton(refresh);
		pWriter.addButton(next);
		pWriter.add("</div>");
	}

	/** One record proposed: its action and the values read. */
	/** The document type, how it was chosen, and (for a steward, before approval) a way to change it and read again. */
	private static void typeBar(final StringBuilder pH, final Adaptation pDocument, final Adaptation pType, final boolean pMayChange)
	{
		pH.append("<div class='bar'><span class='muted'>Document type:</span> <b>")
			.append(Html.esc(pType == null ? "not found" : Records.str(pType, "name"))).append("</b>");
		if (pType != null && Records.bool(pDocument, "typeDetected"))
		{
			pH.append(" <span class='muted'>(found by the module: check it)</span>");
		}
		if (pMayChange)
		{
			pH.append(" <select id='didx_type' aria-label='Another document type'>");
			for (final Adaptation t : Records.select(pDocument.getContainer(), IngestionPaths.DOCUMENT_TYPE, "./active=true"))
			{
				final String code = Records.id(t);
				pH.append("<option value='").append(Html.esc(code)).append("'").append(pType != null && code.equals(Records.id(pType)) ? " selected" : "")
					.append(">").append(Html.esc(Records.str(t, "name"))).append("</option>");
			}
			pH.append("</select> ").append(Html.action("btn sec small", "Read again as this type", "changeType"));
		}
		pH.append("</div>");
	}

	private static void draft(final StringBuilder pHtml, final Adaptation pDraft, final boolean pSteward, final double pThreshold)
	{
		final String status = Records.str(pDraft, "status");
		final boolean editable = pSteward && "OPEN".equals(status);
		pHtml.append("<h3>").append(Html.esc(Records.str(pDraft, "title"))).append(" <span class='muted'>· ")
			.append("UPDATE".equals(Records.str(pDraft, "action")) ? "updates an existing record" : "creates a new record").append("</span></h3>");
		if (!"OPEN".equals(status))
		{
			pHtml.append("<div class='msg ").append("APPROVED".equals(status) ? "ok" : "info").append("'>")
				.append("APPROVED".equals(status) ? "Approved by " + Html.esc(Records.str(pDraft, "approvedBy")) + ": record " + Html.esc(Records.str(pDraft, "resultRecord"))
					: "Rejected by " + Html.esc(Records.str(pDraft, "approvedBy")))
				.append("</div>");
		}
		final Adaptation dataset = pDraft.getContainer();
		final List<Adaptation> values = Records.select(dataset, IngestionPaths.DRAFT_VALUE, "./draft=" + Records.quote(Records.id(pDraft)));
		final List<Object[]> rows = new ArrayList<>();
		for (final Adaptation v : values)
		{
			final Adaptation fieldRow = Records.follow(v, "field", IngestionPaths.TYPE_FIELD);
			if (fieldRow != null)
			{
				rows.add(new Object[] { v, fieldRow });
			}
		}
		rows.sort(Comparator.comparingInt((Object[] r) -> Records.intOf((Adaptation) r[1], "sortOrder")).thenComparing(r -> String.valueOf(Records.str(
			(Adaptation) r[0], "language"))));
		for (final Object[] r : rows)
		{
			ReviewService.value(pHtml, (Adaptation) r[0], Target.spec((Adaptation) r[1]), editable, pThreshold);
		}
	}

	private static void value(final StringBuilder pHtml, final Adaptation pValue, final FieldSpec pField, final boolean pEditable, final double pThreshold)
	{
		final String id = Records.id(pValue);
		final String decision = Records.str(pValue, "decision") == null ? "PENDING" : Records.str(pValue, "decision");
		final String language = Records.str(pValue, "language");
		final String shown = Records.str(pValue, "finalValue") != null ? Records.str(pValue, "finalValue") : Records.str(pValue, "proposedValue");
		pHtml.append("<div class='field ").append(decision).append("' id='didx_v").append(id).append("'><div class='top'><label for='didx_i").append(id)
			.append("'>").append(Html.esc(pField.label)).append(language == null ? "" : " <span class='muted'>(" + Html.esc(Html.language(language)) + ")</span>")
			.append(pField.required ? " <span class='muted' title='Required'>*</span>" : "").append("</label><span>")
			.append(Html.confidence(pValue.get(IngestionPaths.field("confidence")), pThreshold, Records.bool(pValue, "quoteVerified")))
			.append(" <span class='muted' id='didx_w").append(id).append("'>").append(ReviewService.word(decision)).append("</span></span></div>");
		final String disabled = pEditable ? "" : " disabled";
		if (pField.dataType == FieldSpec.DataType.OPTION && !pField.options.isEmpty())
		{
			pHtml.append("<select id='didx_i").append(id).append("'").append(disabled).append(" data-didx-decide='").append(id)
				.append("'><option value=''>—</option>");
			final String code = shown == null ? null : Values.option(shown, pField.options);
			for (final Map.Entry<String, String> o : pField.options.entrySet())
			{
				pHtml.append("<option value='").append(Html.esc(o.getKey())).append("'").append(o.getKey().equals(code) ? " selected" : "").append('>')
					.append(Html.esc(o.getValue())).append("</option>");
			}
			pHtml.append("</select>");
		}
		else
		{
			pHtml.append("<input type='text' id='didx_i").append(id).append("' value='").append(Html.esc(shown)).append("'").append(disabled)
				.append(pField.unit == null ? "" : " placeholder='" + Html.esc(pField.unit) + "'").append(" data-didx-decide='").append(id)
				.append("'>");
		}
		final String quote = Records.str(pValue, "quote");
		final int page = Records.intOf(pValue, "page");
		if (quote != null || page > 0)
		{
			pHtml.append("<div class='quote'>");
			if (quote != null)
			{
				pHtml.append("“").append(Html.esc(Records.clip(quote, 300))).append("”").append(Records.bool(pValue, "quoteVerified") ? "" : " (not found word for word)");
			}
			if (page > 0)
			{
				pHtml.append(" <a href='#' data-didx-op='page' data-didx-page='").append(page).append("'>page ").append(page).append("</a>");
			}
			pHtml.append("</div>");
		}
		final String now = Records.str(pValue, "currentValue");
		if (now != null)
		{
			pHtml.append("<div class='now'>Now in the master: ").append(Html.esc(now)).append("</div>");
		}
		if (pEditable)
		{
			pHtml.append(Html.action("btn small", "Accept", "decide", "value", String.valueOf(id), "decision", "ACCEPTED"));
			pHtml.append(Html.action("btn small warn", "Reject", "decide", "value", String.valueOf(id), "decision", "REJECTED"));
		}
		pHtml.append("</div>");
	}

	static String word(final String pDecision)
	{
		switch (pDecision)
		{
			case "ACCEPTED":
				return "Accepted";
			case "CORRECTED":
				return "Corrected";
			case "REJECTED":
				return "Rejected";
			default:
				return "To check";
		}
	}

	// ------------------------------------------------------------------ ajax

	private void ajax(final UserServiceAjaxContext pContext, final UserServiceAjaxResponse pResponse)
	{
		final ObjectNode out = Extraction.MAPPER.createObjectNode();
		final Session session = pContext.getSession();
		final Adaptation doc = this.fresh();
		final String op = pContext.getParameter("op");
		try
		{
			if (doc == null || !IngestionAccess.maySee(session, doc))
			{
				throw new IllegalStateException("This document cannot be shown to you.");
			}
			if ("state".equals(op))
			{
				pResponse.getWriter().add(String.valueOf(Records.str(doc, "status")));
				return;
			}
			switch (op == null ? "" : op)
			{
				case "doc":
				{
					final byte[] content = IngestionPaths.files().read(Records.str(doc, "storedFile"));
					final DocumentFiles.Format f = DocumentFiles.detect(Records.str(doc, "fileName"), java.util.Arrays.copyOf(content, Math.min(16, content.length)));
					out.put("mime", f == null ? "application/octet-stream" : f.mimeType);
					out.put("name", Records.str(doc, "fileName"));
					out.put("data", Base64.getEncoder().encodeToString(content));
					break;
				}
				case "decide":
				{
					final Adaptation value = this.valueOfThisDocument(doc, pContext.getParameter("value"));
					final String decision = Approval.decide(session, value, pContext.getParameter("decision"), pContext.getParameter("text"));
					final Adaptation after = Records.byKey(doc.getContainer(), IngestionPaths.DRAFT_VALUE, Records.id(value));
					out.put("decision", decision);
					out.put("word", ReviewService.word(decision));
					out.put("finalValue", after == null || Records.str(after, "finalValue") == null ? "" : Records.str(after, "finalValue"));
					break;
				}
				case "acceptAll":
				{
					final int n = Approval.acceptConfident(session, this.draftOfThisDocument(doc, pContext.getParameter("draft")));
					this.flash = new Flash(n == 0 ? "No value left to accept: the others need a look." : n + " value(s) accepted.", true);
					break;
				}
				case "approve":
				{
					final Adaptation draft = this.draftOfThisDocument(doc, pContext.getParameter("draft"));
					final Approval.Result r = Approval.approve(session, draft, "1".equals(pContext.getParameter("leavePending")));
					if (r.problems.isEmpty() && r.record == null && !r.pending.isEmpty())
					{
						this.flash = new Flash("Nothing was written yet. " + r.pending.size()
							+ " value(s) read from the document are still To check: accept, correct or reject them first.", false)
								.items(r.pending).action("Approve without them", "approve", "draft", Records.id(draft), "leavePending", "1");
					}
					else if (r.problems.isEmpty())
					{
						this.flash = new Flash((r.created ? "Created" : "Updated") + " record " + r.record + " with " + r.written + " value(s)" + (r.lines > 0 ? ", and " + r.lines + " line(s) linked to it." : ".")
							+ (r.governed == null ? "" : " " + r.governed), true)
							.action("Next document to review", "next");
					}
					else
					{
						this.flash = new Flash("Nothing was written:", false).items(r.problems);
					}
					break;
				}
				case "reject":
					Approval.reject(session, doc);
					this.flash = new Flash("Document rejected. Nothing was written.", true);
					break;
				case "reread":
					Approval.reread(session, doc);
					break;
				case "changeType":
					this.flash = new Flash("Reading it again as “" + Approval.changeType(session, doc, pContext.getParameter("type")) + "”.", true);
					break;
				case "next":
				{
					this.nextDocument = ReviewService.nextToReview(doc.getContainer(), session, doc);
					out.put("none", this.nextDocument == null);
					break;
				}
				default:
					throw new IllegalArgumentException("Unknown action.");
			}
		}
		catch (final Exception ex)
		{
			out.removeAll();
			out.put("error", ex.getMessage() == null ? ex.toString() : ex.getMessage());
		}
		if (this.flash != null)
		{
			// the answer carries the message: the page shows it after its refresh (the ajax call may not reach the page's own state)
			out.set("message", this.flash.json());
			out.put("ok", this.flash.ok);
			this.flash = null;
		}
		pResponse.getWriter().add(out.toString());
	}

	/**
	 * A message shown on the page after an action: plain text, an optional list, and an optional action button. It travels
	 * as data (no HTML), and both the server and the script write it with escaping.
	 */
	static final class Flash
	{
		final String text;
		final boolean ok;
		private final List<String> items = new ArrayList<>();
		private String[] action;

		Flash(final String pText, final boolean pOk)
		{
			this.text = pText;
			this.ok = pOk;
		}

		Flash items(final List<String> pItems)
		{
			this.items.addAll(pItems);
			return this;
		}

		/** The button: label, action, then pairs of parameter name and value. */
		Flash action(final String... pLabelOpAndParams)
		{
			this.action = pLabelOpAndParams.clone();
			return this;
		}

		String html()
		{
			final StringBuilder b = new StringBuilder("<div class='msg ").append(this.ok ? "ok" : "ko").append("'>").append(Html.esc(this.text));
			if (!this.items.isEmpty())
			{
				b.append("<ul>");
				for (final String i : this.items)
				{
					b.append("<li>").append(Html.esc(i)).append("</li>");
				}
				b.append("</ul>");
			}
			if (this.action != null)
			{
				final String[] params = java.util.Arrays.copyOfRange(this.action, 2, this.action.length);
				b.append(' ').append(Html.action("btn sec small", this.action[0], this.action[1], params));
			}
			return b.append("</div>").toString();
		}

		ObjectNode json()
		{
			final ObjectNode o = Extraction.MAPPER.createObjectNode();
			o.put("text", this.text);
			final com.fasterxml.jackson.databind.node.ArrayNode list = o.putArray("items");
			this.items.forEach(list::add);
			if (this.action != null)
			{
				final ObjectNode a = o.putObject("action");
				a.put("label", this.action[0]);
				a.put("op", this.action[1]);
				final ObjectNode p = a.putObject("params");
				for (int i = 2; i + 1 < this.action.length; i += 2)
				{
					p.put(this.action[i], this.action[i + 1]);
				}
			}
			return o;
		}
	}

	/** A value of one of this document's records proposed (never another document's, whatever the page sends). */
	private Adaptation valueOfThisDocument(final Adaptation pDocument, final String pValueId)
	{
		final Adaptation value = Records.byKey(pDocument.getContainer(), IngestionPaths.DRAFT_VALUE, pValueId);
		final Adaptation draft = value == null ? null : Records.follow(value, "draft", IngestionPaths.DRAFT);
		if (draft == null || !Records.id(pDocument).equals(Records.str(draft, "document")))
		{
			throw new IllegalArgumentException("This value is not part of this document.");
		}
		return value;
	}

	private Adaptation draftOfThisDocument(final Adaptation pDocument, final String pDraftId)
	{
		final Adaptation draft = Records.byKey(pDocument.getContainer(), IngestionPaths.DRAFT, pDraftId);
		if (draft == null || !Records.id(pDocument).equals(Records.str(draft, "document")))
		{
			throw new IllegalArgumentException("This record is not part of this document.");
		}
		return draft;
	}

	/** The oldest document ready for review that the person may see, other than the current one (in a request: of that request). */
	static Integer nextToReview(final Adaptation pDataset, final Session pSession, final Adaptation pCurrent)
	{
		Integer best = null;
		final int current = pCurrent == null ? -1 : Records.intOf(pCurrent, "id");
		// in a request, its own documents only
		final String work = pCurrent == null ? null : Records.str(pCurrent, "workDataspace");
		for (final Adaptation d : Records.select(pDataset, IngestionPaths.DOCUMENT, "./status='READY'" + (work == null ? "" : " and ./workDataspace=" + Records.quote(work))))
		{
			final int id = Records.intOf(d, "id");
			if (id != current && IngestionAccess.maySee(pSession, d) && (best == null || id < best.intValue()))
			{
				best = Integer.valueOf(id);
			}
		}
		return best;
	}

	private UserServiceEventOutcome goNext(final UserServiceEventContext pContext)
	{
		if (this.nextDocument == null || this.document == null)
		{
			return null;
		}
		final Adaptation next = Records.byId(this.document.getContainer(), IngestionPaths.DOCUMENT, this.nextDocument.intValue());
		return next == null ? null : UserServiceNext.nextService(ServiceKey.forModuleServiceName(IngestionPaths.MODULE_NAME, ReviewService.NAME), next);
	}

	@Override
	public void validate(final UserServiceValidateContext<RecordEntitySelection> pContext)
	{
	}

	@Override
	public UserServiceEventOutcome processEventOutcome(final UserServiceProcessEventOutcomeContext<RecordEntitySelection> pContext,
		final UserServiceEventOutcome pOutcome)
	{
		return pOutcome;
	}
	/** One line on what was sent to an AI for this document: the evidence a security review asks for. */
	static String aiCalls(final Adaptation pDataset, final int pDocument)
	{
		final java.util.List<Adaptation> calls = Records.select(pDataset, IngestionPaths.AI_CALL, "./document=" + pDocument);
		if (calls.isEmpty())
		{
			return "<div class='muted small'>Nothing of this document was sent to an AI.</div>";
		}
		final Adaptation last = calls.get(calls.size() - 1);
		final boolean masked = "TEXT_MASKED".equals(Records.str(last, "sent"));
		final StringBuilder h = new StringBuilder("<div class='muted small'>Sent to an AI ").append(calls.size()).append(" time(s). Last: ")
			.append(masked ? "the text only, " + Records.intOf(last, "maskedValues") + " identifier(s) masked" : "the whole file")
			.append(", through the connection “").append(Html.esc(Records.str(last, "connection"))).append("”, on ")
			.append(Html.esc(Values.format((java.util.Date) last.get(IngestionPaths.field("calledOn"))))).append(" (")
			.append(Html.esc("FAILED".equals(Records.str(last, "outcome")) ? "failed" : "answered")).append("). Every call is listed in AI calls.</div>");
		return h.toString();
	}
}
