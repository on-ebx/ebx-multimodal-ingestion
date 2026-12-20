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
	private String flash;
	private boolean flashOk;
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
		pConfigurator.setRightButtons(pConfigurator.newCloseButton());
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
		pWriter.add("<style>" + Html.CSS + "</style>");
		final Adaptation doc = this.fresh();
		if (doc == null || !IngestionAccess.maySee(pSession, doc))
		{
			pWriter.add("<div class='didx'><div class='msg ko'>This document cannot be shown to you.</div></div>");
			return;
		}
		final boolean steward = IngestionAccess.isSteward(pSession);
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
			.append(Records.bool(doc, "fromImage") ? " · read from an image: every value needs a look" : "").append("</span></div>");
		if (this.flash != null)
		{
			h.append("<div class='msg ").append(this.flashOk ? "ok" : "ko").append("'>").append(this.flash).append("</div>");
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
			pWriter.add(h.toString());
			pWriter.addButton(refresh);
			pWriter.add("</div>");
			pWriter.addJS(Html.JS + "(function(){var u=" + Html.js(url) + ";var t=setInterval(async function(){var s=await didxAjax(u,{op:'state'});"
				+ "if(s!=='READING'&&s!=='RECEIVED'){clearInterval(t);document.getElementById('didx_refresh').click();}},3000);})();");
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
			h.append("<button class='btn' onclick=\"didxDo('approve',{draft:").append(Records.id(first)).append("})\">Approve and ")
				.append(update ? "update " : "create ").append(what).append("</button>");
			h.append("<button class='btn sec' onclick=\"didxDo('acceptAll',{draft:").append(Records.id(first))
				.append("})\">Accept all sure values</button>");
			h.append("<button class='btn warn' onclick=\"if(confirm('Reject this document? Nothing will be written.'))didxDo('reject',{})\">Reject document</button>");
		}
		if (steward && !"APPROVED".equals(status))
		{
			h.append("<button class='btn sec' onclick=\"didxDo('reread',{})\">Read again</button>");
		}
		h.append("<button class='btn sec' onclick=\"didxNext()\">Next document to review</button>");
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
		pWriter.add(h.toString());
		pWriter.addButton(refresh);
		pWriter.addButton(next);
		pWriter.addJS(Html.JS + "window.didxUrl=" + Html.js(url) + ";"
			+ "window.didxRefresh=function(){document.getElementById('didx_refresh').click();};"
			+ "window.didxDo=async function(op,p){p=p||{};p.op=op;var r=JSON.parse(await didxAjax(didxUrl,p));if(r.error){alert(r.error);return;}"
			+ "if(r.message){try{sessionStorage.setItem('didxFlash',JSON.stringify({m:r.message,ok:r.ok}));}catch(e){}}didxRefresh();};"
			+ "(function(){try{var f=sessionStorage.getItem('didxFlash');if(!f){return;}sessionStorage.removeItem('didxFlash');f=JSON.parse(f);"
			+ "var top=document.querySelector('.didx');if(!top){return;}var d=document.createElement('div');d.className='msg '+(f.ok?'ok':'ko');d.innerHTML=f.m;"
			+ "top.insertBefore(d,top.firstChild);}catch(e){}})();"
			+ "window.didxDecide=async function(id,decision,input){var p={op:'decide',value:id,decision:decision};if(input){p.text=input.value;}"
			+ "var r=JSON.parse(await didxAjax(didxUrl,p));if(r.error){alert(r.error);return;}var box=document.getElementById('didx_v'+id);"
			+ "box.className='field '+r.decision;var w=document.getElementById('didx_w'+id);if(w){w.textContent=r.word;}"
			+ "var i=document.getElementById('didx_i'+id);if(i&&r.finalValue!==undefined){i.value=r.finalValue;}};"
			+ "window.didxNext=async function(){var r=JSON.parse(await didxAjax(didxUrl,{op:'next'}));if(r.none){alert('No other document is waiting for review.');return;}"
			+ "document.getElementById('didx_next').click();};"
			+ "window.didxPage=function(n){var f=document.getElementById('didx_frame');if(f&&window.didxBlob){f.src=window.didxBlob+'#page='+n;}};"
			+ "(async function(){var v=document.getElementById('didx_viewer');try{var r=JSON.parse(await didxAjax(didxUrl,{op:'doc'}));if(r.error){v.innerHTML="
			+ "'<div class=\"msg ko\">'+r.error+'</div>';return;}var bin=atob(r.data);var a=new Uint8Array(bin.length);for(var i=0;i<bin.length;i++)a[i]=bin.charCodeAt(i);"
			+ "window.didxBlob=URL.createObjectURL(new Blob([a],{type:r.mime}));if(r.mime.indexOf('image/')===0){v.innerHTML='<img alt=\"document\" src=\"'+didxBlob+'\">';}"
			+ "else if(r.mime==='application/pdf'){v.innerHTML='<iframe id=\"didx_frame\" title=\"document\" src=\"'+didxBlob+'\"></iframe>';}"
			+ "else{v.innerHTML='<div class=\"msg info\">This format is not shown here. <a class=\"btn sec small\" download=\"'+r.name+'\" href=\"'+didxBlob+'\">Download</a></div>';}"
			+ "}catch(e){v.innerHTML='<div class=\"msg ko\">The document could not be shown.</div>';}})();");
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
			pH.append("</select> <button class='btn sec small' onclick=\"didxDo('changeType',{type:document.getElementById('didx_type').value})\">"
				+ "Read again as this type</button>");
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
			pHtml.append("<select id='didx_i").append(id).append("'").append(disabled).append(" onchange=\"didxDecide(").append(id)
				.append(",'CORRECTED',this)\"><option value=''>—</option>");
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
				.append(pField.unit == null ? "" : " placeholder='" + Html.esc(pField.unit) + "'").append(" onchange=\"didxDecide(").append(id)
				.append(",'CORRECTED',this)\">");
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
				pHtml.append(" <a onclick='didxPage(").append(page).append(")'>page ").append(page).append("</a>");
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
			pHtml.append("<button class='btn small' onclick=\"didxDecide(").append(id).append(",'ACCEPTED')\">Accept</button>");
			pHtml.append("<button class='btn small warn' onclick=\"didxDecide(").append(id).append(",'REJECTED')\">Reject</button>");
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
					this.say(n == 0 ? "No value left to accept: the others need a look." : n + " value(s) accepted.", true);
					break;
				}
				case "approve":
				{
					final Adaptation draft = this.draftOfThisDocument(doc, pContext.getParameter("draft"));
					final Approval.Result r = Approval.approve(session, draft, "1".equals(pContext.getParameter("leavePending")));
					if (r.problems.isEmpty() && r.record == null && !r.pending.isEmpty())
					{
						final StringBuilder b = new StringBuilder("Nothing was written yet. ").append(r.pending.size())
							.append(" value(s) read from the document are still To check: accept, correct or reject them first.<ul>");
						for (final String p : r.pending)
						{
							b.append("<li>").append(Html.esc(p)).append("</li>");
						}
						b.append("</ul><a class='btn sec small' onclick=\"didxDo('approve',{draft:").append(Records.id(draft))
							.append(",leavePending:'1'})\">Approve without them</a>");
						this.say(b.toString(), false);
					}
					else if (r.problems.isEmpty())
					{
						this.say((r.created ? "Created" : "Updated") + " record " + Html.esc(r.record) + " with " + r.written + " value(s). "
							+ "<a class='btn sec small' onclick='didxNext()'>Next document to review</a>", true);
					}
					else
					{
						final StringBuilder b = new StringBuilder("Nothing was written:<ul>");
						for (final String p : r.problems)
						{
							b.append("<li>").append(Html.esc(p)).append("</li>");
						}
						this.say(b.append("</ul>").toString(), false);
					}
					break;
				}
				case "reject":
					Approval.reject(session, doc);
					this.say("Document rejected. Nothing was written.", true);
					break;
				case "reread":
					Approval.reread(session, doc);
					break;
				case "changeType":
					this.say("Reading it again as “" + Html.esc(Approval.changeType(session, doc, pContext.getParameter("type"))) + "”.", true);
					break;
				case "next":
				{
					this.nextDocument = ReviewService.nextToReview(doc.getContainer(), session, Records.intOf(doc, "id"));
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
			out.put("message", this.flash);
			out.put("ok", this.flashOk);
			this.flash = null;
		}
		pResponse.getWriter().add(out.toString());
	}

	private void say(final String pHtml, final boolean pOk)
	{
		this.flash = pHtml;
		this.flashOk = pOk;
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

	/** The oldest document ready for review that the person may see, other than the current one. */
	static Integer nextToReview(final Adaptation pDataset, final Session pSession, final int pCurrent)
	{
		Integer best = null;
		for (final Adaptation d : Records.select(pDataset, IngestionPaths.DOCUMENT, "./status='READY'"))
		{
			final int id = Records.intOf(d, "id");
			if (id != pCurrent && IngestionAccess.maySee(pSession, d) && (best == null || id < best.intValue()))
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
}
