package com.on.ebx.multimodalingestion;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.ui.selection.TableViewEntitySelection;
import com.orchestranetworks.userservice.UserServiceDisplayConfigurator;
import com.orchestranetworks.userservice.UserServiceEventOutcome;
import com.orchestranetworks.userservice.UserServiceExtended;
import com.orchestranetworks.userservice.UserServiceInitializeContext;
import com.orchestranetworks.userservice.UserServiceNext;
import com.orchestranetworks.userservice.UserServiceObjectContextBuilder;
import com.orchestranetworks.userservice.UserServiceProcessEventOutcomeContext;
import com.orchestranetworks.userservice.UserServiceSetupDisplayContext;
import com.orchestranetworks.userservice.UserServiceSetupObjectContext;
import com.orchestranetworks.userservice.UserServiceValidateContext;
import com.orchestranetworks.workflow.ProcessLauncher;
import com.orchestranetworks.workflow.ProcessLauncherResult;
import com.orchestranetworks.workflow.WorkItemKey;
import com.orchestranetworks.workflow.WorkflowEngine;

/**
 * "Read documents with approval" on a table: launches the workflow {@link ApprovalWorkflow} on it and opens its first
 * step, where the person reads documents in a dataspace of their own. One click: the service shows a page only when the
 * workflow cannot be started.
 */
final class LaunchService implements UserServiceExtended<TableViewEntitySelection>
{
	static final String NAME = "ReadWithApproval";

	private String problem;

	/** Whether the person may launch the workflow (it is published and its launch rights include them). */
	static boolean mayLaunch(final Session pSession, final Repository pRepository)
	{
		try
		{
			return WorkflowEngine.getFromRepository(pRepository, pSession).isUserAuthorizedToLaunch(ApprovalWorkflow.key());
		}
		catch (final RuntimeException ex)
		{
			return false; // not published
		}
	}

	@Override
	public UserServiceEventOutcome initialize(final UserServiceInitializeContext<TableViewEntitySelection> pContext)
	{
		final TableViewEntitySelection selection = pContext.getEntitySelection();
		final Adaptation target = selection.getDataset();
		final Path table = selection.getTable().getTablePath();
		if (!IngestionModuleRegistration.mayLaunch(pContext.getSession(), selection))
		{
			this.problem = "You cannot start a reading with approval on this table: no document type fills it, or you are not allowed to launch the workflow.";
			return null;
		}
		try
		{
			final WorkflowEngine engine = WorkflowEngine.getFromUserServiceContext(pContext);
			final ProcessLauncher launcher = engine.getProcessLauncher(ApprovalWorkflow.key());
			launcher.setInputParameter(ApprovalWorkflow.INITIAL_DATASPACE, target.getHome().getKey().getName());
			launcher.setInputParameter(ApprovalWorkflow.DATASET, target.getAdaptationName().getStringName());
			launcher.setInputParameter(ApprovalWorkflow.TABLE, table.format());
			launcher.setInputParameter(ApprovalWorkflow.REQUESTER, IngestionAccess.userId(pContext.getSession()));
			final String label = Target.label(target.getSchemaNode().getNode(table));
			launcher.setLabel(UserMessage.createInfo(Records.clip("Read documents into " + (label == null ? table.format() : label), 200)));
			final ProcessLauncherResult result = launcher.launchProcessWithResult();
			final WorkItemKey first = result.getWorkItemKey();
			ModuleLog.get().info("[multimodal-ingestion] " + IngestionAccess.userId(pContext.getSession()) + " launched " + ApprovalWorkflow.NAME + " on "
				+ target.getHome().getKey().getName() + "/" + target.getAdaptationName().getStringName() + table.format() + " ("
				+ result.getProcessInstanceKey().format() + ")");
			if (first == null)
			{
				this.problem = "The request is started; its first step is in your work items.";
				return null;
			}
			return UserServiceNext.nextWorkItem(first, true);
		}
		catch (final OperationException | RuntimeException ex)
		{
			ModuleLog.get().warn("[multimodal-ingestion] " + ApprovalWorkflow.NAME + " could not be launched: " + ex.getMessage());
			this.problem = "The request could not be started: " + (ex.getMessage() == null ? ex.toString() : ex.getMessage());
			return null;
		}
	}

	@Override
	public void setupObjectContext(final UserServiceSetupObjectContext<TableViewEntitySelection> pContext, final UserServiceObjectContextBuilder pBuilder)
	{
		// nothing to edit
	}

	@Override
	public void setupDisplay(final UserServiceSetupDisplayContext<TableViewEntitySelection> pContext, final UserServiceDisplayConfigurator pConfigurator)
	{
		pConfigurator.setTitle("Read documents with approval");
		pConfigurator.setContent((com.orchestranetworks.userservice.UserServicePane) (pPane, pWriter) -> {
			Html.assets(pWriter);
			pWriter.add("<div class='didx'><div class='msg info'>" + Html.esc(this.problem == null ? "" : this.problem) + "</div></div>");
		});
		pConfigurator.setRightButtons(pConfigurator.newCloseButton());
	}

	@Override
	public void validate(final UserServiceValidateContext<TableViewEntitySelection> pContext)
	{
		// nothing to validate
	}

	@Override
	public UserServiceEventOutcome processEventOutcome(final UserServiceProcessEventOutcomeContext<TableViewEntitySelection> pContext,
		final UserServiceEventOutcome pOutcome)
	{
		return pOutcome;
	}
}
