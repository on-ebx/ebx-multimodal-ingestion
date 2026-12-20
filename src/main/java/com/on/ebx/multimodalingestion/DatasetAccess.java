package com.on.ebx.multimodalingestion;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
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
 * Lets the perspective's profiles open the module's dataset. On ON EBX a profile with no rule on a dataset cannot
 * open it, even with access to its dataspace, so a rule is added (the one shown in Dataset › Actions › Permissions) for
 * each profile that has none; an existing rule is never changed.
 *
 * <p>Administrators and stewards ({@link IngestionAccess#stewardRoles()}) read-write; others read-only, no creation or
 * deletion: uploads, readings and decisions are written by the module itself, and {@link IngestionAccess} hides other
 * people's documents.
 *
 * <p>Dataset rules have no public Java API: they are reached through {@code AdaptationBridge.getInstanceAccessRights},
 * the method EBX's own migration toolkit (MIMA) uses, called by reflection so that a future EBX without it only logs a
 * warning. Turned off with {@code -Debx.multimodalingestion.grantDataspace=false}, like the dataspace rows.
 */
final class DatasetAccess
{
	private static final Path RULES = Path.parse("/accessRights/accessRightsTable");
	private static final String[] INSTANCE_ACTIONS = { "createChild", "createDuplicate", "deleteInstance", "activateInstance" };
	private static final String[] TABLE_ACTIONS = { "createAllowed", "overwriteAllowed", "occultAllowed", "deleteAllowed" };

	private DatasetAccess()
	{
	}

	static void grant(final Repository pRepository, final Session pSession, final JsonNode pProfiles, final LoggingCategory pLog)
	{
		final AdaptationHome home = pRepository.lookupHome(HomeKey.forBranchName(IngestionPaths.DATASPACE));
		if (home == null)
		{
			return;
		}
		final Method bridge;
		try
		{
			bridge = Class.forName("com.onwbp.adaptation.AdaptationBridge").getMethod("getInstanceAccessRights", Adaptation.class);
		}
		catch (final Exception ex)
		{
			pLog.warn("[multimodal-ingestion] dataset permissions not set (this EBX has no AdaptationBridge.getInstanceAccessRights): set them in "
				+ "each dataset's Actions › Permissions");
			return;
		}
		DatasetAccess.grant(home, IngestionPaths.DATASET, false, bridge, pSession, pProfiles, pLog);
		DatasetAccess.grant(home, IngestionPaths.DEMO_DATASET, false, bridge, pSession, pProfiles, pLog);
	}

	private static void grant(final AdaptationHome pHome, final String pDataset, final boolean pEveryoneWrites, final Method pBridge,
		final Session pSession, final JsonNode pProfiles, final LoggingCategory pLog)
	{
		final Adaptation dataset = pHome.findAdaptationOrNull(AdaptationName.forName(pDataset));
		if (dataset == null)
		{
			return;
		}
		final Adaptation rights;
		try
		{
			final Object[] args = { DatasetAccess.asObject(dataset) };
			rights = Adaptation.class.cast(pBridge.invoke(null, args));
		}
		catch (final Exception ex)
		{
			pLog.warn("[multimodal-ingestion] dataset permissions of " + pDataset + " not set: " + ex);
			return;
		}
		if (rights == null || rights.getSchemaNode().getNode(DatasetAccess.RULES) == null)
		{
			pLog.warn("[multimodal-ingestion] dataset permissions of " + pDataset + " not set: permissions table not found");
			return;
		}
		final AdaptationTable table = rights.getTable(DatasetAccess.RULES);
		final List<String> added = new ArrayList<>();
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, rights.getHome()).execute(new Procedure()
		{
			@Override
			public void execute(final ProcedureContext pContext) throws Exception
			{
				pContext.setAllPrivileges(true);
				// Administrators get a rule too: on a dataset, EBX resolves the rules of the profiles a user has, and an
				// administrator who is also, say, a Business User would otherwise get that profile's read-only rule.
				final java.util.Set<String> profiles = new java.util.LinkedHashSet<>();
				profiles.add("Badministrator");
				for (final JsonNode p : pProfiles)
				{
					profiles.add(p.asText());
				}
				for (final String profile : profiles)
				{
					if (profile.isEmpty() || DatasetAccess.hasRule(table, profile))
					{
						continue;
					}
					final boolean writes = pEveryoneWrites || "Badministrator".equals(profile)
						|| profile.startsWith("R") && IngestionAccess.stewardRoles().contains(profile.substring(1));
					final ValueContextForUpdate row = pContext.getContextForNewOccurrence(table);
					row.setValue(profile, Path.parse("./profile"));
					row.setValue(Boolean.FALSE, Path.parse("./isRestrictionPolicy"));
					for (final String a : DatasetAccess.INSTANCE_ACTIONS)
					{
						row.setValue(Boolean.FALSE, Path.parse("./instanceActions/" + a));
					}
					row.setValue(Boolean.TRUE, Path.parse("./instanceActions/createPerspective"));
					for (final String a : DatasetAccess.TABLE_ACTIONS)
					{
						row.setValue(Boolean.valueOf(writes), Path.parse("./tableActions/tableDefaultActions/" + a));
					}
					row.setValue(writes ? "W" : "R", Path.parse("./valueAccess/valueAccessDefault"));
					pContext.doCreateOccurrence(row, table);
					added.add(profile.substring(1) + (writes ? " (read-write)" : " (read-only)"));
				}
			}
		});
		if (result.hasFailed())
		{
			pLog.warn("[multimodal-ingestion] dataset permissions of " + pDataset + " not set: " + result.getExceptionFullMessage(Locale.ENGLISH)
				+ " — set them in the dataset's Actions › Permissions");
		}
		else if (!added.isEmpty())
		{
			pLog.info("[multimodal-ingestion] dataset " + pDataset + " opened to " + added);
		}
	}

	private static Object asObject(final Object pValue)
	{
		return pValue;
	}

	private static boolean hasRule(final AdaptationTable pTable, final String pProfile)
	{
		final RequestResult r = pTable.createRequestResult("./profile='" + pProfile.replace("'", "''") + "'");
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
