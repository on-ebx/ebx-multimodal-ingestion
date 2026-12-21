package com.on.ebx.multimodalingestion;

import java.util.ArrayList;
import java.util.List;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.SchemaExtensions;
import com.orchestranetworks.schema.SchemaExtensionsContext;
import com.orchestranetworks.service.AccessPermission;
import com.orchestranetworks.service.AccessRule;
import com.orchestranetworks.service.Role;
import com.orchestranetworks.service.Session;

/**
 * Who may do what in Multimodal Ingestion, declared in the module's data model so it holds on every instance with no setting
 * in Administration (EBX permissions still apply on top; the most restrictive wins).
 *
 * <ul>
 * <li>Administrators: everything, including document types and settings.</li>
 * <li>Stewards (role Steward by default; {@code -Debx.multimodalingestion.stewards=Steward,OtherRole}): upload, review, approve,
 * test documents and accuracy runs. Document types and settings are read only.</li>
 * <li>Everyone else (Business User, Requester...): reads document types; sees only the documents they uploaded, and the
 * records proposed from them; changes nothing by hand. Whether they may upload is a setting (off by default, see
 * {@link #mayUpload}).</li>
 * </ul>
 *
 * <p>The module writes its own rows (uploads, readings, decisions) with a system session after checking these rules, so
 * the rules here only govern what people see and change in the tables themselves.
 */
public final class IngestionAccess implements SchemaExtensions
{
	private static final AccessRule ADMIN_EDITS = (pRecord, pSession, pNode) -> IngestionAccess.isAdministrator(pSession) ? AccessPermission.getReadWrite()
		: AccessPermission.getReadOnly(UserMessage.createInfo("Only an administrator changes document types and settings."));

	private static final AccessRule STEWARD_EDITS = (pRecord, pSession, pNode) -> IngestionAccess.isSteward(pSession) ? AccessPermission.getReadWrite()
		: AccessPermission.getReadOnly(UserMessage.createInfo("Only a data steward or an administrator changes this."));

	/** Documents: a steward sees all; anyone else sees their own only. */
	private static final AccessRule OWN_DOCUMENTS = (pRecord, pSession, pNode) -> {
		if (IngestionAccess.isSteward(pSession))
		{
			return AccessPermission.getReadWrite();
		}
		if (pRecord == null || !pRecord.isTableOccurrence())
		{
			return AccessPermission.getReadOnly();
		}
		return IngestionAccess.isOwn(pRecord, pSession) ? AccessPermission.getReadOnly() : AccessPermission.getHidden();
	};

	/** Records and values proposed: visible to whoever sees their document. */
	private static final AccessRule OWN_DRAFTS = (pRecord, pSession, pNode) -> {
		if (IngestionAccess.isSteward(pSession))
		{
			return AccessPermission.getReadWrite();
		}
		if (pRecord == null || !pRecord.isTableOccurrence())
		{
			return AccessPermission.getReadOnly();
		}
		final Adaptation document = IngestionAccess.documentOf(pRecord);
		return document != null && IngestionAccess.isOwn(document, pSession) ? AccessPermission.getReadOnly() : AccessPermission.getHidden();
	};

	/** AI calls: an audit trail. Nobody changes it by hand; whoever may see the document sees its calls. */
	private static final AccessRule AI_CALLS = (pRecord, pSession, pNode) -> {
		if (IngestionAccess.isSteward(pSession) || pRecord == null || !pRecord.isTableOccurrence())
		{
			return AccessPermission.getReadOnly(UserMessage.createInfo("AI calls are written by the module only."));
		}
		final Object id = pRecord.get(IngestionPaths.field("document"));
		final Adaptation document = id instanceof Integer ? Records.byId(pRecord.getContainer(), IngestionPaths.DOCUMENT, ((Integer) id).intValue()) : null;
		return document != null && IngestionAccess.isOwn(document, pSession) ? AccessPermission.getReadOnly() : AccessPermission.getHidden();
	};

	@Override
	public void defineExtensions(final SchemaExtensionsContext pContext)
	{
		pContext.setAccessRuleOnNodeAndAllDescendants(IngestionPaths.SETTINGS, false, IngestionAccess.ADMIN_EDITS);
		pContext.setAccessRuleOnOccurrence(IngestionPaths.DOCUMENT_TYPE, IngestionAccess.ADMIN_EDITS);
		pContext.setAccessRuleOnOccurrence(IngestionPaths.TYPE_FIELD, IngestionAccess.ADMIN_EDITS);
		pContext.setAccessRuleOnOccurrence(IngestionPaths.DOCUMENT, IngestionAccess.OWN_DOCUMENTS);
		pContext.setAccessRuleOnOccurrence(IngestionPaths.DRAFT, IngestionAccess.OWN_DRAFTS);
		pContext.setAccessRuleOnOccurrence(IngestionPaths.DRAFT_VALUE, IngestionAccess.OWN_DRAFTS);
		pContext.setAccessRuleOnOccurrence(IngestionPaths.TEST_DOCUMENT, IngestionAccess.STEWARD_EDITS);
		pContext.setAccessRuleOnOccurrence(IngestionPaths.ACCURACY_RUN, IngestionAccess.STEWARD_EDITS);
		pContext.setAccessRuleOnOccurrence(IngestionPaths.ACCURACY_RESULT, IngestionAccess.STEWARD_EDITS);
		pContext.setAccessRuleOnOccurrence(IngestionPaths.AI_CALL, IngestionAccess.AI_CALLS);
	}

	static boolean isAdministrator(final Session pSession)
	{
		return pSession == null || pSession.isUserInRole(Role.ADMINISTRATOR);
	}

	/** Administrators and the steward roles. A null session is the platform itself. */
	public static boolean isSteward(final Session pSession)
	{
		if (IngestionAccess.isAdministrator(pSession))
		{
			return true;
		}
		for (final String role : IngestionAccess.stewardRoles())
		{
			if (pSession.isUserInRole(Role.forSpecificRole(role)))
			{
				return true;
			}
		}
		return false;
	}

	/** Stewards always; other users only when the setting "Business users may upload" is on. */
	public static boolean mayUpload(final Session pSession, final Adaptation pDataset)
	{
		if (IngestionAccess.isSteward(pSession))
		{
			return true;
		}
		try
		{
			return pDataset != null && Boolean.TRUE.equals(pDataset.get(IngestionPaths.setting("businessUsersUpload")));
		}
		catch (final RuntimeException ex)
		{
			return false;
		}
	}

	/** Whether the person may open a document: a steward, or the person who uploaded it. */
	public static boolean maySee(final Session pSession, final Adaptation pDocument)
	{
		return IngestionAccess.isSteward(pSession) || pDocument != null && IngestionAccess.isOwn(pDocument, pSession);
	}

	static List<String> stewardRoles()
	{
		final List<String> roles = new ArrayList<>();
		for (final String r : System.getProperty("ebx.multimodalingestion.stewards", "Steward").split(","))
		{
			if (!r.trim().isEmpty())
			{
				roles.add(r.trim());
			}
		}
		return roles;
	}

	static String userId(final Session pSession)
	{
		return pSession == null || pSession.getUserReference() == null ? "" : pSession.getUserReference().getUserId();
	}

	private static boolean isOwn(final Adaptation pDocument, final Session pSession)
	{
		final String by = pDocument.getString(IngestionPaths.field("uploadedBy"));
		return by != null && by.equals(IngestionAccess.userId(pSession));
	}

	/** The document of a draft or of a draft value. */
	private static Adaptation documentOf(final Adaptation pRecord)
	{
		try
		{
			final Path table = pRecord.getContainerTable().getTablePath();
			Adaptation draft = pRecord;
			if (IngestionPaths.DRAFT_VALUE.equals(table))
			{
				draft = Records.follow(pRecord, "draft", IngestionPaths.DRAFT);
			}
			return draft == null ? null : Records.follow(draft, "document", IngestionPaths.DOCUMENT);
		}
		catch (final RuntimeException ex)
		{
			return null;
		}
	}
}
