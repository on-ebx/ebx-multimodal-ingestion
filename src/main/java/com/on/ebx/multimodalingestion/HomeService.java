package com.on.ebx.multimodalingestion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onwbp.adaptation.Adaptation;
import com.orchestranetworks.service.ServiceKey;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.ui.UIButtonSpec;
import com.orchestranetworks.ui.selection.DatasetEntitySelection;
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
 * The home page of the Multimodal Ingestion perspective: how many documents wait for review, are being read, could not be
 * read or were approved this week, the documents waiting with a Review button each, and the two actions people come for
 * (upload, review the next one). A steward sees every document; anyone else sees their own.
 */
final class HomeService implements UserService<DatasetEntitySelection>
{
	static final String NAME = "Home";

	private Adaptation dataset;
	private Integer open;

	@Override
	public void setupObjectContext(final UserServiceSetupObjectContext<DatasetEntitySelection> pContext, final UserServiceObjectContextBuilder pBuilder)
	{
		if (pContext.isInitialDisplay())
		{
			this.dataset = pContext.getEntitySelection().getDataset();
		}
	}

	@Override
	public void setupDisplay(final UserServiceSetupDisplayContext<DatasetEntitySelection> pContext, final UserServiceDisplayConfigurator pConfigurator)
	{
		pConfigurator.setTitle("Multimodal Ingestion");
		pConfigurator.setDetectionOfLostModificationDisabled(true);
		pConfigurator.setContent((com.orchestranetworks.userservice.UserServicePane) (pPane, pWriter) -> this.write(pWriter, pContext.getSession()));
	}

	private void write(final UserServicePaneWriter pWriter, final Session pSession)
	{
		Html.assets(pWriter);
		final List<Adaptation> mine = new ArrayList<>();
		for (final Adaptation d : Records.select(this.dataset, IngestionPaths.DOCUMENT, null))
		{
			if (IngestionAccess.maySee(pSession, d))
			{
				mine.add(d);
			}
		}
		mine.sort(Comparator.comparingInt((Adaptation d) -> Records.intOf(d, "id")).reversed());
		final long weekAgo = System.currentTimeMillis() - 7L * 24 * 3600 * 1000;
		int ready = 0, reading = 0, failed = 0, approved = 0;
		for (final Adaptation d : mine)
		{
			final String s = Records.str(d, "status");
			if ("READY".equals(s))
			{
				ready++;
			}
			else if ("READING".equals(s) || "RECEIVED".equals(s))
			{
				reading++;
			}
			else if ("FAILED".equals(s))
			{
				failed++;
			}
		}
		final java.util.Set<String> visible = new java.util.HashSet<>();
		for (final Adaptation d : mine)
		{
			visible.add(Records.id(d));
		}
		for (final Adaptation draft : Records.select(this.dataset, IngestionPaths.DRAFT, "./status='APPROVED'"))
		{
			final Object on = draft.get(IngestionPaths.field("approvedOn"));
			if (on instanceof Date && ((Date) on).getTime() >= weekAgo && visible.contains(Records.str(draft, "document")))
			{
				approved++;
			}
		}
		final boolean steward = IngestionAccess.isSteward(pSession);
		final String url = pWriter.getURLForAjaxRequest(this::ajax);
		final UIButtonSpec openButton = pWriter.newSubmitButton("Open", this::openDocument);
		openButton.setId("didx_open");
		final UIButtonSpec uploadButton = pWriter.newSubmitButton("Upload", e -> UserServiceNext.nextService(
			ServiceKey.forModuleServiceName(IngestionPaths.MODULE_NAME, UploadService.NAME), this.dataset));
		uploadButton.setId("didx_upload");
		final StringBuilder h = new StringBuilder("<div class='didx'>");
		h.append("<div class='bar'>");
		if (IngestionAccess.mayUpload(pSession, this.dataset))
		{
			h.append(Html.action("btn", "Upload documents", "upload"));
		}
		if (steward && ready > 0)
		{
			h.append(Html.action("btn sec", "Review the next document", "open", "id", "0"));
		}
		h.append("</div>");
		h.append("<div class='tiles'>").append(HomeService.tile("ready", ready, "waiting for review")).append(HomeService.tile("", reading, "being read"))
			.append(HomeService.tile("failed", failed, "could not be read")).append(HomeService.tile("done", approved, "approved this week")).append("</div>");
		if (!ConnectorsBridge.available())
		{
			h.append("<div class='msg ko'>Documents cannot be read on this server: ebx-connectors is not installed or not started. They can still be uploaded.</div>");
		}
		if (IngestionAccess.isAdministrator(pSession))
		{
			h.append(HomeService.accessNotice(this.dataset));
		}
		h.append("<h3>").append(steward ? "Documents" : "Your documents").append("</h3>");
		if (mine.isEmpty())
		{
			h.append("<div class='msg info'>No document yet. Upload a product spec sheet, a supplier form or a certificate to start.</div>");
		}
		else
		{
			h.append("<table class='list'><tr><th>Document</th><th>Type</th><th>Status</th><th>Uploaded</th><th></th></tr>");
			int shown = 0;
			for (final Adaptation d : mine)
			{
				if (shown++ >= 50)
				{
					break;
				}
				final Adaptation type = Records.follow(d, "type", IngestionPaths.DOCUMENT_TYPE);
				final String s = Records.str(d, "status");
				h.append("<tr><td>").append(Html.esc(Records.str(d, "fileName"))).append("</td><td>").append(Html.esc(type == null ? "" : Records.str(type, "name")))
					.append("</td><td>").append(Html.status(s));
				if ("FAILED".equals(s) && Records.str(d, "message") != null)
				{
					h.append("<div class='muted'>").append(Html.esc(Records.clip(Records.str(d, "message"), 200))).append("</div>");
				}
				h.append("</td><td class='muted'>").append(Html.esc(Records.str(d, "uploadedBy"))).append(" · ")
					.append(Html.esc(Values.format((Date) d.get(IngestionPaths.field("uploadedOn"))))).append("</td><td>");
				h.append(Html.action("READY".equals(s) && steward ? "btn small" : "btn small sec", "READY".equals(s) && steward ? "Review" : "Open", "open", "id",
					Records.id(d))).append("</td></tr>");
			}
			h.append("</table>");
		}
		// while documents are being read, the page is drawn again after 5 seconds
		h.append(Html.page("home", url, "refresh", reading > 0 ? "5000" : "0"));
		h.append("</div>");
		pWriter.add(h.toString());
		pWriter.add("<div class='didx-hide'>");
		pWriter.addButton(openButton);
		pWriter.addButton(uploadButton);
		pWriter.add("</div>");
	}

	/** Tells administrators which perspective profiles cannot open the dataspace or dataset yet ({@link AccessCheck}). */
	private static String accessNotice(final Adaptation pDataset)
	{
		final List<String> missing = AccessCheck.missing(pDataset.getHome().getRepository());
		if (missing.isEmpty())
		{
			return "";
		}
		final StringBuilder h = new StringBuilder("<div class='msg ko'>These profiles cannot open Multimodal Ingestion yet. "
			+ "Add a rule for each in the dataset's (and, if listed, the dataspace's) Actions › Permissions:<ul>");
		for (final String line : missing)
		{
			h.append("<li>").append(Html.esc(line)).append("</li>");
		}
		return h.append("</ul>Read-only profiles still upload: the module writes their documents.</div>").toString();
	}

	private static String tile(final String pClass, final int pCount, final String pWhat)
	{
		return "<div class='tile " + pClass + "'><b>" + pCount + "</b><span>" + pWhat + "</span></div>";
	}

	private void ajax(final UserServiceAjaxContext pContext, final UserServiceAjaxResponse pResponse)
	{
		final ObjectNode out = Extraction.MAPPER.createObjectNode();
		try
		{
			final int id = Integer.parseInt(pContext.getParameter("id"));
			final Integer target = id == 0 ? ReviewService.nextToReview(this.dataset, pContext.getSession(), null) : Integer.valueOf(id);
			if (target == null)
			{
				throw new IllegalStateException("No document is waiting for review.");
			}
			final Adaptation d = Records.byId(this.dataset, IngestionPaths.DOCUMENT, target.intValue());
			if (d == null || !IngestionAccess.maySee(pContext.getSession(), d))
			{
				throw new IllegalStateException("This document cannot be shown to you.");
			}
			this.open = target;
			out.put("ok", true);
		}
		catch (final Exception ex)
		{
			out.put("error", ex.getMessage() == null ? ex.toString() : ex.getMessage());
		}
		pResponse.getWriter().add(out.toString());
	}

	/** Opens the chosen document's review page; with nothing chosen, redraws this page (used to refresh it). */
	private UserServiceEventOutcome openDocument(final UserServiceEventContext pContext)
	{
		if (this.open == null)
		{
			return null;
		}
		final Adaptation d = Records.byId(this.dataset, IngestionPaths.DOCUMENT, this.open.intValue());
		this.open = null;
		return d == null ? null : UserServiceNext.nextService(ServiceKey.forModuleServiceName(IngestionPaths.MODULE_NAME, ReviewService.NAME), d);
	}

	@Override
	public void validate(final UserServiceValidateContext<DatasetEntitySelection> pContext)
	{
	}

	@Override
	public UserServiceEventOutcome processEventOutcome(final UserServiceProcessEventOutcomeContext<DatasetEntitySelection> pContext,
		final UserServiceEventOutcome pOutcome)
	{
		return pOutcome;
	}
}
