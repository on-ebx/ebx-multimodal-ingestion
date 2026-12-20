package com.on.ebx.multimodalingestion;

import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.RequestResult;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.LoggingCategory;
import com.orchestranetworks.service.Procedure;
import com.orchestranetworks.service.ProcedureContext;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;

/**
 * Lets the profiles of the Multimodal Ingestion perspective open its dataspace, so that the perspective is not
 * empty for them. EBX keeps dataspace permissions in its technical dataset {@code ebx-dataSpaces}
 * ({@code /repository/permissions}, the table behind Dataspace › Actions › Permissions); a row is added for each profile
 * that has none, and an existing row is never changed (an administrator's choice stands).
 *
 * <p>The rows allow working in the dataspace but not creating, merging, closing or importing dataspaces; only stewards may
 * export. Who may change what inside is decided by {@link IngestionAccess}. {@code -Debx.multimodalingestion.grantDataspace=false} turns this off.
 */
final class DataspaceAccess
{
	private static final HomeKey TECHNICAL_HOME = HomeKey.forBranchName("ebx-dataSpaces");
	private static final AdaptationName TECHNICAL_DATASET = AdaptationName.forName("ebx-dataSpaces");
	private static final Path PERMISSIONS = Path.parse("/repository/permissions");
	private static final String[] RESTRICTED = { "childBranchCreation", "childVersionCreation", "initiateMergeBranch", "importBranch", "closeBranch",
		"closeVersion", "rootInstanceCreation" };

	private DataspaceAccess()
	{
	}

	static void grant(final Repository pRepository, final Session pSession, final LoggingCategory pLog)
	{
		if ("false".equalsIgnoreCase(System.getProperty("ebx.multimodalingestion.grantDataspace", "true").trim()))
		{
			return;
		}
		final JsonNode profiles;
		try (java.io.InputStream in = PerspectiveInstaller.class.getResourceAsStream(PerspectiveInstaller.RESOURCE))
		{
			profiles = Extraction.MAPPER.readTree(in).path("allowedProfiles");
		}
		catch (final Exception ex)
		{
			pLog.warn("[multimodal-ingestion] dataspace access not granted: " + ex);
			return;
		}
		final AdaptationHome home = pRepository.lookupHome(DataspaceAccess.TECHNICAL_HOME);
		final Adaptation dataset = home == null ? null : home.findAdaptationOrNull(DataspaceAccess.TECHNICAL_DATASET);
		if (dataset == null || dataset.getSchemaNode().getNode(DataspaceAccess.PERMISSIONS) == null)
		{
			pLog.warn("[multimodal-ingestion] dataspace access not granted: EBX's dataspace permissions table was not found");
			return;
		}
		final String homeKey = "B" + IngestionPaths.DATASPACE;
		final AdaptationTable table = dataset.getTable(DataspaceAccess.PERMISSIONS);
		final java.util.List<String> added = new java.util.ArrayList<>();
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, home).execute(new Procedure()
		{
			@Override
			public void execute(final ProcedureContext pContext) throws Exception
			{
				pContext.setAllPrivileges(true);
				for (final JsonNode p : profiles)
				{
					final String profile = p.asText();
					if (profile.isEmpty() || "Badministrator".equals(profile) || DataspaceAccess.hasRow(table, homeKey, profile))
					{
						continue;
					}
					final ValueContextForUpdate row = pContext.getContextForNewOccurrence(table);
					row.setValue(homeKey, Path.parse("./homeKey"));
					row.setValue(profile, Path.parse("./profile"));
					row.setValue(Boolean.FALSE, Path.parse("./isRestrictionPolicy"));
					row.setValue("W", Path.parse("./branchAccess"));
					for (final String r : DataspaceAccess.RESTRICTED)
					{
						row.setValue("D", Path.parse("./" + r));
					}
					final boolean editor = profile.startsWith("R") && IngestionAccess.stewardRoles().contains(profile.substring(1));
					row.setValue(editor ? "E" : "D", Path.parse("./exportBranch"));
					pContext.doCreateOccurrence(row, table);
					added.add(profile.substring(1));
				}
			}
		});
		if (result.hasFailed())
		{
			pLog.warn("[multimodal-ingestion] dataspace access not granted: " + result.getExceptionFullMessage(Locale.ENGLISH)
				+ " — set it in Dataspace Multimodal Ingestion › Actions › Permissions");
		}
		else if (!added.isEmpty())
		{
			pLog.info("[multimodal-ingestion] Multimodal Ingestion dataspace opened to " + added);
		}
		DatasetAccess.grant(pRepository, pSession, profiles, pLog);
	}

	private static boolean hasRow(final AdaptationTable pTable, final String pHome, final String pProfile)
	{
		final RequestResult r = pTable.createRequestResult("./homeKey='" + pHome + "' and ./profile='" + pProfile.replace("'", "''") + "'");
		try
		{
			return r.nextAdaptation() != null;
		}
		finally
		{
			r.close();
		}
	}
}
