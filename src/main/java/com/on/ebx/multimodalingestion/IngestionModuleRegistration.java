package com.on.ebx.multimodalingestion;

import java.util.function.BiPredicate;
import java.util.function.Supplier;

import jakarta.servlet.annotation.WebListener;

import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.module.ModuleContextOnRepositoryStartup;
import com.orchestranetworks.module.ModuleRegistrationListener;
import com.orchestranetworks.module.ModuleServiceRegistrationContext;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.ServiceGroupKey;
import com.orchestranetworks.service.ServiceKey;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.ui.selection.DatasetEntitySelection;
import com.orchestranetworks.ui.selection.RecordEntitySelection;
import com.orchestranetworks.ui.selection.TableViewEntitySelection;
import com.orchestranetworks.userservice.UserService;
import com.orchestranetworks.userservice.declaration.ActivationContextOnDataset;
import com.orchestranetworks.userservice.declaration.ActivationContextOnRecord;
import com.orchestranetworks.userservice.declaration.ActivationContextOnTableView;
import com.orchestranetworks.userservice.declaration.UserServiceDeclaration;
import com.orchestranetworks.userservice.declaration.UserServicePropertiesDefinitionContext;
import com.orchestranetworks.userservice.declaration.WebComponentDeclarationContext;
import com.orchestranetworks.userservice.permission.UserServicePermission;

/**
 * Registration of ebx-multimodal-ingestion. At repository startup (or when the war is deployed into a running EBX) the module
 * creates its dataspace, dataset, perspective and permissions where missing, and starts the background reader with a
 * system-user session (the session it gives the ebx-connectors bridge; see {@link ConnectorsBridge}).
 *
 * <p>Services, offered only on the module's own dataset, in the Actions group "Multimodal Ingestion": Inbox and Upload
 * documents (dataset), Review (a document), Fill in the fields (a document type); on every other table, Read a document
 * and Read documents with approval (the workflow {@link ApprovalWorkflow}, installed at startup).
 */
@WebListener
public final class IngestionModuleRegistration extends ModuleRegistrationListener
{
	public static final ServiceGroupKey SERVICE_GROUP = ServiceGroupKey.forServiceGroupInModule(IngestionPaths.MODULE_NAME, "MultimodalIngestion");

	@Override
	public void handleRepositoryStartup(final ModuleContextOnRepositoryStartup pContext) throws OperationException
	{
		super.handleRepositoryStartup(pContext);
		final com.orchestranetworks.service.LoggingCategory log = ModuleLog.get();
		log.info("[multimodal-ingestion] module " + IngestionPaths.VERSION + " starting");
		Installer.install(pContext.getRepository(), pContext.createSystemUserSession("multimodal-ingestion"), pContext.getModuleName(), log);
		Reader.start(pContext.getRepository(), pContext.createSystemUserSession("multimodal-ingestion-reader"), log);
		ApprovalWorkflow.install(pContext.getRepository(), pContext.createSystemUserSession("multimodal-ingestion-workflow"), log);
		if (!ConnectorsBridge.available())
		{
			log.warn("[multimodal-ingestion] ebx-connectors is not available yet: documents are kept and read once it is (it may simply start after this module)");
		}
	}

	@Override
	public void handleServiceRegistration(final ModuleServiceRegistrationContext pContext)
	{
		super.handleServiceRegistration(pContext);
		pContext.registerServiceGroup(IngestionModuleRegistration.SERVICE_GROUP, UserMessage.createInfo("Multimodal Ingestion"),
			UserMessage.createInfo("Upload documents, review what was read, approve it into the master."));
		final String module = pContext.getModuleName();
		pContext.registerUserService(new OnDataset(module, HomeService.NAME, "Inbox", "Documents waiting for review, being read, or approved.", HomeService::new));
		pContext.registerUserService(new OnDataset(module, UploadService.NAME, "Upload documents", "Upload spec sheets, forms or certificates to be read.",
			UploadService::onModuleDataset));
		pContext.registerUserService(new OnAnyTable(module, UploadService.TABLE_NAME, "Read a document",
			"Drop a PDF, a scan, a photo, a Word, Excel, XML or JSON file: what is read is proposed for review, then approved into this table.",
			UploadService::onTable, IngestionModuleRegistration::mayReadInto, true));
		pContext.registerUserService(new OnAnyTable(module, LaunchService.NAME, "Read documents with approval",
			"Read documents into this table in a dataspace of your own; a data steward approves before anything reaches this dataspace.",
			LaunchService::new, IngestionModuleRegistration::mayLaunch, false));
		pContext.registerUserService(new OnRecord(module, ReviewService.NAME, IngestionPaths.DOCUMENT, "Review",
			"See what was read next to the document, decide on each value, approve.", ReviewService::new));
		pContext.registerUserService(new OnRecord(module, FillFieldsService.NAME, IngestionPaths.DOCUMENT_TYPE, "Fill in the fields",
			"List the fields of the target and add those not yet read.", FillFieldsService::new));
	}

	@Override
	public void handleRepositoryShutdown()
	{
		Reader.stop();
		super.handleRepositoryShutdown();
	}

	@Override
	public void destroyBeforeUnregisterModule()
	{
		Reader.stop();
		super.destroyBeforeUnregisterModule();
	}

	private static UserServicePermission own(final com.onwbp.adaptation.Adaptation pDataset)
	{
		return IngestionPaths.isOwnDataset(pDataset) ? UserServicePermission.getEnabled() : UserServicePermission.getDisabled();
	}

	/** A dataset service of the module's dataset. */
	private static final class OnDataset implements UserServiceDeclaration.OnDataset
	{
		private final ServiceKey key;
		private final String label;
		private final String description;
		private final Supplier<UserService<DatasetEntitySelection>> factory;

		OnDataset(final String pModule, final String pName, final String pLabel, final String pDescription, final Supplier<UserService<DatasetEntitySelection>> pFactory)
		{
			this.key = ServiceKey.forModuleServiceName(pModule, pName);
			this.label = pLabel;
			this.description = pDescription;
			this.factory = pFactory;
		}

		@Override
		public ServiceKey getServiceKey()
		{
			return this.key;
		}

		@Override
		public UserService<DatasetEntitySelection> createUserService()
		{
			return this.factory.get();
		}

		@Override
		public void defineActivation(final ActivationContextOnDataset pContext)
		{
			pContext.includeAllDatasets();
			pContext.setPermissionRule(pRule -> IngestionModuleRegistration.own(pRule.getEntitySelection().getDataset()));
		}

		@Override
		public void defineProperties(final UserServicePropertiesDefinitionContext pContext)
		{
			pContext.setLabel(UserMessage.createInfo(this.label));
			pContext.setDescription(UserMessage.createInfo(this.description));
			pContext.setGroup(IngestionModuleRegistration.SERVICE_GROUP);
		}

		@Override
		public void declareWebComponent(final WebComponentDeclarationContext pContext)
		{
			pContext.setAvailableAsPerspectiveAction(true);
			pContext.setAvailableAsToolbarAction(true);
		}
	}

	/**
	 * A service on every table of every dataset except the module's own: the table gives the target. "Read a document"
	 * (also the first step of the workflow "Read documents with approval") and "Read documents with approval", which
	 * launches that workflow.
	 */
	private static final class OnAnyTable implements UserServiceDeclaration.OnTableView
	{
		private final ServiceKey key;
		private final String label;
		private final String description;
		private final Supplier<UserService<TableViewEntitySelection>> factory;
		private final BiPredicate<Session, TableViewEntitySelection> allowed;
		private final boolean workflowTask;

		OnAnyTable(final String pModule, final String pName, final String pLabel, final String pDescription,
			final Supplier<UserService<TableViewEntitySelection>> pFactory, final BiPredicate<Session, TableViewEntitySelection> pAllowed,
			final boolean pWorkflowTask)
		{
			this.key = ServiceKey.forModuleServiceName(pModule, pName);
			this.label = pLabel;
			this.description = pDescription;
			this.factory = pFactory;
			this.allowed = pAllowed;
			this.workflowTask = pWorkflowTask;
		}

		@Override
		public ServiceKey getServiceKey()
		{
			return this.key;
		}

		@Override
		public UserService<TableViewEntitySelection> createUserService()
		{
			return this.factory.get();
		}

		@Override
		public void defineActivation(final ActivationContextOnTableView pContext)
		{
			pContext.includeAllDatasets();
			pContext.includeAllSchemaNodes();
			pContext.setPermissionRule(pRule -> {
				final TableViewEntitySelection selection = pRule.getEntitySelection();
				return !IngestionPaths.isOwnDataset(selection.getDataset()) && this.allowed.test(pRule.getSession(), selection)
					? UserServicePermission.getEnabled() : UserServicePermission.getDisabled();
			});
		}

		@Override
		public void defineProperties(final UserServicePropertiesDefinitionContext pContext)
		{
			pContext.setLabel(UserMessage.createInfo(this.label));
			pContext.setDescription(UserMessage.createInfo(this.description));
			pContext.setGroup(IngestionModuleRegistration.SERVICE_GROUP);
		}

		@Override
		public void declareWebComponent(final WebComponentDeclarationContext pContext)
		{
			pContext.setAvailableAsToolbarAction(true);
			if (this.workflowTask)
			{
				// a workflow step: the task's own buttons (Submit for approval, Cancel) end it
				pContext.setAvailableAsWorkflowUserTask(true, true);
			}
		}
	}

	/** Who may read a document into this table: an uploader, or the person who launched the request working here. */
	static boolean mayReadInto(final Session pSession, final TableViewEntitySelection pSelection)
	{
		final com.onwbp.adaptation.Adaptation own = IngestionPaths.dataset(pSelection.getDataset().getHome().getRepository());
		return own != null && (IngestionAccess.mayUpload(pSession, own) || ApprovalWorkflow.isRequester(pSession, pSelection.getDataset().getHome()));
	}

	/** Who may launch "Read documents with approval" here: a table that a document type fills, outside a running request. */
	static boolean mayLaunch(final Session pSession, final TableViewEntitySelection pSelection)
	{
		final com.onwbp.adaptation.Adaptation target = pSelection.getDataset();
		final com.onwbp.adaptation.Adaptation own = IngestionPaths.dataset(target.getHome().getRepository());
		return own != null && !DocumentTypes.forTable(own, target, pSelection.getTable().getTablePath()).isEmpty()
			&& ApprovalWorkflow.requestOn(target.getHome()) == null && LaunchService.mayLaunch(pSession, target.getHome().getRepository());
	}

	/** A record service of a table of the module's dataset. */
	private static final class OnRecord implements UserServiceDeclaration.OnRecord
	{
		private final ServiceKey key;
		private final Path table;
		private final String label;
		private final String description;
		private final Supplier<UserService<RecordEntitySelection>> factory;

		OnRecord(final String pModule, final String pName, final Path pTable, final String pLabel, final String pDescription,
			final Supplier<UserService<RecordEntitySelection>> pFactory)
		{
			this.key = ServiceKey.forModuleServiceName(pModule, pName);
			this.table = pTable;
			this.label = pLabel;
			this.description = pDescription;
			this.factory = pFactory;
		}

		@Override
		public ServiceKey getServiceKey()
		{
			return this.key;
		}

		@Override
		public UserService<RecordEntitySelection> createUserService()
		{
			return this.factory.get();
		}

		@Override
		public void defineActivation(final ActivationContextOnRecord pContext)
		{
			pContext.includeAllDatasets();
			pContext.includeSchemaNodesMatching(this.table);
			pContext.setPermissionRule(pRule -> IngestionModuleRegistration.own(pRule.getEntitySelection().getDataset()));
		}

		@Override
		public void defineProperties(final UserServicePropertiesDefinitionContext pContext)
		{
			pContext.setLabel(UserMessage.createInfo(this.label));
			pContext.setDescription(UserMessage.createInfo(this.description));
			pContext.setGroup(IngestionModuleRegistration.SERVICE_GROUP);
		}

		@Override
		public void declareWebComponent(final WebComponentDeclarationContext pContext)
		{
			pContext.setAvailableAsToolbarAction(true);
		}
	}
}
