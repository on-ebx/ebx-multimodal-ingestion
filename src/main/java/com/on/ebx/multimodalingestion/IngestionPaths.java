package com.on.ebx.multimodalingestion;

import java.io.File;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;

/** Names and paths of ebx-multimodal-ingestion: one dataspace holding one dataset ("Multimodal Ingestion"). */
public final class IngestionPaths
{
	public static final String MODULE_NAME = "ebx-multimodal-ingestion";
	public static final String VERSION = "1.1.0";

	public static final String DATASPACE_LABEL = "Multimodal Ingestion";
	public static final String DATASET_LABEL = "Multimodal Ingestion";

	/** Dataspace key, overridable with -Debx.multimodalingestion.dataspace (a customer may already use the name). */
	public static final String DATASPACE = System.getProperty("ebx.multimodalingestion.dataspace", "MultimodalIngestion");
	public static final String DATASET = "MultimodalIngestion";
	public static final String MODEL = "/WEB-INF/ebx/schemas/MultimodalIngestion.xsd";
	/** The demo targets: suppliers, contracts, quotes (and their lines), filled from documents in demonstrations. */
	public static final String DEMO_DATASET = "MultimodalIngestionDemo";
	public static final String DEMO_DATASET_LABEL = "Multimodal Ingestion Demo";
	public static final String DEMO_MODEL = "/WEB-INF/ebx/schemas/MultimodalIngestionDemo.xsd";

	/** Key of the user perspective the module installs. */
	public static final String PERSPECTIVE = "MultimodalIngestion";

	public static final Path SETTINGS = Path.parse("/root/Settings");
	public static final Path DOCUMENT_TYPE = Path.parse("/root/DocumentType");
	public static final Path TYPE_FIELD = Path.parse("/root/DocumentTypeField");
	public static final Path DOCUMENT = Path.parse("/root/Document");
	public static final Path DRAFT = Path.parse("/root/Draft");
	public static final Path DRAFT_VALUE = Path.parse("/root/DraftValue");
	public static final Path TEST_DOCUMENT = Path.parse("/root/TestDocument");
	public static final Path ACCURACY_RUN = Path.parse("/root/AccuracyRun");
	public static final Path ACCURACY_RESULT = Path.parse("/root/AccuracyResult");
	public static final Path AI_CALL = Path.parse("/root/AiCall");

	private IngestionPaths()
	{
	}

	/** A field of a record: {@code ./name}. */
	public static Path field(final String pName)
	{
		return Path.parse("./" + pName);
	}

	/** A field of the Settings group: {@code /root/Settings/name}. */
	public static Path setting(final String pName)
	{
		return IngestionPaths.SETTINGS.add(Path.parse(pName));
	}

	/** The module's folder under the EBX home: the stored documents and the module's log. */
	public static File homeFolder()
	{
		return new File(System.getProperty("ebx.home", "."), "multimodal-ingestion");
	}

	public static DocumentFiles files()
	{
		return new DocumentFiles(new File(IngestionPaths.homeFolder(), "documents"));
	}

	public static AdaptationHome home(final Repository pRepository)
	{
		return pRepository.lookupHome(HomeKey.forBranchName(IngestionPaths.DATASPACE));
	}

	/** The module's dataset, or null before the installation. */
	public static Adaptation dataset(final Repository pRepository)
	{
		final AdaptationHome home = IngestionPaths.home(pRepository);
		return home == null ? null : home.findAdaptationOrNull(AdaptationName.forName(IngestionPaths.DATASET));
	}

	/** Whether a dataset is this module's dataset (services are offered only there). */
	public static boolean isOwnDataset(final Adaptation pDataset)
	{
		if (pDataset == null)
		{
			return false;
		}
		final com.orchestranetworks.schema.SchemaLocation s = pDataset.getSchemaLocation();
		return !s.isPublication() && IngestionPaths.MODULE_NAME.equals(s.getModuleName()) && IngestionPaths.MODEL.equals(s.getPathInModule());
	}

	/**
	 * Whether EBX runs in development mode (backend.mode=development in ebx.properties): only then can the module's data
	 * model be reloaded without a restart.
	 */
	static boolean developmentMode()
	{
		final String explicit = System.getProperty("ebx.properties");
		final File file = explicit != null ? new File(explicit) : new File(System.getProperty("ebx.home", "."), "ebx.properties");
		final java.util.Properties p = new java.util.Properties();
		try (java.io.InputStream in = new java.io.FileInputStream(file))
		{
			p.load(in);
		}
		catch (final java.io.IOException ex)
		{
			return false;
		}
		return "development".equalsIgnoreCase(p.getProperty("backend.mode", "").trim());
	}
}
