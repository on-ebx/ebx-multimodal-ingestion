package com.on.ebx.multimodalingestion;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.instance.HomeCreationSpec;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.workflow.ProcessInstanceKey;
import com.orchestranetworks.workflow.ProcessLauncher;
import com.orchestranetworks.workflow.PublishedProcessKey;
import com.orchestranetworks.workflow.WorkflowEngine;

/**
 * Governed mode (an option per document type, off by default): approval does not write in the target's dataspace but in
 * a new child dataspace of it, then starts the workflow the administrator named on that child, so the change goes through
 * the table's own governance (validation, approval steps, merge) like any other change.
 *
 * <p>Everything here runs with the steward's own session: creating the child dataspace and starting the workflow need
 * the steward's own rights. The reader stays out of it: dataspaces and workflows only appear at approval.
 */
final class Governed
{
	private Governed()
	{
	}

	/** Whether approvals of this document type go to a child dataspace. */
	static boolean on(final Adaptation pType)
	{
		return pType != null && Records.bool(pType, "governedMode");
	}

	/** Creates the child dataspace of the target's dataspace for one record proposed; owned by the steward. */
	static AdaptationHome createChild(final Session pPerson, final Target pTarget, final Adaptation pDocument, final Adaptation pDraft)
		throws OperationException
	{
		final AdaptationHome parent = pTarget.dataset.getHome();
		final Repository repository = parent.getRepository();
		final String stamp = new SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).format(new Date());
		final String name = "MI-" + Records.intOf(pDocument, "id") + "-" + Records.intOf(pDraft, "id") + "-" + stamp;
		final HomeCreationSpec spec = new HomeCreationSpec();
		spec.setParent(parent);
		spec.setKey(HomeKey.forBranchName(name));
		spec.setOwner(pPerson.getUserReference());
		spec.setHomeToCopyPermissionsFrom(parent);
		spec.setLabel(UserMessage.createInfo(Records.clip("Multimodal Ingestion: " + Records.str(pDocument, "fileName"), 200)));
		spec.setDescription(UserMessage.createInfo("Record proposed from document " + Records.intOf(pDocument, "id") + " and approved by "
			+ IngestionAccess.userId(pPerson) + "; to be reviewed in its workflow and merged."));
		return repository.createHome(spec, pPerson);
	}

	/**
	 * Starts the type's workflow on the child dataspace; answers the process instance, or null when the type names no
	 * workflow (the child dataspace is then left for a person to submit).
	 */
	static String launch(final Session pPerson, final Adaptation pType, final AdaptationHome pChild, final String pLabel) throws OperationException
	{
		final String workflow = Records.str(pType, "workflow");
		if (workflow == null || workflow.trim().isEmpty())
		{
			return null;
		}
		final String parameter = Records.str(pType, "workflowParameter");
		final PublishedProcessKey key = PublishedProcessKey.forName(workflow.trim());
		final WorkflowEngine engine = WorkflowEngine.getFromRepository(pChild.getRepository(), pPerson);
		if (!engine.isUserAuthorizedToLaunch(key))
		{
			throw OperationException.createError("You may not start the workflow " + workflow.trim() + ". The records are in the dataspace "
				+ pChild.getKey().getName() + ".");
		}
		final ProcessLauncher launcher = engine.getProcessLauncher(key);
		launcher.setInputParameter(parameter == null || parameter.trim().isEmpty() ? "dataspace" : parameter.trim(), pChild.getKey().format());
		launcher.setLabel(UserMessage.createInfo(Records.clip(pLabel, 200)));
		final ProcessInstanceKey instance = launcher.launchProcess();
		return instance == null ? null : instance.format();
	}

	/** The child dataspace of an approved record proposed, or null. */
	static AdaptationHome childOf(final Adaptation pDraft)
	{
		final String name = Records.str(pDraft, "dataspace");
		return name == null ? null : pDraft.getHome().getRepository().lookupHome(HomeKey.forBranchName(name));
	}
}
