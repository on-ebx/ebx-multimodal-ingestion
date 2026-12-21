package com.on.ebx.multimodalingestion;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.on.ebx.multimodalingestion.local.LocalReader;
import com.onwbp.adaptation.Adaptation;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.service.LoggingCategory;
import com.orchestranetworks.service.Session;

/**
 * Reads documents in the background: one document at a time per worker (two workers), each through the ebx-connectors
 * document engine, then writes what was found as a record proposed (Draft) with one value per field and language
 * (DraftValue), every field listed even when nothing was found, so the steward can type a missing value.
 *
 * <p>A value the AI is at least as sure of as the threshold starts as Accepted; others start as To check. Nothing is
 * written to the target here: that happens only at approval, with the steward's session ({@link Approval}).
 *
 * <p>Runs with the module's system session, started at repository startup; documents left "Reading" by a previous run of
 * the server are read again at the next start.
 */
final class Reader
{
	private static ExecutorService pool;
	private static Session session;
	private static Repository repository;
	private static final Set<Integer> QUEUED = ConcurrentHashMap.newKeySet();

	private Reader()
	{
	}

	static synchronized void start(final Repository pRepository, final Session pSystemSession, final LoggingCategory pLog)
	{
		Reader.repository = pRepository;
		Reader.session = pSystemSession;
		if (Reader.pool == null)
		{
			Reader.pool = Executors.newFixedThreadPool(2, r -> {
				final Thread t = new Thread(r, "ebx-multimodal-ingestion-reader");
				t.setDaemon(true);
				return t;
			});
		}
		final Adaptation dataset = IngestionPaths.dataset(pRepository);
		if (dataset == null)
		{
			return;
		}
		int again = 0;
		for (final Adaptation d : Records.select(dataset, IngestionPaths.DOCUMENT, "./status='READING' or ./status='RECEIVED'"))
		{
			Reader.queue(Records.intOf(d, "id"));
			again++;
		}
		if (again > 0)
		{
			pLog.info("[multimodal-ingestion] " + again + " document(s) left unread by the previous run queued again");
		}
	}

	static synchronized void stop()
	{
		if (Reader.pool != null)
		{
			Reader.pool.shutdownNow();
			Reader.pool = null;
		}
		Reader.QUEUED.clear();
		ConnectorsBridge.stop();
	}

	/** Whether a document is waiting or being read. */
	static boolean busy(final int pDocument)
	{
		return Reader.QUEUED.contains(Integer.valueOf(pDocument));
	}

	/** Queues a document for reading (once). */
	static synchronized void queue(final int pDocument)
	{
		if (Reader.pool == null || !Reader.QUEUED.add(Integer.valueOf(pDocument)))
		{
			return;
		}
		Reader.pool.submit(() -> {
			try
			{
				Reader.read(pDocument);
			}
			catch (final Throwable t)
			{
				ModuleLog.get().error("[multimodal-ingestion] document " + pDocument + " not read", t);
			}
			finally
			{
				Reader.QUEUED.remove(Integer.valueOf(pDocument));
			}
		});
	}

	/** The system session (for the module's own writes from user services). */
	static Session systemSession()
	{
		if (Reader.session == null)
		{
			throw new IllegalStateException("Multimodal Ingestion did not start correctly on this server: see multimodal-ingestion.log in the EBX home.");
		}
		return Reader.session;
	}

	private static void read(final int pDocument) throws Exception
	{
		final Adaptation dataset = IngestionPaths.dataset(Reader.repository);
		final Adaptation document = dataset == null ? null : Records.byId(dataset, IngestionPaths.DOCUMENT, pDocument);
		if (document == null)
		{
			return;
		}
		final long started = System.currentTimeMillis();
		Reader.status(dataset, document, "READING", null, null);
		final byte[] content;
		try
		{
			content = IngestionPaths.files().read(Records.str(document, "storedFile"));
		}
		catch (final java.io.IOException ex)
		{
			Reader.status(dataset, document, "FAILED", "The stored file could not be read: " + ex.getMessage(), null);
			return;
		}
		final String connection = Reader.setting(dataset, "documentsConnection", "Documents");
		final int timeout = Reader.intSetting(dataset, "timeoutSeconds", 300);
		final String mode = Reader.setting(dataset, "readingMode", "AUTO");
		final String fileName = Records.str(document, "fileName");
		final DocumentFiles.Format format = DocumentFiles.Format.ofCode(Records.str(document, "format"));
		Adaptation type = Records.follow(document, "type", IngestionPaths.DOCUMENT_TYPE);
		if (type == null && Records.str(document, "type") == null)
		{
			// no type given at upload: work it out
			final List<Adaptation> candidates = DocumentTypes.candidates(dataset, Records.str(document, "candidateTypes"));
			final Adaptation sameFile = Reuse.earlierType(dataset, document, candidates);
			final TypeDetector.Choice choice = sameFile != null ? new TypeDetector.Choice(sameFile, "an identical file was read as this type")
				: TypeDetector.choose(candidates, content, fileName, format, AiPolicy.forDetection(dataset, document, candidates),
					new AiGateway.Call(Reader.session, dataset, document, AiGateway.Purpose.CLASSIFY, null, connection, timeout));
			if (choice.type == null)
			{
				Reader.status(dataset, document, "FAILED", choice.how, null);
				return;
			}
			type = choice.type;
			final Map<String, Object> t = new LinkedHashMap<>();
			t.put("type", Records.id(type));
			t.put("typeName", Records.clip(Records.str(type, "name"), 120));
			t.put("typeDetected", Boolean.valueOf(candidates.size() > 1)); // one candidate: nothing was guessed
			Records.write(Reader.session, dataset, c -> Records.modify(c, Records.byId(dataset, IngestionPaths.DOCUMENT, pDocument), t));
			ModuleLog.get().info("[multimodal-ingestion] document " + pDocument + " is a " + Records.str(type, "name") + ": " + choice.how);
		}
		if (type == null)
		{
			Reader.status(dataset, document, "FAILED", "The document type of this document no longer exists.", null);
			return;
		}
		final Target target;
		try
		{
			target = Target.of(type);
		}
		catch (final Target.TargetException ex)
		{
			Reader.status(dataset, document, "FAILED", ex.getMessage(), null);
			return;
		}
		final List<FieldSpec> fields = target.fields();
		final List<Extraction.Asked> asked = Extraction.asked(fields, target.languages);
		if (asked.isEmpty())
		{
			Reader.status(dataset, document, "FAILED", "The document type “" + Records.str(type, "name") + "” has no field to read. An administrator "
				+ "opens the document type and uses Fill in the fields.", null);
			return;
		}
		// one document, several records: the lines of its table, read as another document type
		final Adaptation linesType = Records.follow(type, "linesType", IngestionPaths.DOCUMENT_TYPE);
		Target linesTarget = null;
		List<FieldSpec> lineFields = new ArrayList<>();
		if (linesType != null)
		{
			try
			{
				linesTarget = Target.of(linesType);
				lineFields = Reader.lineFields(linesTarget, Records.str(type, "linesLink"));
			}
			catch (final Target.TargetException ex)
			{
				ModuleLog.get().warn("[multimodal-ingestion] lines of document " + pDocument + " not read: " + ex.getMessage());
			}
		}
		final Extraction.Asked linesAsked = lineFields.isEmpty() ? null
			: Extraction.asked(java.util.Collections.singletonList(Lines.field(lineFields)), java.util.Collections.singletonList("en-US")).get(0);
		final List<Extraction.Asked> askedAi = new ArrayList<>(asked);
		if (linesAsked != null)
		{
			askedAi.add(linesAsked);
		}
		final double threshold = Reader.threshold(dataset, type);
		final boolean aiTakesIt = format == null || format.aiReads;
		if ("AI_ONLY".equals(mode) && !aiTakesIt && Reader.policyAllowsAi(dataset, document, type))
		{
			Reader.status(dataset, document, "FAILED", "The AI does not read " + format.code().toUpperCase(java.util.Locale.ROOT) + " files, and the setting "
				+ "“How documents are read” is “With AI only”. Choose another setting to read them without AI.", null);
			return;
		}
		final AiPolicy.Decision policy = AiPolicy.forReading(dataset, document, type);
		Extraction.Result result = null;
		String aiProblem = null;
		final Reuse.Found reused = policy.mayUseAi() && aiTakesIt && linesAsked == null ? Reuse.earlier(dataset, document, type, target, asked, policy.level)
			: null;
		if (reused != null)
		{
			result = reused.result;
			result.note = "The same file was read with AI as document " + reused.document + ": that reading is reused, with no new AI call.";
			ModuleLog.get().info("[multimodal-ingestion] document " + pDocument + " is identical to document " + reused.document + ": reading reused");
		}
		else if (policy.mayUseAi() && aiTakesIt)
		{
			final String typeConnection = Records.str(type, "aiConnection");
			try
			{
				result = AiGateway.extract(new AiGateway.Call(Reader.session, dataset, document, AiGateway.Purpose.EXTRACT, Records.str(type, "name"),
					typeConnection == null || typeConnection.trim().isEmpty() ? connection : typeConnection.trim(), timeout), policy.level, content, fileName,
					askedAi, threshold);
				if (policy.reason != null)
				{
					result.note = result.note == null ? policy.reason : policy.reason + " " + result.note;
				}
			}
			catch (final ConnectorsClient.Failure f)
			{
				ModuleLog.get().warn("[multimodal-ingestion] document " + pDocument + " not read by AI (" + f.kind + "): " + f.getMessage());
				if ("AI_ONLY".equals(mode))
				{
					Reader.status(dataset, document, "FAILED", f.getMessage(), null);
					return;
				}
				aiProblem = f.getMessage();
			}
		}
		final Extraction.Found linesFound = result == null || linesAsked == null ? null : result.values.remove(linesAsked.aiName);
		final boolean withoutAi = result == null;
		if (result == null)
		{
			// without AI: chosen, or the AI could not read the document
			try
			{
				result = LocalReader.read(content, fileName, asked, timeout);
			}
			catch (final LocalReader.Refused ex)
			{
				Reader.status(dataset, document, "FAILED", (aiProblem == null ? "" : "The AI could not read this document (" + aiProblem + "). ")
					+ "Read without AI: " + ex.getMessage(), null);
				return;
			}
			if (aiProblem != null)
			{
				result.note = "The AI could not read this document (" + aiProblem + "), so it was read without AI. " + result.note;
			}
			else if (!policy.mayUseAi() && !"NO_AI".equals(mode))
			{
				result.note = policy.reason + " It was read without AI. " + result.note;
			}
			else if (!aiTakesIt && !"NO_AI".equals(mode))
			{
				result.note = "This kind of file is read by the module itself, not by the AI. " + result.note;
			}
		}
		else if (result.values.size() < asked.size())
		{
			Reader.addExact(result, content, fileName, asked, timeout);
		}
		final int parentDraft = Reader.propose(dataset, document, target, fields, asked, result, threshold);
		if (linesTarget != null)
		{
			final List<Map<String, String>> lines = linesFound == null ? new ArrayList<>() : Lines.parse(linesFound.value, lineFields);
			Reader.proposeLines(dataset, document, parentDraft, linesType, linesTarget, lineFields, lines);
			final String more = lines.isEmpty() ? (withoutAi ? "Lines of a table are read with AI only." : "No line was found in the document's table.")
				: lines.size() + " line(s) proposed, each to check.";
			result.note = result.note == null ? more : result.note + " " + more;
		}
		final Map<String, Object> done = new LinkedHashMap<>();
		done.put("status", "READY");
		done.put("message", Reader.outcome(result, Records.str(type, "name"), withoutAi, "NO_AI".equals(mode)));
		done.put("pages", result.pages > 0 ? Integer.valueOf(result.pages) : null);
		done.put("fromImage", Boolean.valueOf(result.readFromImage));
		done.put("readOn", new Date());
		done.put("durationMs", Integer.valueOf((int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - started)));
		Records.write(Reader.session, dataset, c -> {
			final Adaptation d = Records.byId(dataset, IngestionPaths.DOCUMENT, pDocument);
			final Map<String, Object> all = new LinkedHashMap<>(done);
			all.putAll(Summary.of(dataset, d));
			Records.modify(c, d, all);
		});
		ModuleLog.get().info("[multimodal-ingestion] document " + pDocument + " read: " + result.values.size() + " of " + asked.size() + " value(s) found");
	}

	private static boolean policyAllowsAi(final Adaptation pDataset, final Adaptation pDocument, final Adaptation pType)
	{
		return AiPolicy.forReading(pDataset, pDocument, pType).mayUseAi();
	}

	/** The message a steward reads on the document: what was found, in plain words. */
	static String outcome(final Extraction.Result pResult, final String pTypeName, final boolean pWithoutAi, final boolean pAiOff)
	{
		final StringBuilder m = new StringBuilder();
		if (pResult.values.isEmpty())
		{
			m.append("Nothing in this document matched the fields of “").append(pTypeName).append("”. Is it the right file, and the right document type? ")
				.append("A steward can change the type on the Review page and read it again.");
		}
		if (pResult.note != null)
		{
			m.append(m.length() == 0 ? "" : " ").append(pResult.note);
		}
		if (pWithoutAi && pAiOff)
		{
			m.append(" Reading with AI usually finds more: see the setting “How documents are read”.");
		}
		return m.length() == 0 ? null : m.toString().trim();
	}

	/**
	 * After an AI reading: exact values the module reads itself (fillable form fields, XML, JSON, CSV) for the fields the AI
	 * left empty. Never replaces what the AI read, and never fails the reading.
	 */
	private static void addExact(final Extraction.Result pResult, final byte[] pContent, final String pFileName, final List<Extraction.Asked> pAsked,
		final int pSeconds)
	{
		try
		{
			final Extraction.Result local = LocalReader.read(pContent, pFileName, pAsked, Math.min(pSeconds, 60));
			int added = 0;
			for (final Map.Entry<String, Extraction.Found> e : local.values.entrySet())
			{
				if (e.getValue().exact && !pResult.values.containsKey(e.getKey()))
				{
					pResult.values.put(e.getKey(), e.getValue());
					added++;
				}
			}
			if (added > 0)
			{
				final String more = added + " value(s) the AI missed were taken from the document's form fields or structure.";
				pResult.note = pResult.note == null ? more : pResult.note + " " + more;
			}
		}
		catch (final LocalReader.Refused | RuntimeException ex)
		{
			// the AI reading stands on its own
		}
	}

	/** Replaces the document's proposed record by the new reading. */
	private static int propose(final Adaptation pDataset, final Adaptation pDocument, final Target pTarget, final List<FieldSpec> pFields,
		final List<Extraction.Asked> pAsked, final Extraction.Result pResult, final double pThreshold) throws Exception
	{
		final int[] draftNumber = new int[1];
		final Map<String, String> read = new LinkedHashMap<>();
		for (final Extraction.Asked a : pAsked)
		{
			final Extraction.Found f = pResult.values.get(a.aiName);
			if (f != null)
			{
				read.putIfAbsent(a.spec.name, Values.convert(f.value, a.spec).ok() ? Values.convert(f.value, a.spec).text : f.value);
			}
		}
		final TargetRecords records = new TargetRecords(pTarget);
		final Adaptation matched = records.match(read, pFields);
		final String documentId = Records.id(pDocument);
		Records.write(Reader.session, pDataset, c -> {
			Approval.deleteDrafts(c, pDataset, documentId);
			final Map<String, Object> draft = new LinkedHashMap<>();
			draft.put("document", documentId);
			draft.put("sortOrder", Integer.valueOf(1));
			draft.put("title", Records.clip(Reader.title(read, pFields, pDocument), 250));
			draft.put("action", matched == null ? "CREATE" : "UPDATE");
			draft.put("matchedRecord", matched == null ? null : matched.getOccurrencePrimaryKey().format());
			draft.put("status", "OPEN");
			final Adaptation created = Records.create(c, pDataset, IngestionPaths.DRAFT, draft);
			final String draftId = Records.id(created);
			draftNumber[0] = Records.intOf(created, "id");
			for (final Extraction.Asked a : pAsked)
			{
				final Adaptation fieldRow = pTarget.fieldRow(a.spec.name);
				if (fieldRow == null)
				{
					continue;
				}
				final Extraction.Found f = pResult.values.get(a.aiName);
				final Map<String, Object> v = new LinkedHashMap<>();
				v.put("draft", draftId);
				v.put("field", Records.id(fieldRow));
				v.put("language", a.language == null || a.language.isEmpty() ? null : a.language);
				v.put("currentValue", records.current(matched, a.spec, a.language));
				if (f != null)
				{
					final Values.Converted conv = Values.convert(f.value, a.spec);
					v.put("proposedValue", f.value);
					v.put("finalValue", conv.ok() ? conv.text : f.value);
					v.put("confidence", BigDecimal.valueOf(Math.round(f.confidence * 100) / 100.0));
					v.put("page", f.page > 0 ? Integer.valueOf(f.page) : null);
					v.put("quote", f.quote == null || f.quote.isEmpty() ? null : f.quote);
					v.put("quoteVerified", Boolean.valueOf(f.verified));
					v.put("decision", !f.withoutAi && f.confidence >= pThreshold && conv.ok() ? "ACCEPTED" : "PENDING");
				}
				else
				{
					v.put("decision", "PENDING");
				}
				Records.create(c, pDataset, IngestionPaths.DRAFT_VALUE, v);
			}
		});
		return draftNumber[0];
	}

	/** The fields of a line: those of its document type that are read, without the link to the record it belongs to. */
	static List<FieldSpec> lineFields(final Target pLines, final String pLink)
	{
		final String link = pLink == null || pLink.trim().isEmpty() ? null
			: "field:" + (pLink.trim().startsWith("./") ? pLink.trim() : "./" + pLink.trim().replaceFirst("^/", ""));
		final List<FieldSpec> out = new ArrayList<>();
		for (final FieldSpec f : pLines.fields())
		{
			if (f.included && (link == null || !link.equals(f.target)))
			{
				out.add(f);
			}
		}
		return out;
	}

	/** One record proposed per line, each to check, approved after the record it belongs to. */
	private static void proposeLines(final Adaptation pDataset, final Adaptation pDocument, final int pParent, final Adaptation pLinesType,
		final Target pLines, final List<FieldSpec> pFields, final List<Map<String, String>> pValues) throws Exception
	{
		if (pValues.isEmpty())
		{
			return;
		}
		final String documentId = Records.id(pDocument);
		Records.write(Reader.session, pDataset, c -> {
			for (int i = 0; i < pValues.size(); i++)
			{
				final Map<String, String> line = pValues.get(i);
				final Map<String, Object> draft = new LinkedHashMap<>();
				draft.put("document", documentId);
				draft.put("sortOrder", Integer.valueOf(2 + i));
				draft.put("type", Records.id(pLinesType));
				draft.put("parent", Integer.valueOf(pParent));
				draft.put("title", Records.clip("Line " + (i + 1) + " · " + String.join(" · ", line.values()), 250));
				draft.put("action", "CREATE");
				draft.put("status", "OPEN");
				final String draftId = Records.id(Records.create(c, pDataset, IngestionPaths.DRAFT, draft));
				for (final FieldSpec f : pFields)
				{
					final Adaptation fieldRow = pLines.fieldRow(f.name);
					if (fieldRow == null)
					{
						continue;
					}
					final Map<String, Object> v = new LinkedHashMap<>();
					v.put("draft", draftId);
					v.put("field", Records.id(fieldRow));
					final String text = line.get(f.name);
					if (text != null)
					{
						final Values.Converted conv = Values.convert(text, f);
						v.put("proposedValue", text);
						v.put("finalValue", conv.ok() ? conv.text : text);
						v.put("confidence", Lines.confidence());
					}
					v.put("decision", "PENDING");
					Records.create(c, pDataset, IngestionPaths.DRAFT_VALUE, v);
				}
			}
		});
	}

	/** A title for the record proposed: the first key field read, else the first text value, else the file name. */
	static String title(final Map<String, String> pRead, final List<FieldSpec> pFields, final Adaptation pDocument)
	{
		final List<String> parts = new ArrayList<>();
		for (final FieldSpec f : pFields)
		{
			if (f.keyField && pRead.get(f.name) != null)
			{
				parts.add(pRead.get(f.name));
			}
		}
		for (final FieldSpec f : pFields)
		{
			if (parts.size() < 2 && f.dataType == FieldSpec.DataType.TEXT && !f.keyField && pRead.get(f.name) != null)
			{
				parts.add(pRead.get(f.name));
				break;
			}
		}
		return parts.isEmpty() ? Records.str(pDocument, "fileName") : String.join(" · ", parts);
	}

	static void status(final Adaptation pDataset, final Adaptation pDocument, final String pStatus, final String pMessage, final Integer pPages)
		throws Exception
	{
		final Map<String, Object> v = new LinkedHashMap<>();
		v.put("status", pStatus);
		v.put("message", pMessage);
		if (pPages != null)
		{
			v.put("pages", pPages);
		}
		final int id = Records.intOf(pDocument, "id");
		Records.write(Reader.session, pDataset, c -> Records.modify(c, Records.byId(pDataset, IngestionPaths.DOCUMENT, id), v));
	}

	static double threshold(final Adaptation pDataset, final Adaptation pType)
	{
		final Object own = pType.get(IngestionPaths.field("threshold"));
		if (own instanceof BigDecimal)
		{
			return ((BigDecimal) own).doubleValue();
		}
		final Object setting = pDataset.get(IngestionPaths.setting("autoAcceptThreshold"));
		return setting instanceof BigDecimal ? ((BigDecimal) setting).doubleValue() : 0.9;
	}

	static boolean keepDocuments(final Adaptation pDataset)
	{
		return !Boolean.FALSE.equals(pDataset.get(IngestionPaths.setting("keepDocuments")));
	}

	static String setting(final Adaptation pDataset, final String pName, final String pDefault)
	{
		final Object v = pDataset.get(IngestionPaths.setting(pName));
		return v == null || String.valueOf(v).trim().isEmpty() ? pDefault : String.valueOf(v).trim();
	}

	static int intSetting(final Adaptation pDataset, final String pName, final int pDefault)
	{
		final Object v = pDataset.get(IngestionPaths.setting(pName));
		return v instanceof Number ? ((Number) v).intValue() : pDefault;
	}
}
