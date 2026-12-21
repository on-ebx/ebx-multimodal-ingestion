package com.on.ebx.multimodalingestion;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.base.text.Nomenclature;
import com.orchestranetworks.instance.ValueContext;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.SchemaTypeName;
import com.orchestranetworks.schema.dynamic.BeanDefinition;
import com.orchestranetworks.schema.dynamic.BeanElement;
import com.orchestranetworks.schema.types.file.UploadedFile;
import com.orchestranetworks.service.ServiceKey;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.ui.UIButtonSpec;
import com.orchestranetworks.ui.selection.DatasetEntitySelection;
import com.orchestranetworks.ui.selection.TableEntitySelection;
import com.orchestranetworks.ui.selection.TableViewEntitySelection;
import com.orchestranetworks.userservice.ObjectKey;
import com.orchestranetworks.userservice.UserService;
import com.orchestranetworks.userservice.UserServiceAjaxContext;
import com.orchestranetworks.userservice.UserServiceAjaxResponse;
import com.orchestranetworks.userservice.UserServiceDisplayConfigurator;
import com.orchestranetworks.userservice.UserServiceEventContext;
import com.orchestranetworks.userservice.UserServiceEventOutcome;
import com.orchestranetworks.userservice.UserServiceNext;
import com.orchestranetworks.userservice.UserServiceObjectContextBuilder;
import com.orchestranetworks.userservice.UserServicePaneWriter;
import com.orchestranetworks.userservice.UserServiceProcessEventOutcomeContext;
import com.orchestranetworks.userservice.UserServiceSetupDisplayContext;
import com.orchestranetworks.userservice.UserServiceSetupObjectContext;
import com.orchestranetworks.userservice.UserServiceValidateContext;

/**
 * Upload page, in two places:
 * <ul>
 * <li>"Upload documents" on the module's dataset: any active document type;</li>
 * <li>"Read a document" on any table of any dataset: the document types that fill that table. When none does yet, an
 * administrator sets one up in one click, with the table's fields.</li>
 * </ul>
 * Files are dropped on the page or chosen (up to five at a time). The document type may be left empty: the module works out
 * which type each file is. The page then follows each file (waiting, reading, ready) and offers Review as soon as it is
 * ready. Nothing reaches the target before a steward approves.
 *
 * @param <S> a dataset selection (module dataset) or a table selection (any table)
 */
final class UploadService<S extends DatasetEntitySelection> implements UserService<S>
{
	static final String NAME = "Upload";
	static final String TABLE_NAME = "ReadDocument";
	static final int FILES = 5;

	private static final ObjectKey FORM = ObjectKey.forName("upload");
	private static final Path TYPE = Path.parse("type");
	private static final Path CONFIDENTIAL = Path.parse("confidential");

	private final boolean fromTable;
	/** The module's own dataset. */
	private Adaptation dataset;
	/** From a table: where the documents go. */
	private Adaptation targetDataset;
	private Path targetTable;
	private String targetLabel;
	/** The document types offered; from a table, those of the table. */
	private List<Adaptation> candidates = new ArrayList<>();
	private boolean typeOffered;
	private final List<Integer> uploaded = new ArrayList<>();
	private final List<String> problems = new ArrayList<>();
	private String flash;
	private Integer open;
	/** In a request of the workflow "Read documents with approval": its dataspace, where what is approved goes. */
	private String workDataspace;

	private UploadService(final boolean pFromTable)
	{
		this.fromTable = pFromTable;
	}

	/** "Upload documents" on the module's dataset. */
	static UploadService<DatasetEntitySelection> onModuleDataset()
	{
		return new UploadService<>(false);
	}

	/** "Read a document" on any table. */
	static UploadService<TableViewEntitySelection> onTable()
	{
		return new UploadService<>(true);
	}

	@Override
	public void setupObjectContext(final UserServiceSetupObjectContext<S> pContext, final UserServiceObjectContextBuilder pBuilder)
	{
		if (!pContext.isInitialDisplay())
		{
			return;
		}
		final S selection = pContext.getEntitySelection();
		if (this.fromTable)
		{
			this.targetDataset = selection.getDataset();
			this.targetTable = ((TableEntitySelection) selection).getTable().getTablePath();
			final String label = Target.label(this.targetDataset.getSchemaNode().getNode(this.targetTable));
			this.targetLabel = label == null ? this.targetTable.format() : label;
			this.dataset = IngestionPaths.dataset(this.targetDataset.getHome().getRepository());
			if (ApprovalWorkflow.requestOn(this.targetDataset.getHome()) != null)
			{
				this.workDataspace = this.targetDataset.getHome().getKey().getName();
				if (this.dataset != null)
				{
					// the documents already read in this request, listed again when the person comes back to it
					for (final Adaptation d : Records.select(this.dataset, IngestionPaths.DOCUMENT, "./workDataspace=" + Records.quote(this.workDataspace)))
					{
						this.uploaded.add(Integer.valueOf(Records.intOf(d, "id")));
					}
				}
			}
		}
		else
		{
			this.dataset = selection.getDataset();
		}
		this.refreshCandidates();
		final BeanDefinition def = pBuilder.createBeanDefinition();
		this.typeOffered = this.candidates.size() > 1;
		if (this.typeOffered)
		{
			final BeanElement type = def.createElement(UploadService.TYPE, SchemaTypeName.XS_STRING);
			type.setLabel("Document type");
			type.setDescription("Leave empty: the module works out which type each file is. It is shown on the Review page, where a steward can change it.");
			type.setMinOccurs(0);
			final Nomenclature<String> types = new Nomenclature<>();
			for (final Adaptation t : this.candidates)
			{
				types.addItemValue(Records.id(t), Records.str(t, "name"));
			}
			type.addFacetEnumeration(types);
		}
		final BeanElement confidential = def.createElement(UploadService.CONFIDENTIAL, SchemaTypeName.XS_BOOLEAN);
		confidential.setLabel("Confidential");
		confidential.setDescription("Ticked: these files are never sent to an AI. They are read on this server only, and every value is left To check.");
		confidential.setMinOccurs(0);
		confidential.setDefaultValue(Boolean.FALSE);
		for (int i = 1; i <= UploadService.FILES; i++)
		{
			final BeanElement file = def.createElement(Path.parse("file" + i), BeanDefinition.OSD_FILE_UPLOAD);
			file.setLabel("File " + i); // a blank label is ignored: EBX would show the path (file2)
		}
		pBuilder.registerBean(UploadService.FORM, def);
	}

	/** An uploader, or (in a request) the person who launched it. */
	private boolean mayRead(final Session pSession)
	{
		return this.dataset != null && (IngestionAccess.mayUpload(pSession, this.dataset)
			|| this.workDataspace != null && ApprovalWorkflow.isRequester(pSession, this.targetDataset.getHome()));
	}

	private void refreshCandidates()
	{
		if (this.dataset == null)
		{
			this.candidates = new ArrayList<>();
			return;
		}
		this.candidates = this.fromTable ? DocumentTypes.forTable(this.dataset, this.targetDataset, this.targetTable)
			: Records.select(this.dataset, IngestionPaths.DOCUMENT_TYPE, "./active=true");
	}

	@Override
	public void setupDisplay(final UserServiceSetupDisplayContext<S> pContext, final UserServiceDisplayConfigurator pConfigurator)
	{
		final Session session = pContext.getSession();
		pConfigurator.setTitle(this.fromTable ? "Read a document into " + this.targetLabel : "Upload documents");
		pConfigurator.setFileUploadEnabled(true); // without it the form is not multipart and no file arrives
		pConfigurator.setDetectionOfLostModificationDisabled(true);
		pConfigurator.setContent((com.orchestranetworks.userservice.UserServicePane) (pPane, pWriter) -> this.write(pWriter, session));
		final List<UIButtonSpec> left = new ArrayList<>();
		if (this.mayRead(session))
		{
			if (!this.candidates.isEmpty() && (this.workDataspace == null || ApprovalWorkflow.step(session) != ApprovalWorkflow.Step.FINISHED))
			{
				left.add(pConfigurator.newSubmitButton("Read documents", this::upload));
			}
			else if (this.fromTable && this.workDataspace == null && IngestionAccess.isAdministrator(session) && !DocumentTypes.isPimProducts(this.targetDataset, this.targetTable))
			{
				left.add(pConfigurator.newSubmitButton("Set up reading for this table", this::setUp));
			}
		}
		if (this.workDataspace != null && ApprovalWorkflow.step(session) == ApprovalWorkflow.Step.READING && this.mayRead(session))
		{
			left.add(pConfigurator.newSubmitButton("Finish reading", this::finishReading));
		}
		if (!this.fromTable && this.dataset != null)
		{
			left.add(pConfigurator.newSubmitButton("Back to the inbox", e -> UserServiceNext.nextService(
				ServiceKey.forModuleServiceName(IngestionPaths.MODULE_NAME, HomeService.NAME), this.dataset)));
		}
		pConfigurator.setLeftButtons(left.toArray(new UIButtonSpec[0]));
		pConfigurator.setRightButtons(pConfigurator.newCloseButton());
	}

	private void write(final UserServicePaneWriter pWriter, final Session pSession)
	{
		Html.assets(pWriter);
		pWriter.add("<div class='didx'>");
		if (this.dataset == null)
		{
			pWriter.add("<div class='msg ko'>Multimodal Ingestion did not start correctly on this server: see multimodal-ingestion.log in the EBX home.</div></div>");
			return;
		}
		if (!this.mayRead(pSession))
		{
			pWriter.add("<div class='msg info'>Reading documents is open to data stewards and administrators on this server.</div></div>");
			return;
		}
		if (this.flash != null)
		{
			pWriter.add("<div class='msg ok'>" + Html.esc(this.flash) + "</div>");
			this.flash = null;
		}
		for (final String p : this.problems)
		{
			pWriter.add("<div class='msg ko'>" + Html.esc(p) + "</div>");
		}
		this.problems.clear();
		if (this.candidates.isEmpty())
		{
			this.writeNoType(pWriter, pSession);
			return;
		}
		if (!ConnectorsBridge.available())
		{
			pWriter.add("<div class='msg info'>The AI reader (ebx-connectors) is not available: documents are read without AI where the setting "
				+ "“How documents are read” allows it.</div>");
		}
		if (this.fromTable)
		{
			if (this.workDataspace != null && ApprovalWorkflow.step(pSession) == ApprovalWorkflow.Step.FINISHED)
			{
				pWriter.add("<div class='msg ok'>Reading is finished. Use <b>Submit for approval</b> at the top to send it to a data steward, or "
					+ "<b>Cancel the request</b>.</div>");
			}
			pWriter.add("<p>Drop a document and the module reads it as " + Html.esc(this.typeOffered ? "one of " + this.candidates.size() + " document types"
				: "“" + Records.str(this.candidates.get(0), "name") + "”") + ". " + (this.workDataspace == null
					? "What it finds is proposed for review; nothing is written to " + Html.esc(this.targetLabel) + " before a steward approves."
					: "Review what it finds and approve it: it goes into this request's own dataspace. When every document is approved or "
						+ "rejected, <b>Finish reading</b>, then <b>Submit for approval</b>: a data steward compares it with " + Html.esc(this.targetLabel)
						+ " and approves it there.") + "</p>");
		}
		pWriter.add("<div id='didx_drop' class='drop' tabindex='0' role='button' aria-label='Drop files here or choose them'>"
			+ "<div class='big'>Drop files here</div><div class='muted'>or <u>choose files</u> · up to " + UploadService.FILES
			+ " at a time</div><div id='didx_names' class='names'></div><input type='file' id='didx_pick' multiple hidden></div>");
		pWriter.setCurrentObject(UploadService.FORM);
		pWriter.add("<div id='didx_native'>");
		pWriter.startTableFormRow();
		if (this.typeOffered)
		{
			pWriter.addFormRow(UploadService.TYPE);
		}
		pWriter.addFormRow(UploadService.CONFIDENTIAL);
		for (int i = 1; i <= UploadService.FILES; i++)
		{
			pWriter.addFormRow(Path.parse("file" + i));
		}
		pWriter.endTableFormRow();
		pWriter.add("</div>");
		pWriter.add("<p class='muted'>Accepted: " + Html.esc(DocumentFiles.ACCEPTED) + ". Largest file: " + Reader.intSetting(this.dataset, "maxFileMegabytes", 20)
			+ " MB.</p>");
		if (!this.uploaded.isEmpty())
		{
			final String url = pWriter.getURLForAjaxRequest(this::ajax);
			final UIButtonSpec openButton = pWriter.newSubmitButton("Open", this::openDocument);
			openButton.setId("didx_open");
			pWriter.add("<h3>Just uploaded</h3><table class='list' id='didx_up'><tr><th>Document</th><th>Type</th><th>Status</th><th></th></tr></table>");
			pWriter.add(Html.page("upload", url, "poll", "true"));
			pWriter.add("<div class='didx-hide'>");
			pWriter.addButton(openButton);
			pWriter.add("</div>");
		}
		pWriter.add("</div>");
	}

	private void writeNoType(final UserServicePaneWriter pWriter, final Session pSession)
	{
		if (!this.fromTable)
		{
			pWriter.add("<div class='msg info'>No document type is set up yet. An administrator adds one in Settings › Document types, or opens any "
				+ "table and uses Read a document there.</div></div>");
			return;
		}
		if (DocumentTypes.isPimProducts(this.targetDataset, this.targetTable))
		{
			pWriter.add("<div class='msg info'>Products of a PIM are read with their family's attributes: an administrator sets up a document type "
				+ "for a product family in Multimodal Ingestion › Settings › Document types.</div></div>");
			return;
		}
		if (IngestionAccess.isAdministrator(pSession))
		{
			pWriter.add("<div class='msg info'>No document is read into " + Html.esc(this.targetLabel) + " yet. <b>Set up reading for this table</b> "
				+ "creates a document type for it with every field of the table; you can untick the fields documents never give, later, in "
				+ "Multimodal Ingestion › Settings › Document types.</div></div>");
		}
		else
		{
			pWriter.add("<div class='msg info'>No document is read into " + Html.esc(this.targetLabel) + " yet. An administrator sets it up once, "
				+ "from this same action.</div></div>");
		}
	}

	private UserServiceEventOutcome setUp(final UserServiceEventContext pContext)
	{
		try
		{
			if (!IngestionAccess.isAdministrator(pContext.getSession()))
			{
				throw new IllegalStateException("Only an administrator sets up document types.");
			}
			final String code = DocumentTypes.createForTable(pContext.getSession(), this.dataset, this.targetDataset, this.targetTable);
			this.refreshCandidates();
			this.flash = "Document type “" + code + "” set up with the fields of " + this.targetLabel + ". Drop a document to try it.";
		}
		catch (final Exception ex)
		{
			this.problems.add(ex.getMessage() == null ? ex.toString() : ex.getMessage());
		}
		return null;
	}

	private UserServiceEventOutcome upload(final UserServiceEventContext pContext)
	{
		if (this.workDataspace != null && ApprovalWorkflow.step(pContext.getSession()) == ApprovalWorkflow.Step.FINISHED)
		{
			this.problems.add("Reading is finished for this request: submit it or cancel it.");
			return null;
		}
		final ValueContext form = pContext.getValueContext(UploadService.FORM);
		final String type = this.typeOffered ? (String) form.getValue(UploadService.TYPE) : null;
		final boolean confidential = Boolean.TRUE.equals(form.getValue(UploadService.CONFIDENTIAL));
		final String candidateCodes = this.fromTable ? DocumentTypes.joinCodes(this.candidates) : null;
		int added = 0;
		for (int i = 1; i <= UploadService.FILES; i++)
		{
			final Object v = form.getValue(Path.parse("file" + i));
			if (!(v instanceof UploadedFile) || !((UploadedFile) v).isLoaded())
			{
				continue;
			}
			final UploadedFile file = (UploadedFile) v;
			try
			{
				final long max = (long) Reader.intSetting(this.dataset, "maxFileMegabytes", 20) * 1024L * 1024L;
				if (file.getSize() > max)
				{
					throw new IllegalArgumentException(file.getName() + " is larger than the largest file allowed.");
				}
				final byte[] content;
				try (InputStream in = file.getInputStream())
				{
					content = in.readNBytes((int) Math.min(max + 1, Integer.MAX_VALUE - 8));
				}
				this.uploaded.add(Integer.valueOf(Approval.upload(pContext.getSession(), this.dataset, type, candidateCodes, file.getName(), content, confidential,
					this.workDataspace)));
				added++;
			}
			catch (final Exception ex)
			{
				this.problems.add(ex.getMessage() == null ? ex.toString() : ex.getMessage());
			}
			finally
			{
				file.clear();
			}
		}
		if (added == 0 && this.problems.isEmpty())
		{
			this.problems.add("Add at least one file.");
		}
		return null;
	}

	private UserServiceEventOutcome finishReading(final UserServiceEventContext pContext)
	{
		try
		{
			// the work item opens again, with its own Submit for approval
			return UserServiceNext.nextWorkItem(ApprovalWorkflow.finishReading(pContext.getSession(), this.dataset, this.workDataspace), true);
		}
		catch (final RuntimeException ex)
		{
			this.problems.add(ex.getMessage() == null ? ex.toString() : ex.getMessage());
			return null;
		}
	}

	private void ajax(final UserServiceAjaxContext pContext, final UserServiceAjaxResponse pResponse)
	{
		if ("open".equals(pContext.getParameter("op")))
		{
			final ObjectNode out = Extraction.MAPPER.createObjectNode();
			try
			{
				final Integer id = Integer.valueOf(pContext.getParameter("id"));
				if (!this.uploaded.contains(id))
				{
					throw new IllegalArgumentException("Not one of the documents just uploaded.");
				}
				this.open = id;
				out.put("ok", true);
			}
			catch (final RuntimeException ex)
			{
				out.put("error", "This document cannot be opened from here.");
			}
			pResponse.getWriter().add(out.toString());
			return;
		}
		final ArrayNode list = Extraction.MAPPER.createArrayNode();
		for (final Integer id : this.uploaded)
		{
			final Adaptation d = Records.byId(this.dataset, IngestionPaths.DOCUMENT, id.intValue());
			if (d == null)
			{
				continue;
			}
			final ObjectNode o = list.addObject();
			o.put("id", id.intValue());
			// plain values: the page's script inserts them as text
			o.put("name", Records.str(d, "fileName"));
			final String typeName = Records.str(d, "typeName");
			o.put("type", typeName == null ? "finding out…" : typeName + (Records.bool(d, "typeDetected") ? " (found by the module)" : ""));
			o.put("status", Records.str(d, "status"));
			o.put("statusLabel", Html.statusWord(Records.str(d, "status")));
			o.put("message", "FAILED".equals(Records.str(d, "status")) ? Records.clip(Records.str(d, "message"), 300) : "");
		}
		pResponse.getWriter().add(list.toString());
	}

	private UserServiceEventOutcome openDocument(final UserServiceEventContext pContext)
	{
		if (this.open == null)
		{
			return null;
		}
		final Adaptation d = Records.byId(this.dataset, IngestionPaths.DOCUMENT, this.open.intValue());
		this.open = null;
		return d == null ? null : UserServiceNext.nextService(ServiceKey.forModuleServiceName(IngestionPaths.MODULE_NAME, ReviewService.NAME), d);
	}

	@Override
	public void validate(final UserServiceValidateContext<S> pContext)
	{
		// nothing to validate: each file is checked when read
	}

	@Override
	public UserServiceEventOutcome processEventOutcome(final UserServiceProcessEventOutcomeContext<S> pContext, final UserServiceEventOutcome pOutcome)
	{
		return pOutcome;
	}
}
