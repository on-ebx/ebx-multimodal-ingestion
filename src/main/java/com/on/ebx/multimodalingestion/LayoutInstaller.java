package com.on.ebx.multimodalingestion;

import java.io.InputStream;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.RequestResult;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.PathAccessException;
import com.orchestranetworks.schema.SchemaLocation;
import com.orchestranetworks.service.LoggingCategory;
import com.orchestranetworks.service.Procedure;
import com.orchestranetworks.service.ProcedureContext;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;

/**
 * Installs the module's record forms and its explorer in the Layout Designer (dataspace and dataset {@code LayoutDesigner},
 * tables {@code /root/FormLayout} and {@code /root/ExplorerLayout}), read from {@code com/on/ebx/multimodalingestion/layouts/}.
 * <p>
 * A row is created when the table has none. A row this module wrote (label ending with {@code (ebx-multimodal-ingestion rN)}) is
 * replaced when the packaged revision is newer. A row changed in the Designer under another label is never touched. Without
 * the Layout Designer nothing is written: the forms fall back to the default EBX form and the perspective opens the Inbox.
 * The Layout Designer module itself is never changed: these are data rows in its configuration tables.
 */
final class LayoutInstaller
{
	static final String DATASPACE = "LayoutDesigner";
	static final String DATASET = "LayoutDesigner";
	static final Path FORM_LAYOUT = Path.parse("/root/FormLayout");
	static final Path EXPLORER_LAYOUT = Path.parse("/root/ExplorerLayout");
	private static final String TAG = "ebx-multimodal-ingestion";
	private static final Pattern OURS = Pattern.compile("\\(" + LayoutInstaller.TAG + " r(\\d+)\\)$");

	static final String[][] LAYOUTS = { { "MultimodalIngestion", "Document" }, { "MultimodalIngestion", "Draft" },
		{ "MultimodalIngestion", "DraftValue" }, { "MultimodalIngestion", "DocumentType" }, { "MultimodalIngestion", "DocumentTypeField" },
		{ "MultimodalIngestion", "TestDocument" }, { "MultimodalIngestion", "AccuracyRun" }, { "MultimodalIngestion", "AccuracyResult" },
		{ "MultimodalIngestionDemo", "Supplier" }, { "MultimodalIngestionDemo", "Contract" }, { "MultimodalIngestionDemo", "Quote" },
		{ "MultimodalIngestionDemo", "QuoteLine" } };

	/** The landing explorer: model, table, resource. */
	static final String[] EXPLORER = { "MultimodalIngestion", "/root/Document", "MultimodalIngestion.Document.explorer.json" };

	private LayoutInstaller()
	{
	}

	private static Adaptation designer(final Repository pRepository)
	{
		final AdaptationHome home = pRepository.lookupHome(HomeKey.forBranchName(LayoutInstaller.DATASPACE));
		return home == null ? null : home.findAdaptationOrNull(AdaptationName.forName(LayoutInstaller.DATASET));
	}

	static void install(final Repository pRepository, final Session pSession, final String pModuleName, final LoggingCategory pLog)
	{
		final Adaptation designer = LayoutInstaller.designer(pRepository);
		if (designer == null)
		{
			pLog.info("[multimodal-ingestion] Layout Designer not installed: the record forms use the default EBX layout");
			return;
		}
		final int[] counts = new int[3]; // created, updated, kept
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, designer.getHome()).execute(new Procedure()
		{
			@Override
			public void execute(final ProcedureContext pContext) throws Exception
			{
				pContext.setAllPrivileges(true);
				final AdaptationTable table = designer.getTable(LayoutInstaller.FORM_LAYOUT);
				for (final String[] l : LayoutInstaller.LAYOUTS)
				{
					final ObjectNode layout = LayoutInstaller.read(l[0] + "." + l[1] + ".json");
					if (layout == null)
					{
						continue;
					}
					final int revision = layout.path("x-revision").asInt(1);
					layout.remove("x-revision");
					final String urn = LayoutInstaller.urn(l[0], pModuleName);
					layout.put("model", urn);
					final String tablePath = "/root/" + l[1];
					final String label = layout.path("name").asText(l[1]) + " (" + LayoutInstaller.TAG + " r" + revision + ")";
					final Adaptation existing = LayoutInstaller.first(table, urn, tablePath);
					if (existing == null)
					{
						final ValueContextForUpdate v = pContext.getContextForNewOccurrence(table);
						LayoutInstaller.fill(v, urn, tablePath, layout, label, 1);
						pContext.doCreateOccurrence(v, table);
						counts[0]++;
						continue;
					}
					final String current = existing.getString(Path.parse("./label"));
					final Matcher m = LayoutInstaller.OURS.matcher(current == null ? "" : current);
					if (m.find() && Integer.parseInt(m.group(1)) < revision)
					{
						final ValueContextForUpdate v = pContext.getContext(existing.getAdaptationName());
						LayoutInstaller.fill(v, urn, tablePath, layout, label, LayoutInstaller.nextVersion(existing));
						pContext.doModifyContent(existing, v);
						counts[1]++;
					}
					else
					{
						counts[2]++;
					}
				}
			}
		});
		if (result.hasFailed())
		{
			pLog.error("[multimodal-ingestion] layouts not installed: " + result.getExceptionFullMessage(Locale.ENGLISH));
			return;
		}
		pLog.info("[multimodal-ingestion] Layout Designer forms: " + counts[0] + " created, " + counts[1] + " updated, " + counts[2] + " kept");
	}

	/**
	 * Installs or upgrades the documents explorer and returns its id, or null when the Layout Designer (or its explorers) is not
	 * installed.
	 */
	static Integer installExplorer(final Repository pRepository, final Session pSession, final String pModuleName, final LoggingCategory pLog)
	{
		final Adaptation designer = LayoutInstaller.designer(pRepository);
		if (designer == null || designer.getSchemaNode().getNode(LayoutInstaller.EXPLORER_LAYOUT) == null)
		{
			return null;
		}
		final ObjectNode explorer;
		try
		{
			explorer = LayoutInstaller.read(LayoutInstaller.EXPLORER[2]);
		}
		catch (final Exception ex)
		{
			pLog.error("[multimodal-ingestion] explorer definition unreadable: " + ex);
			return null;
		}
		if (explorer == null)
		{
			return null;
		}
		final int revision = explorer.path("x-revision").asInt(1);
		final String name = explorer.path("x-label").asText("Documents");
		explorer.remove("x-revision");
		explorer.remove("x-label");
		final String urn = LayoutInstaller.urn(LayoutInstaller.EXPLORER[0], pModuleName);
		final String tablePath = LayoutInstaller.EXPLORER[1];
		final String label = name + " (" + LayoutInstaller.TAG + " r" + revision + ")";
		final Integer[] id = { null };
		final String[] what = { "kept" };
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, designer.getHome()).execute(new Procedure()
		{
			@Override
			public void execute(final ProcedureContext pContext) throws Exception
			{
				pContext.setAllPrivileges(true);
				final AdaptationTable table = designer.getTable(LayoutInstaller.EXPLORER_LAYOUT);
				Adaptation ours = null;
				Adaptation renamed = null;
				final RequestResult rows = table.createRequestResult(LayoutInstaller.predicate(urn, tablePath));
				try
				{
					for (Adaptation r; (r = rows.nextAdaptation()) != null;)
					{
						final String l = r.getString(Path.parse("./label"));
						if (l != null && LayoutInstaller.OURS.matcher(l).find())
						{
							ours = r;
						}
						else if (renamed == null)
						{
							renamed = r;
						}
					}
				}
				finally
				{
					rows.close();
				}
				if (ours == null && renamed != null)
				{
					id[0] = (Integer) renamed.get(Path.parse("./id"));
					return;
				}
				if (ours == null)
				{
					final ValueContextForUpdate v = pContext.getContextForNewOccurrence(table);
					LayoutInstaller.fill(v, urn, tablePath, explorer, label, 1);
					id[0] = (Integer) pContext.doCreateOccurrence(v, table).get(Path.parse("./id"));
					what[0] = "created";
					return;
				}
				id[0] = (Integer) ours.get(Path.parse("./id"));
				final Matcher m = LayoutInstaller.OURS.matcher(ours.getString(Path.parse("./label")));
				if (m.find() && Integer.parseInt(m.group(1)) < revision)
				{
					final ValueContextForUpdate v = pContext.getContext(ours.getAdaptationName());
					LayoutInstaller.fill(v, urn, tablePath, explorer, label, LayoutInstaller.nextVersion(ours));
					pContext.doModifyContent(ours, v);
					what[0] = "updated";
				}
			}
		});
		if (result.hasFailed())
		{
			pLog.error("[multimodal-ingestion] explorer not installed: " + result.getExceptionFullMessage(Locale.ENGLISH));
			return null;
		}
		pLog.info("[multimodal-ingestion] documents explorer " + what[0] + " (id " + id[0] + ")");
		return id[0];
	}

	private static String urn(final String pModel, final String pModuleName)
	{
		return SchemaLocation.forPathInModule("/WEB-INF/ebx/schemas/" + pModel + ".xsd", pModuleName).format();
	}

	private static String predicate(final String pUrn, final String pTable)
	{
		return "./model='" + pUrn.replace("'", "''") + "' and ./table='" + pTable + "'";
	}

	private static Adaptation first(final AdaptationTable pTable, final String pUrn, final String pTablePath)
	{
		final RequestResult rows = pTable.createRequestResult(LayoutInstaller.predicate(pUrn, pTablePath));
		try
		{
			return rows.nextAdaptation();
		}
		finally
		{
			rows.close();
		}
	}

	private static int nextVersion(final Adaptation pRow)
	{
		final Object version = pRow.get(Path.parse("./version"));
		return version instanceof Number ? ((Number) version).intValue() + 1 : 1;
	}

	private static void fill(final ValueContextForUpdate pValues, final String pUrn, final String pTable, final ObjectNode pLayout, final String pLabel,
		final int pVersion)
	{
		pValues.setValue(pUrn, Path.parse("./model"));
		pValues.setValue(pTable, Path.parse("./table"));
		pValues.setValue(Boolean.TRUE, Path.parse("./active"));
		pValues.setValue(pLayout.toString(), Path.parse("./layout"));
		pValues.setValue(Integer.valueOf(pVersion), Path.parse("./version"));
		pValues.setValue(pLabel, Path.parse("./label"));
		try
		{
			pValues.setValue(LayoutInstaller.TAG, Path.parse("./updatedBy"));
			pValues.setValue(new Date(), Path.parse("./updatedOn"));
		}
		catch (final PathAccessException | ClassCastException ex)
		{
			// older Designer models: no audit fields
		}
	}

	static ObjectNode read(final String pName) throws Exception
	{
		try (InputStream in = LayoutInstaller.class.getResourceAsStream("/com/on/ebx/multimodalingestion/layouts/" + pName))
		{
			return in == null ? null : (ObjectNode) Extraction.MAPPER.readTree(in);
		}
	}
}
