package com.on.ebx.multimodalingestion;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationReference;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.SchemaNode;
import com.orchestranetworks.service.LoggingCategory;
import com.orchestranetworks.service.Procedure;
import com.orchestranetworks.service.ProcedureContext;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;

/**
 * Installs the "Multimodal Ingestion" user perspective ({@code MultimodalIngestion.perspective.json}) at startup when no perspective with
 * that key exists. An existing perspective is never modified: an administrator may rearrange its menu. The menu opens the
 * module's home page first.
 *
 * <p>A perspective is a child dataset of the {@code ebx-manager} root dataset, created with
 * {@link ProcedureContext#doCreateChild}; its repeatable groups (labels per locale, service parameters) are lists of
 * occurrences built with {@link SchemaNode#createNewOccurrence()}. The profiles that may select it are the administrator
 * and the roles of the definition; what each user can then read or change follows EBX permissions.
 *
 * <p>{@code -Debx.multimodalingestion.perspective=false} turns the installation off.
 */
final class PerspectiveInstaller
{
	static final String RESOURCE = "MultimodalIngestion.perspective.json";
	/** The perspective's key (as in the definition). */
	static final String KEY = IngestionPaths.PERSPECTIVE;

	private static final HomeKey EBX_MANAGER_HOME = HomeKey.forBranchName("ebx-manager");
	private static final AdaptationName EBX_MANAGER_ROOT = AdaptationName.forName("ebx-manager");
	private static final Path MENU_ITEM_TABLE = Path.parse("/domain/menuItem");
	private static final Path ACTIVATED = Path.parse("/domain/properties/activated");
	private static final Path DEFAULT_SELECTION = Path.parse("/domain/properties/defaultSelection");
	private static final Path ALLOWED_PROFILES = Path.parse("/domain/properties/allowedProfiles");
	private static final Path ATLAS_ICON = Path.parse("/domain/customCSS/customCSS_atlasIconUrl");
	private static final Path MI_ID = Path.parse("id");

	private PerspectiveInstaller()
	{
	}

	static void install(final Repository pRepository, final Session pSession, final Integer pExplorerId, final LoggingCategory pLog)
	{
		if ("false".equalsIgnoreCase(System.getProperty("ebx.multimodalingestion.perspective", "true").trim()))
		{
			pLog.info("[multimodal-ingestion] perspective installation turned off (ebx.multimodalingestion.perspective=false)");
			return;
		}
		final JsonNode definition;
		try (InputStream in = PerspectiveInstaller.class.getResourceAsStream(PerspectiveInstaller.RESOURCE))
		{
			definition = in == null ? null : Extraction.MAPPER.readTree(in);
		}
		catch (final java.io.IOException ex)
		{
			pLog.error("[multimodal-ingestion] perspective definition unreadable: " + ex);
			return;
		}
		if (definition == null)
		{
			pLog.error("[multimodal-ingestion] " + PerspectiveInstaller.RESOURCE + " is missing from the module's classes");
			return;
		}
		final String key = definition.path("key").asText();
		final AdaptationHome home = pRepository.lookupHome(PerspectiveInstaller.EBX_MANAGER_HOME);
		final Adaptation parent = home == null ? null : home.findAdaptationOrNull(PerspectiveInstaller.EBX_MANAGER_ROOT);
		if (parent == null)
		{
			pLog.warn("[multimodal-ingestion] perspective " + key + " not installed: the ebx-manager dataset is not available");
			return;
		}
		final Adaptation existing = home.findAdaptationOrNull(AdaptationName.forName(key));
		if (existing != null)
		{
			return;
		}
		final int[] count = { 0 };
		final String[] defaultId = { null };
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, home).execute(new Procedure()
		{
			@Override
			public void execute(final ProcedureContext pContext) throws Exception
			{
				pContext.setAllPrivileges(true);
				// parent first, then the new child (the reverse order reports the child as a missing parent)
				final Adaptation child = pContext.doCreateChild(parent.getAdaptationName(), AdaptationReference.forPersistentName(key), Profile.ADMINISTRATOR);
				pContext.setInstanceLabel(child, UserMessage.createInfo(definition.path("labelEn").asText(key)));
				final AdaptationTable menu = child.getTable(PerspectiveInstaller.MENU_ITEM_TABLE);
				count[0] = PerspectiveInstaller.createNodes(pContext, menu, definition.path("items"), null, defaultId, pExplorerId);
				final ValueContextForUpdate properties = pContext.getContext(child.getAdaptationName());
				properties.setValue(Boolean.valueOf(definition.path("activated").asBoolean(true)), PerspectiveInstaller.ACTIVATED);
				if (defaultId[0] != null)
				{
					properties.setValue(defaultId[0], PerspectiveInstaller.DEFAULT_SELECTION);
				}
				pContext.doModifyContent(child, properties);
			}
		});
		if (result.hasFailed())
		{
			pLog.error("[multimodal-ingestion] perspective " + key + " not installed: " + result.getExceptionFullMessage(Locale.ENGLISH));
			return;
		}
		pLog.info("[multimodal-ingestion] perspective " + key + " installed (" + count[0] + " menu items)");
		PerspectiveInstaller.setProfiles(home, pSession, key, definition, pLog);
		PerspectiveInstaller.setValue(home, pSession, key, PerspectiveInstaller.ATLAS_ICON,
			definition.hasNonNull("atlasIcon") ? java.net.URI.create(definition.get("atlasIcon").asText()) : null, "Atlas icon",
			pLog);
	}

	/** Who may select the perspective: tried as profile codes, then as Profile objects (the field's Java type is not documented). */
	private static void setProfiles(final AdaptationHome pHome, final Session pSession, final String pKey, final JsonNode pDefinition,
		final LoggingCategory pLog)
	{
		final List<Object> codes = new ArrayList<>();
		final List<Object> profiles = new ArrayList<>();
		for (final JsonNode p : pDefinition.path("allowedProfiles"))
		{
			codes.add(p.asText());
			try
			{
				profiles.add(Profile.parse(p.asText()));
			}
			catch (final IllegalArgumentException ex)
			{
				pLog.warn("[multimodal-ingestion] perspective " + pKey + ": profile " + p.asText() + " unknown, left out");
			}
		}
		if (codes.isEmpty())
		{
			return;
		}
		if (!PerspectiveInstaller.setValue(pHome, pSession, pKey, PerspectiveInstaller.ALLOWED_PROFILES, codes, null, null))
		{
			PerspectiveInstaller.setValue(pHome, pSession, pKey, PerspectiveInstaller.ALLOWED_PROFILES, profiles, "profiles", pLog);
		}
		else
		{
			pLog.info("[multimodal-ingestion] perspective " + pKey + " open to " + codes);
		}
	}

	private static boolean setValue(final AdaptationHome pHome, final Session pSession, final String pKey, final Path pPath, final Object pValue,
		final String pWhat, final LoggingCategory pLog)
	{
		if (pValue == null)
		{
			return true;
		}
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, pHome).execute(new Procedure()
		{
			@Override
			public void execute(final ProcedureContext pContext) throws Exception
			{
				pContext.setAllPrivileges(true);
				final Adaptation p = pHome.findAdaptationOrNull(AdaptationName.forName(pKey));
				final ValueContextForUpdate v = pContext.getContext(p.getAdaptationName());
				v.setValue(pValue, pPath);
				pContext.doModifyContent(p, v);
			}
		});
		if (result.hasFailed() && pLog != null)
		{
			pLog.warn("[multimodal-ingestion] perspective " + pKey + ": " + pWhat + " not set (" + result.getExceptionFullMessage(Locale.ENGLISH)
				+ "); set it in Administration");
		}
		return !result.hasFailed();
	}

	/**
	 * Adds an item of the packaged menu (found by its service) to a perspective installed before that item existed, at the
	 * end of its last section, once; an item that is there (wherever an administrator moved it) is left alone, and nothing
	 * else of the perspective is read or written.
	 */
	private static void ensureItem(final AdaptationHome pHome, final Adaptation pPerspective, final Session pSession, final JsonNode pDefinition,
		final String pServiceKey, final LoggingCategory pLog)
	{
		final String key = pDefinition.path("key").asText();
		JsonNode item = null;
		for (final JsonNode section : pDefinition.path("items"))
		{
			for (final JsonNode child : section.path("children"))
			{
				if (pServiceKey.equals(child.path("serviceKey").asText()))
				{
					item = child;
				}
			}
		}
		final AdaptationTable menu = pPerspective.getTable(PerspectiveInstaller.MENU_ITEM_TABLE);
		String lastSection = null;
		int lastSectionOrder = Integer.MIN_VALUE;
		final java.util.Map<String, Integer> maxOrder = new java.util.HashMap<>();
		final com.onwbp.adaptation.RequestResult rows = menu.createRequestResult(null);
		try
		{
			for (Adaptation row; (row = rows.nextAdaptation()) != null;)
			{
				if (pServiceKey.equals(row.getString(Path.parse("action/serviceKey"))))
				{
					return;
				}
				final Object order = row.get(Path.parse("order"));
				final int o = order instanceof Number ? ((Number) order).intValue() : 0;
				final String parent = row.getString(Path.parse("parent"));
				if ("section".equals(row.getString(Path.parse("type"))) && (parent == null || parent.isEmpty()) && o >= lastSectionOrder)
				{
					lastSectionOrder = o;
					lastSection = String.valueOf(row.get(PerspectiveInstaller.MI_ID));
				}
				if (parent != null)
				{
					maxOrder.merge(parent, Integer.valueOf(o), (a, b) -> Integer.valueOf(Math.max(a.intValue(), b.intValue())));
				}
			}
		}
		finally
		{
			rows.close();
		}
		if (item == null || lastSection == null)
		{
			return;
		}
		final JsonNode toAdd = item;
		final String section = lastSection;
		final int order = maxOrder.getOrDefault(section, Integer.valueOf(0)).intValue() + 1000;
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, pHome).execute(new Procedure()
		{
			@Override
			public void execute(final ProcedureContext pContext) throws Exception
			{
				pContext.setAllPrivileges(true);
				PerspectiveInstaller.createNode(pContext, menu, toAdd, section, order, null);
			}
		});
		pLog.info("[multimodal-ingestion] perspective " + key + (result.hasFailed() ? ": entry " + pServiceKey + " not added: "
			+ result.getExceptionFullMessage(Locale.ENGLISH) : ": entry " + pServiceKey + " added at the end of its last section; nothing else changed"));
	}

	private static int createNodes(final ProcedureContext pContext, final AdaptationTable pMenu, final JsonNode pNodes, final String pParentId,
		final String[] pDefaultId, final Integer pExplorerId) throws Exception
	{
		int count = 0;
		int order = 1000;
		for (final JsonNode node : pNodes)
		{
			if (node.has("explorer") && pExplorerId == null)
			{
				continue; // Layout Designer not installed: no explorer entry
			}
			final int id = PerspectiveInstaller.createNode(pContext, pMenu, node, pParentId, order, pExplorerId);
			if (node.path("default").asBoolean(false) || pExplorerId == null && node.path("defaultWithoutExplorer").asBoolean(false))
			{
				pDefaultId[0] = String.valueOf(id);
			}
			count += 1 + PerspectiveInstaller.createNodes(pContext, pMenu, node.path("children"), String.valueOf(id), pDefaultId, pExplorerId);
			order += 1000;
		}
		return count;
	}

	private static int createNode(final ProcedureContext pContext, final AdaptationTable pMenu, final JsonNode pNode, final String pParentId,
		final int pOrder, final Integer pExplorerId) throws Exception
	{
		final String type = pNode.path("type").asText();
		final ValueContextForUpdate row = pContext.getContextForNewOccurrence(pMenu);
		row.setValue(type, Path.parse("type"));
		if (pParentId != null)
		{
			row.setValue(pParentId, Path.parse("parent"));
		}
		row.setValue(Integer.valueOf(pOrder), Path.parse("order"));
		row.setValue(Boolean.FALSE, Path.parse("hasTopSeparator"));
		final String iconUrl = PerspectiveInstaller.text(pNode, "iconUrl");
		if (iconUrl != null)
		{
			row.setValue("url", Path.parse("icon/type"));
			row.setValue(iconUrl, Path.parse("icon/reference"));
		}
		final String labelEn = PerspectiveInstaller.text(pNode, "labelEn");
		if (labelEn != null)
		{
			final SchemaNode docs = row.getNode(Path.parse("label/localizedDocumentations"));
			final List<Object> list = new ArrayList<>();
			list.add(PerspectiveInstaller.occurrence(docs, docs.getNode(Path.parse("locale")), Locale.forLanguageTag("en-US"), docs.getNode(Path.parse("label")),
				labelEn));
			final String labelFr = PerspectiveInstaller.text(pNode, "labelFr");
			list.add(PerspectiveInstaller.occurrence(docs, docs.getNode(Path.parse("locale")), Locale.forLanguageTag("fr-FR"), docs.getNode(Path.parse("label")),
				labelFr == null ? labelEn : labelFr));
			row.setValue(list, Path.parse("label/localizedDocumentations"));
		}
		if ("action".equals(type))
		{
			row.setValue("S", Path.parse("action/type"));
			final SchemaNode params = row.getNode(Path.parse("action/serviceParameters"));
			final SchemaNode name = params.getNode(Path.parse("name"));
			final SchemaNode value = params.getNode(Path.parse("value"));
			final List<Object> list = new ArrayList<>();
			final String serviceKey = PerspectiveInstaller.text(pNode, "serviceKey");
			if (serviceKey != null)
			{
				row.setValue(serviceKey, Path.parse("action/serviceKey"));
				for (final JsonNode p : pNode.path("parameters"))
				{
					list.add(PerspectiveInstaller.occurrence(params, name, p.path("name").asText(), value, PerspectiveInstaller.resolve(PerspectiveInstaller.text(p, "value"))));
				}
				if (pNode.has("explorer"))
				{
					list.add(PerspectiveInstaller.occurrence(params, name, "ldxExplorer", value, String.valueOf(pExplorerId)));
				}
			}
			else
			{
				// table shorthand: "Access data", labelled by the table itself
				row.setValue("ebx-root-1.0@default", Path.parse("action/serviceKey"));
				list.add(PerspectiveInstaller.occurrence(params, name, "service", value, "@default"));
				list.add(PerspectiveInstaller.occurrence(params, name, "branch", value, PerspectiveInstaller.resolve(PerspectiveInstaller.text(pNode, "dataspace"))));
				list.add(PerspectiveInstaller.occurrence(params, name, "instance", value, PerspectiveInstaller.text(pNode, "dataset")));
				list.add(PerspectiveInstaller.occurrence(params, name, "xpath", value, PerspectiveInstaller.text(pNode, "xpath")));
			}
			row.setValue(list, Path.parse("action/serviceParameters"));
		}
		final Adaptation created = pContext.doCreateOccurrence(row, pMenu);
		return ((Number) created.get(PerspectiveInstaller.MI_ID)).intValue();
	}

	private static String resolve(final String pValue)
	{
		return pValue == null ? null : pValue.replace("${dataspace}", IngestionPaths.DATASPACE);
	}

	private static Object occurrence(final SchemaNode pGroup, final SchemaNode pFirst, final Object pFirstValue, final SchemaNode pSecond,
		final Object pSecondValue)
	{
		final Object occurrence = pGroup.createNewOccurrence();
		pFirst.executeWrite(pFirstValue, occurrence);
		if (pSecondValue != null)
		{
			pSecond.executeWrite(pSecondValue, occurrence);
		}
		return occurrence;
	}

	private static String text(final JsonNode pNode, final String pField)
	{
		final JsonNode v = pNode.get(pField);
		return v == null || v.isNull() || v.asText().trim().isEmpty() ? null : v.asText();
	}
}
