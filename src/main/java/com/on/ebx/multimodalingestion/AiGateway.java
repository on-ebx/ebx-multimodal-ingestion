package com.on.ebx.multimodalingestion;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.on.ebx.multimodalingestion.local.LocalContent;
import com.on.ebx.multimodalingestion.local.LocalReader;
import com.onwbp.adaptation.Adaptation;
import com.orchestranetworks.service.Session;

/**
 * The only way out to an AI model. Every call:
 * <ol>
 * <li>sends what {@link AiPolicy} allows: the whole file, or only its text with identifiers masked ({@link Masking});</li>
 * <li>is recorded in the AI calls table <em>before</em> anything is sent: if the record cannot be written, nothing is sent;</li>
 * <li>has its outcome, duration and number of values found added to that record afterwards.</li>
 * </ol>
 * The answer of a masked call has its placeholders replaced by the real values, and the page of each value found again in
 * the document's own text, so the steward sees the same review as for a whole file.
 */
final class AiGateway
{
	/** Reading the values, or choosing the document type. */
	enum Purpose
	{
		EXTRACT, CLASSIFY
	}

	/** Who and what a call is for. */
	static final class Call
	{
		final Session session;
		final Adaptation dataset;
		final Adaptation document;
		final Purpose purpose;
		final String typeName;
		final String connection;
		final int seconds;

		Call(final Session pSession, final Adaptation pDataset, final Adaptation pDocument, final Purpose pPurpose, final String pTypeName,
			final String pConnection, final int pSeconds)
		{
			this.session = pSession;
			this.dataset = pDataset;
			this.document = pDocument;
			this.purpose = pPurpose;
			this.typeName = pTypeName;
			this.connection = pConnection;
			this.seconds = pSeconds;
		}
	}

	/** Put before a masked text: without it, models tend to leave a field empty when they see a placeholder. */
	static final String PLACEHOLDER_NOTE = "Note: for privacy, identifiers in this document were replaced by placeholders such as [ID-1], [EMAIL-1], "
		+ "[PHONE-1], [IBAN-1], [CARD-1] or [NUMBER-1]. A placeholder stands for the real value: when a field's value is a placeholder, answer the "
		+ "placeholder exactly as written.\n\n";

	private AiGateway()
	{
	}

	/**
	 * Asks the AI for the fields of a document, within the level allowed. A refusal of the policy (no text to send in masked
	 * mode), of the record, or of ebx-connectors is a {@link ConnectorsClient.Failure} whose message says why.
	 */
	static Extraction.Result extract(final Call pCall, final AiPolicy.Level pLevel, final byte[] pContent, final String pFileName,
		final List<Extraction.Asked> pAsked, final double pThreshold) throws ConnectorsClient.Failure
	{
		if (pLevel == AiPolicy.Level.NONE)
		{
			throw new IllegalStateException("AI is not allowed for this document");
		}
		final int documentId = Records.intOf(pCall.document, "id");
		final String nameSent;
		final byte[] sent;
		LocalContent local = null;
		Masking.Masked masked = null;
		if (pLevel == AiPolicy.Level.TEXT_MASKED)
		{
			try
			{
				local = LocalReader.content(pContent, pFileName, Math.min(pCall.seconds, 60));
			}
			catch (final LocalReader.Refused ex)
			{
				throw new ConnectorsClient.Failure(ConnectorsClient.Failure.Kind.DOCUMENT, "Only the masked text of this document may go to the AI, and "
					+ "its text could not be taken out on this server (" + ex.getMessage() + ").");
			}
			if (local.allText().trim().isEmpty())
			{
				throw new ConnectorsClient.Failure(ConnectorsClient.Failure.Kind.DOCUMENT, "Only the masked text of this document may go to the AI, and "
					+ "it has no text (a scan or a photo): nothing was sent.");
			}
			masked = Masking.mask(AiGateway.withPages(local.pages));
			if (masked.count() > 0)
			{
				masked = masked.withPreamble(AiGateway.PLACEHOLDER_NOTE);
			}
			nameSent = "document-" + documentId + ".txt";
			sent = masked.text.getBytes(StandardCharsets.UTF_8);
		}
		else
		{
			nameSent = pFileName;
			sent = pContent;
		}
		final int callId = AiGateway.record(pCall, documentId, pLevel, sent.length, local == null ? null : Integer.valueOf(local.pages.size()),
			masked == null ? null : Integer.valueOf(masked.count()), pAsked.size());
		final long started = System.currentTimeMillis();
		final JsonNode item;
		try
		{
			item = new ConnectorsClient(new ConnectorsBridge(pCall.session, pCall.seconds)).extract(pCall.connection,
				Extraction.inputs(nameSent, sent, pAsked, pThreshold));
		}
		catch (final ConnectorsClient.Failure f)
		{
			AiGateway.close(pCall, callId, "FAILED", started, new LinkedHashMap<>(), f.getMessage());
			throw f;
		}
		final Extraction.Result result = Extraction.read(item, pAsked);
		if (masked != null)
		{
			AiGateway.unmask(result, masked, local);
		}
		final Map<String, Object> usage = Extraction.usage(item);
		usage.put("valuesFound", Integer.valueOf(result.values.size()));
		AiGateway.close(pCall, callId, "OK", started, usage, null);
		return result;
	}

	/** The text of each page, marked, so the model can still say on which page a value is. */
	static String withPages(final List<String> pPages)
	{
		if (pPages.size() <= 1)
		{
			return pPages.isEmpty() ? "" : pPages.get(0);
		}
		final StringBuilder text = new StringBuilder();
		for (int i = 0; i < pPages.size(); i++)
		{
			text.append("=== Page ").append(i + 1).append(" ===\n").append(pPages.get(i)).append('\n');
		}
		return text.toString();
	}

	/** Puts the real values back, and finds each quote's page in the document's own text. */
	static void unmask(final Extraction.Result pResult, final Masking.Masked pMasked, final LocalContent pLocal)
	{
		for (final Extraction.Found f : pResult.values.values())
		{
			f.value = pMasked.unmask(f.value);
			f.quote = pMasked.unmask(f.quote);
			final int page = AiGateway.pageOf(f.quote, pLocal.pages);
			if (page > 0)
			{
				f.page = page;
			}
		}
		pResult.pages = pLocal.pages.size();
		pResult.readFromImage = false;
		if (pMasked.count() > 0)
		{
			final String more = pMasked.count() + " identifier(s) were replaced by placeholders before sending, and put back here.";
			pResult.note = pResult.note == null ? more : pResult.note + " " + more;
		}
	}

	static int pageOf(final String pQuote, final List<String> pPages)
	{
		if (pQuote == null || pQuote.trim().isEmpty())
		{
			return 0;
		}
		final String wanted = AiGateway.flat(pQuote);
		for (int i = 0; i < pPages.size(); i++)
		{
			if (AiGateway.flat(pPages.get(i)).contains(wanted))
			{
				return i + 1;
			}
		}
		return 0;
	}

	private static String flat(final String pText)
	{
		return pText.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	/** Writes the call before it is made; no record, no call. */
	private static int record(final Call pCall, final int pDocument, final AiPolicy.Level pLevel, final int pBytes, final Integer pPages,
		final Integer pMasked, final int pAsked) throws ConnectorsClient.Failure
	{
		final Map<String, Object> row = new LinkedHashMap<>();
		row.put("document", Integer.valueOf(pDocument));
		row.put("fileName", Records.clip(Records.str(pCall.document, "fileName"), 250));
		row.put("documentType", pCall.typeName == null ? null : Records.clip(pCall.typeName, 120));
		row.put("purpose", pCall.purpose.name());
		final String by = Records.str(pCall.document, "requestedBy");
		row.put("requestedBy", Records.clip(by == null ? Records.str(pCall.document, "uploadedBy") : by, 120));
		row.put("calledOn", new Date());
		row.put("connection", Records.clip(pCall.connection, 120));
		row.put("sent", pLevel.name());
		row.put("bytesSent", Integer.valueOf(pBytes));
		row.put("pages", pPages);
		row.put("maskedValues", pMasked);
		row.put("fieldsAsked", Integer.valueOf(pAsked));
		final int[] id = new int[1];
		try
		{
			Records.write(pCall.session, pCall.dataset, c -> id[0] = Records.intOf(Records.create(c, pCall.dataset, IngestionPaths.AI_CALL, row), "id"));
		}
		catch (final Exception ex)
		{
			ModuleLog.get().error("[multimodal-ingestion] AI call of document " + pDocument + " not recorded, so not made", ex);
			throw new ConnectorsClient.Failure(ConnectorsClient.Failure.Kind.DOCUMENT, "The call to the AI could not be recorded, so nothing was sent.");
		}
		return id[0];
	}

	private static void close(final Call pCall, final int pCallId, final String pOutcome, final long pStarted, final Map<String, Object> pMore,
		final String pMessage)
	{
		final Map<String, Object> v = new LinkedHashMap<>(pMore);
		v.put("outcome", pOutcome);
		v.put("durationMs", Integer.valueOf((int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - pStarted)));
		v.put("message", pMessage == null ? null : Records.clip(pMessage, 2000));
		try
		{
			Records.write(pCall.session, pCall.dataset, c -> Records.modify(c, Records.byId(pCall.dataset, IngestionPaths.AI_CALL, pCallId), v));
		}
		catch (final Exception ex)
		{
			// the call is recorded as made; only its outcome is missing
			ModuleLog.get().warn("[multimodal-ingestion] outcome of AI call " + pCallId + " not recorded: " + ex.getMessage());
		}
	}
}
