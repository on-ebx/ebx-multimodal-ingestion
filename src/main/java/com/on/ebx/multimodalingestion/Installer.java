package com.on.ebx.multimodalingestion;

import java.util.Locale;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationReference;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.instance.HomeCreationSpec;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.SchemaLocation;
import com.orchestranetworks.service.LoggingCategory;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.Procedure;
import com.orchestranetworks.service.ProcedureContext;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;

/**
 * Sets the module up at each start, idempotently: the "Multimodal Ingestion" dataspace and dataset, the user perspective,
 * the permissions of its profiles, and the folder of stored documents. Nothing existing is changed: an administrator's
 * edits stand. A dataset of the same name built on another model stops the installation without writing anything.
 */
final class Installer
{
	private Installer()
	{
	}

	static synchronized void install(final Repository pRepository, final Session pSession, final String pModuleName, final LoggingCategory pLog)
	{
		try
		{
			Installer.reloadOwnModelIfNeeded(pRepository, pLog);
			final AdaptationHome home = Installer.ensureDataspace(pRepository, pSession, pLog);
			final Adaptation dataset = Installer.ensureDataset(home, pSession, pModuleName, pLog, IngestionPaths.DATASET, IngestionPaths.MODEL,
				IngestionPaths.DATASET_LABEL);
			if (dataset == null)
			{
				return;
			}
			Installer.ensureDataset(home, pSession, pModuleName, pLog, IngestionPaths.DEMO_DATASET, IngestionPaths.DEMO_MODEL, IngestionPaths.DEMO_DATASET_LABEL);
			Installer.label(home, pSession, pLog);
			Seeds.install(pRepository, pSession, pLog);
			LayoutInstaller.install(pRepository, pSession, pModuleName, pLog);
			final Integer explorer = LayoutInstaller.installExplorer(pRepository, pSession, pModuleName, pLog);
			PerspectiveInstaller.install(pRepository, pSession, explorer, pLog);
			DataspaceAccess.grant(pRepository, pSession, pLog);
			AccessCheck.forget();
			for (final String line : AccessCheck.missing(pRepository))
			{
				pLog.warn("[multimodal-ingestion] cannot open the module yet, add a permission rule (Actions › Permissions): " + line);
			}
			IngestionPaths.files().root().mkdirs();
			pLog.info("[multimodal-ingestion] ready: documents kept in " + IngestionPaths.files().root().getAbsolutePath());
		}
		catch (final Exception ex)
		{
			pLog.error("[multimodal-ingestion] installation failed", ex);
		}
	}

	/** In development mode, reloads the module's data model when its file changed (a new version deployed without restart). */
	private static void reloadOwnModelIfNeeded(final Repository pRepository, final LoggingCategory pLog)
	{
		if (IngestionPaths.dataset(pRepository) == null || !IngestionPaths.developmentMode())
		{
			return;
		}
		try
		{
			final java.util.List<?> reloaded = pRepository.refreshSchemas(false);
			if (!reloaded.isEmpty())
			{
				pLog.info("[multimodal-ingestion] data models reloaded: " + reloaded.size());
			}
		}
		catch (final RuntimeException ex)
		{
			pLog.warn("[multimodal-ingestion] data models not reloaded: " + ex);
		}
	}

	private static AdaptationHome ensureDataspace(final Repository pRepository, final Session pSession, final LoggingCategory pLog)
		throws OperationException
	{
		final HomeKey key = HomeKey.forBranchName(IngestionPaths.DATASPACE);
		AdaptationHome home = pRepository.lookupHome(key);
		if (home == null)
		{
			final HomeCreationSpec spec = new HomeCreationSpec();
			spec.setKey(key);
			spec.setParent(pRepository.getReferenceBranch());
			spec.setOwner(Profile.ADMINISTRATOR);
			spec.setLabel(UserMessage.createInfo(IngestionPaths.DATASPACE_LABEL));
			spec.setDescription(UserMessage.createInfo("ebx-multimodal-ingestion: documents read by AI, the records they propose, and their review."));
			home = pRepository.createHome(spec, pSession);
			pLog.info("[multimodal-ingestion] dataspace " + IngestionPaths.DATASPACE + " created");
		}
		return home;
	}

	private static Adaptation ensureDataset(final AdaptationHome pHome, final Session pSession, final String pModuleName, final LoggingCategory pLog,
		final String pName, final String pModel, final String pLabel)
	{
		final SchemaLocation location = SchemaLocation.forPathInModule(pModel, pModuleName);
		final Adaptation existing = pHome.findAdaptationOrNull(AdaptationName.forName(pName));
		if (existing != null)
		{
			if (!location.equals(existing.getSchemaLocation()))
			{
				pLog.error("[multimodal-ingestion] dataset " + IngestionPaths.DATASPACE + "/" + pName + " uses " + existing.getSchemaLocation().format()
					+ ", not " + location.format() + ": left untouched. Use -Debx.multimodalingestion.dataspace=<key> to install elsewhere.");
				return null;
			}
			return existing;
		}
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, pHome).execute(new Procedure()
		{
			@Override
			public void execute(final ProcedureContext pContext) throws Exception
			{
				pContext.setAllPrivileges(true);
				final Adaptation created = pContext.doCreateRoot(location, AdaptationReference.forPersistentName(pName), Profile.ADMINISTRATOR);
				pContext.setInstanceLabel(created, UserMessage.createInfo(pLabel));
			}
		});
		if (result.hasFailed())
		{
			pLog.error("[multimodal-ingestion] dataset " + pName + " not created: " + result.getExceptionFullMessage(Locale.ENGLISH));
			return null;
		}
		pLog.info("[multimodal-ingestion] dataset " + pName + " created");
		return pHome.findAdaptationOrNull(AdaptationName.forName(pName));
	}

	private static void label(final AdaptationHome pHome, final Session pSession, final LoggingCategory pLog)
	{
		try
		{
			for (final Locale locale : new Locale[] { Locale.US, Locale.FRANCE })
			{
				pHome.getRepository().setDocumentationLabel(pHome, IngestionPaths.DATASPACE_LABEL, locale, pSession);
			}
		}
		catch (final Exception ex)
		{
			pLog.warn("[multimodal-ingestion] dataspace label not set: " + ex.getMessage());
		}
	}
}
