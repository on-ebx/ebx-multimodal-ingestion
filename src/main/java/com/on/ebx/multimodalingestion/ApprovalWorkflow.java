package com.on.ebx.multimodalingestion;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.interactions.InteractionHelper;
import com.orchestranetworks.interactions.SessionInteraction;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.service.Archive;
import com.orchestranetworks.service.ArchiveImportSpec;
import com.orchestranetworks.service.LoggingCategory;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.directory.DirectoryHandler;
import com.orchestranetworks.workflow.ProcessInstance;
import com.orchestranetworks.workflow.ProcessInstanceKey;
import com.orchestranetworks.workflow.PublicationSpec;
import com.orchestranetworks.workflow.PublishedProcessKey;
import com.orchestranetworks.workflow.WorkflowDefinitionsHomeSpec;
import com.orchestranetworks.workflow.WorkflowEngine;
import com.orchestranetworks.workflow.WorkflowPublisher;

/**
 * The workflow "Read documents with approval", delivered with the module.
 * <p>
 * Launched from any table, it creates a child dataspace of the table's dataspace; the person who launched it reads
 * documents there with the module's "Read a document" service, reviews and approves what was read into the child,
 * then submits it; a steward compares the child with its parent and approves, and the child is merged. Nothing reaches
 * the master before the steward's approval.
 * <p>
 * The model is shipped in the war as the archive EBX Staging exported (one WorkflowModel component). At startup the
 * module imports its model (a standard EBX archive inside it) into the workflow definitions when it is missing, and publishes it when no publication of that name exists. An existing model or publication is
 * never changed: an administrator who adapted it keeps their version.
 */
final class ApprovalWorkflow
{
	/** The name of the model and of its publication. */
	static final String NAME = "MultimodalIngestionApproval";
	/** Inputs of the model. */
	static final String INITIAL_DATASPACE = "initialDataspace";
	static final String DATASET = "dataset";
	static final String TABLE = "tableXpath";
	/** The user id of the person who launched the request. */
	static final String REQUESTER = "requester";
	/** The variable holding the child dataspace the request works in. */
	static final String WORK_DATASPACE = "dataspace";
	/** The profile the approval step is offered to, as in the shipped model. */
	static final String APPROVER_PROFILE = "RSteward";

	/**
	 * The model as exported by EBX Staging (Administration › Staging, domain with the WorkflowModel component). Its
	 * folder {@code model/} is a standard EBX archive of the model's dataset in the workflow definitions; an
	 * administrator can also import the whole file with Staging.
	 */
	private static final String STAGING_ARCHIVE = "workflow/" + ApprovalWorkflow.NAME + "-staging.zip";

	private ApprovalWorkflow()
	{
	}

	static PublishedProcessKey key()
	{
		return PublishedProcessKey.forName(ApprovalWorkflow.NAME);
	}

	/** Imports and publishes the shipped model when it is missing. Never stops the module from starting. */
	static void install(final Repository pRepository, final Session pSystem, final LoggingCategory pLog)
	{
		try
		{
			final WorkflowEngine engine = WorkflowEngine.getFromRepository(pRepository, pSystem);
			final DirectoryHandler directory = DirectoryHandler.getInstance(pRepository);
			final Profile approvers = Profile.parse(ApprovalWorkflow.APPROVER_PROFILE);
			if (approvers.isSpecificRole() && directory.isProfileDefined(approvers) && !directory.hasUsersInRole((com.orchestranetworks.service.Role) approvers))
			{
				pLog.warn("[multimodal-ingestion] nobody is in the role " + ApprovalWorkflow.APPROVER_PROFILE.substring(1) + ": requests of the workflow "
					+ ApprovalWorkflow.NAME + " stop at their approval step until a data steward is added to it");
			}
			// the model first: an administrator who deleted it gets it back, an existing one is never changed
			final AdaptationHome definitions = pRepository.lookupHome(WorkflowDefinitionsHomeSpec.BRANCH);
			if (definitions == null)
			{
				pLog.warn("[multimodal-ingestion] the workflow definitions dataspace is missing: the workflow " + ApprovalWorkflow.NAME + " is not installed");
				return;
			}
			final AdaptationName name = AdaptationName.forName(ApprovalWorkflow.NAME);
			if (definitions.findAdaptationOrNull(name) == null && !ApprovalWorkflow.importModel(pSystem, definitions, name, pLog))
			{
				return;
			}
			if (engine.getPublishedKeys(true).contains(ApprovalWorkflow.key()))
			{
				return;
			}
			if (!directory.isProfileDefined(approvers))
			{
				pLog.warn("[multimodal-ingestion] the workflow " + ApprovalWorkflow.NAME + " is not published: its approval step is for the role "
					+ ApprovalWorkflow.APPROVER_PROFILE.substring(1) + ", which does not exist. Create the role, then restart.");
				return;
			}
			if (engine.getPublishedKeys(false).contains(ApprovalWorkflow.key()))
			{
				// unpublished by an administrator: their choice is kept
				pLog.info("[multimodal-ingestion] the workflow " + ApprovalWorkflow.NAME + " is unpublished: it is not published again");
				return;
			}
			final WorkflowPublisher publisher = engine.getWorkflowPublisher();
			publisher.addPublicationSpec(new PublicationSpec(name, ApprovalWorkflow.NAME, PublicationSpec.PublicationMode.NEW));
			publisher.publish();
			pLog.info("[multimodal-ingestion] workflow " + ApprovalWorkflow.NAME + " published");
		}
		catch (final OperationException | RuntimeException ex)
		{
			pLog.warn("[multimodal-ingestion] the workflow " + ApprovalWorkflow.NAME + " could not be installed: " + (ex.getMessage() == null ? ex.toString() : ex.getMessage()));
		}
	}

	private static boolean importModel(final Session pSystem, final AdaptationHome pDefinitions, final AdaptationName pName,
		final LoggingCategory pLog)
	{
		final byte[] archive;
		try (InputStream in = ApprovalWorkflow.class.getResourceAsStream(ApprovalWorkflow.STAGING_ARCHIVE))
		{
			if (in == null)
			{
				pLog.warn("[multimodal-ingestion] the workflow model " + ApprovalWorkflow.STAGING_ARCHIVE + " is missing from the module");
				return false;
			}
			archive = WorkflowArchive.model(in);
		}
		catch (final java.io.IOException ex)
		{
			pLog.warn("[multimodal-ingestion] the workflow model could not be read: " + ex.getMessage());
			return false;
		}
		final ProcedureResult result = ProgrammaticService.createForSession(pSystem, pDefinitions).execute(c -> {
			final ArchiveImportSpec spec = new ArchiveImportSpec();
			spec.setArchive(Archive.forStream(ApprovalWorkflow.NAME + ".ebx", new ByteArrayInputStream(archive)));
			spec.addInstance(pName, true);
			c.doImportArchive(spec);
		});
		if (result.hasFailed())
		{
			pLog.warn("[multimodal-ingestion] the workflow model " + ApprovalWorkflow.NAME + " could not be imported: "
				+ result.getExceptionFullMessage(java.util.Locale.ENGLISH));
			return false;
		}
		pLog.info("[multimodal-ingestion] workflow model " + ApprovalWorkflow.NAME + " imported");
		return true;
	}

	/** The running request whose work dataspace is this one, or null (not a request's dataspace, or finished). */
	static ProcessInstance requestOn(final AdaptationHome pHome)
	{
		if (pHome == null || pHome.isBranchReference() || !pHome.isOpenBranch())
		{
			return null;
		}
		try
		{
			final WorkflowEngine engine = WorkflowEngine.getFromRepository(pHome.getRepository(), Reader.systemSession());
			final String name = pHome.getKey().getName();
			List<ProcessInstanceKey> keys = engine.getProcessInstanceKeysForDataContextVariable(ApprovalWorkflow.key(), ApprovalWorkflow.WORK_DATASPACE, name);
			if (keys.isEmpty())
			{
				keys = engine.getProcessInstanceKeysForDataContextVariable(ApprovalWorkflow.key(), ApprovalWorkflow.WORK_DATASPACE, pHome.getKey().format());
			}
			for (final ProcessInstanceKey k : keys)
			{
				final ProcessInstance instance = engine.getProcessInstance(k);
				if (instance != null && !instance.isCompleted())
				{
					return instance;
				}
			}
			return null;
		}
		catch (final RuntimeException ex)
		{
			return null; // workflow not published, or engine unavailable: not a request
		}
	}

	/** Whether the person launched the running request working in this dataspace. */
	static boolean isRequester(final Session pSession, final AdaptationHome pHome)
	{
		if (pSession == null || pSession.getUserReference() == null)
		{
			return false;
		}
		final ProcessInstance request = ApprovalWorkflow.requestOn(pHome);
		if (request == null)
		{
			return false;
		}
		// the launch service records who launched it (the instance's creator is not always filled in, 6.3.0-gp)
		final String requester = request.getDataContext().getVariableString(ApprovalWorkflow.REQUESTER);
		final String who = requester != null ? requester : request.getCreator() == null ? null : request.getCreator().getUserId();
		return who != null && who.equals(pSession.getUserReference().getUserId());
	}

	/** The work dataspace of a document read in a request, or null. */
	static AdaptationHome workHome(final Adaptation pDocument)
	{
		final String name = pDocument == null ? null : Records.str(pDocument, "workDataspace");
		return name == null ? null : pDocument.getHome().getRepository().lookupHome(HomeKey.forBranchName(name));
	}

	/** Whether the person may review and approve this document: a steward, or the requester of its request. */
	static boolean mayDecide(final Session pSession, final Adaptation pDocument)
	{
		return IngestionAccess.isSteward(pSession) || ApprovalWorkflow.isRequester(pSession, ApprovalWorkflow.workHome(pDocument));
	}

	/** Where a page stands in the request's first step. */
	enum Step
	{
		/** Not open as a step of a request (a page opened outside the work item). */
		NONE,
		/** Documents are being read and reviewed. */
		READING,
		/** Reading is finished: the step waits for "Submit for approval" (or "Cancel the request"). */
		FINISHED
	}

	static Step step(final Session pSession)
	{
		try
		{
			final SessionInteraction interaction = pSession == null ? null : pSession.getInteraction(true);
			if (interaction == null)
			{
				return Step.NONE;
			}
			return interaction.isComplete() ? Step.FINISHED : Step.READING;
		}
		catch (final RuntimeException ex)
		{
			return Step.NONE;
		}
	}

	/**
	 * Ends the reading of the request: every document read in it must be approved or rejected. The step then offers
	 * its own "Submit for approval" (the workflow engine accepts a step only from its own buttons). Answers the work
	 * item to open again, or throws with why reading cannot end yet.
	 */
	static com.orchestranetworks.workflow.WorkItemKey finishReading(final Session pSession, final Adaptation pModuleDataset, final String pWorkDataspace)
	{
		final List<Adaptation> documents = Records.select(pModuleDataset, IngestionPaths.DOCUMENT, "./workDataspace=" + Records.quote(pWorkDataspace));
		if (documents.isEmpty())
		{
			throw new IllegalStateException("Read at least one document first, or cancel the request.");
		}
		final long open = documents.stream().filter(d -> !"APPROVED".equals(Records.str(d, "status")) && !"REJECTED".equals(Records.str(d, "status"))).count();
		if (open > 0)
		{
			throw new IllegalStateException(open + " document(s) of this request are not approved or rejected yet: review them first.");
		}
		final SessionInteraction interaction = pSession.getInteraction(true);
		if (interaction == null)
		{
			throw new IllegalStateException("This page is not open as a step of the request: open it from your work items.");
		}
		if (!interaction.isComplete())
		{
			interaction.complete(new InteractionHelper.ParametersMap());
		}
		ModuleLog.get().info("[multimodal-ingestion] " + IngestionAccess.userId(pSession) + " finished reading the request " + pWorkDataspace + " ("
			+ documents.size() + " document(s))");
		return interaction.getWorkItemKey();
	}
}
