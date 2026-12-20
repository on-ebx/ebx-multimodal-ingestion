package com.on.ebx.multimodalingestion;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.onwbp.adaptation.Adaptation;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.ui.UIButtonSpec;
import com.orchestranetworks.ui.selection.RecordEntitySelection;
import com.orchestranetworks.userservice.UserService;
import com.orchestranetworks.userservice.UserServiceDisplayConfigurator;
import com.orchestranetworks.userservice.UserServiceEventContext;
import com.orchestranetworks.userservice.UserServiceEventOutcome;
import com.orchestranetworks.userservice.UserServiceObjectContextBuilder;
import com.orchestranetworks.userservice.UserServicePaneWriter;
import com.orchestranetworks.userservice.UserServiceProcessEventOutcomeContext;
import com.orchestranetworks.userservice.UserServiceSetupDisplayContext;
import com.orchestranetworks.userservice.UserServiceSetupObjectContext;
import com.orchestranetworks.userservice.UserServiceValidateContext;

/**
 * "Fill in the fields", on a document type (administrators): lists the fields of its target (the table's fields; for a PIM
 * product, also the attributes of the family and its parents) and adds those not yet in "Fields read" with one click. Rows
 * already there are never changed, so an administrator's hints, labels and choices stand; a field can be left out by
 * unticking "Read".
 */
final class FillFieldsService implements UserService<RecordEntitySelection>
{
	static final String NAME = "FillFields";

	private Adaptation type;
	private String flash;
	private boolean flashOk;

	@Override
	public void setupObjectContext(final UserServiceSetupObjectContext<RecordEntitySelection> pContext, final UserServiceObjectContextBuilder pBuilder)
	{
		if (pContext.isInitialDisplay())
		{
			this.type = pContext.getEntitySelection().getRecord();
		}
	}

	@Override
	public void setupDisplay(final UserServiceSetupDisplayContext<RecordEntitySelection> pContext, final UserServiceDisplayConfigurator pConfigurator)
	{
		pConfigurator.setTitle("Fields read for “" + Records.str(this.type, "name") + "”");
		pConfigurator.setDetectionOfLostModificationDisabled(true);
		pConfigurator.setContent((com.orchestranetworks.userservice.UserServicePane) (pPane, pWriter) -> this.write(pWriter, pContext.getSession()));
		final List<UIButtonSpec> left = new ArrayList<>();
		if (IngestionAccess.isAdministrator(pContext.getSession()))
		{
			left.add(pConfigurator.newSubmitButton("Add the missing fields", this::add));
		}
		pConfigurator.setLeftButtons(left.toArray(new UIButtonSpec[0]));
		pConfigurator.setRightButtons(pConfigurator.newCloseButton());
	}

	private void write(final UserServicePaneWriter pWriter, final Session pSession)
	{
		final StringBuilder h = new StringBuilder("<style>" + Html.CSS + "</style><div class='didx'>");
		if (this.flash != null)
		{
			h.append("<div class='msg ").append(this.flashOk ? "ok" : "ko").append("'>").append(Html.esc(this.flash)).append("</div>");
			this.flash = null;
		}
		final Adaptation current = Records.byKey(this.type.getContainer(), IngestionPaths.DOCUMENT_TYPE, Records.id(this.type));
		final Target target;
		try
		{
			target = Target.of(current == null ? this.type : current);
		}
		catch (final Target.TargetException ex)
		{
			pWriter.add(h.append("<div class='msg ko'>").append(Html.esc(ex.getMessage())).append(" Correct the document type first.</div></div>").toString());
			return;
		}
		if (target.pim && (target.family == null || target.family.isEmpty()))
		{
			h.append("<div class='msg info'>No product family is set: only the product's own fields are listed. Set the family to read its attributes too.</div>");
		}
		final Set<String> have = this.existingTargets(target);
		final List<FieldSpec> found = target.discover();
		h.append("<p class='muted'>").append(found.size()).append(" field(s) found in ").append(Html.esc(target.table.getTablePath().format()))
			.append(target.pim ? " and the family's attributes" : "").append(". Fields already listed are kept as they are.</p>");
		h.append("<table class='list'><tr><th>Field</th><th>Kind</th><th>Where it goes</th><th>Required</th><th>Finds a record</th><th>Each language</th><th></th></tr>");
		for (final FieldSpec f : found)
		{
			h.append("<tr><td>").append(Html.esc(f.label)).append(f.unit == null ? "" : " <span class='muted'>(" + Html.esc(f.unit) + ")</span>").append("</td><td>")
				.append(Html.esc(FillFieldsService.kind(f))).append("</td><td class='muted'>").append(Html.esc(f.target)).append("</td><td>")
				.append(f.required ? "Yes" : "").append("</td><td>").append(f.keyField ? "Yes" : "").append("</td><td>").append(f.translatable ? "Yes" : "")
				.append("</td><td>").append(have.contains(f.target) ? "<span class='badge hi'>Listed</span>" : "<span class='badge mid'>New</span>")
				.append("</td></tr>");
		}
		h.append("</table></div>");
		pWriter.add(h.toString());
	}

	static String kind(final FieldSpec pField)
	{
		switch (pField.dataType)
		{
			case NUMBER:
				return "Number";
			case INTEGER:
				return "Whole number";
			case BOOLEAN:
				return "Yes / No";
			case DATE:
				return "Date";
			case OPTION:
				return "One of " + pField.options.size() + " values";
			default:
				return "Text";
		}
	}

	private Set<String> existingTargets(final Target pTarget)
	{
		final Set<String> out = new HashSet<>();
		for (final Adaptation r : Records.select(this.type.getContainer(), IngestionPaths.TYPE_FIELD, "./type=" + Records.quote(Records.id(this.type))))
		{
			out.add(Records.str(r, "target"));
		}
		return out;
	}

	private UserServiceEventOutcome add(final UserServiceEventContext pContext)
	{
		if (!IngestionAccess.isAdministrator(pContext.getSession()))
		{
			this.say("Only an administrator changes document types.", false);
			return null;
		}
		try
		{
			final Adaptation current = Records.byKey(this.type.getContainer(), IngestionPaths.DOCUMENT_TYPE, Records.id(this.type));
			final int added = DocumentTypes.addMissingFields(pContext.getSession(), current == null ? this.type : current);
			this.say(added == 0 ? "Every field is already listed." : added + " field(s) added. Untick “Read” on those a document never gives.", true);
		}
		catch (final Exception ex)
		{
			this.say(ex.getMessage() == null ? ex.toString() : ex.getMessage(), false);
		}
		return null;
	}

	private void say(final String pText, final boolean pOk)
	{
		this.flash = pText;
		this.flashOk = pOk;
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
