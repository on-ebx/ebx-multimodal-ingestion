package com.on.ebx.multimodalingestion;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Calls the ebx-connectors document engine: the MCP tool {@code connectors_call}, operation {@code extract} of a
 * {@code documents} connection, as one JSON-RPC message. How the message travels is a {@link Transport}: in EBX the in-JVM
 * bridge of ebx-connectors ({@link ConnectorsBridge}); in tests a stand-in. Nothing here is EBX-specific.
 *
 * <p>The answer of {@code connectors_call} is {@code {connector, operation, durationMs, document}} where {@code document} is
 * the engine's item; a refusal is turned into a {@link Failure} that says in plain words what to do.
 */
public final class ConnectorsClient
{
	/** How one JSON-RPC message reaches ebx-connectors and comes back. */
	public interface Transport
	{
		String exchange(String pMessage) throws Failure;
	}

	/** Why a document could not be read, in words for the person who uploaded it and for the administrator. */
	public static final class Failure extends Exception
	{
		private static final long serialVersionUID = 1L;

		public enum Kind
		{
			/** ebx-connectors is not deployed, or its in-JVM bridge is off. */
			NOT_INSTALLED,
			/** The documents function of ebx-connectors is closed on this server (-Debx.connectors.preview). */
			CLOSED,
			/** No documents connection with the configured name, or it names no AI model. */
			NOT_SET_UP,
			/** The engine refused or failed on this document (unreadable file, model error, time limit). */
			DOCUMENT,
		}

		public final Kind kind;

		public Failure(final Kind pKind, final String pMessage)
		{
			super(pMessage);
			this.kind = pKind;
		}
	}

	private static final AtomicLong IDS = new AtomicLong();

	private final Transport transport;

	public ConnectorsClient(final Transport pTransport)
	{
		this.transport = pTransport;
	}

	/** Extracts the fields of one document; answers the engine's item. */
	public JsonNode extract(final String pConnection, final Map<String, String> pInputs) throws Failure
	{
		final ObjectNode message = Extraction.MAPPER.createObjectNode();
		message.put("jsonrpc", "2.0");
		message.put("id", ConnectorsClient.IDS.incrementAndGet());
		message.put("method", "tools/call");
		final ObjectNode params = message.putObject("params");
		params.put("name", "connectors_call");
		final ObjectNode args = params.putObject("arguments");
		args.put("connector", pConnection);
		args.put("operation", "extract");
		final ObjectNode inputs = Extraction.MAPPER.createObjectNode();
		pInputs.forEach(inputs::put);
		args.put("inputs", inputs.toString());
		final String answer = this.transport.exchange(message.toString());
		return ConnectorsClient.read(answer, pConnection);
	}

	/** Reads a JSON-RPC answer of {@code connectors_call}; answers its {@code document}. */
	static JsonNode read(final String pAnswer, final String pConnection) throws Failure
	{
		final JsonNode root;
		try
		{
			root = Extraction.MAPPER.readTree(pAnswer == null ? "" : pAnswer);
		}
		catch (final Exception ex)
		{
			throw new Failure(Failure.Kind.DOCUMENT, "ebx-connectors gave an answer that could not be read.");
		}
		if (root == null || root.isMissingNode())
		{
			throw new Failure(Failure.Kind.DOCUMENT, "ebx-connectors gave no answer.");
		}
		if (root.has("error"))
		{
			throw ConnectorsClient.classify(root.path("error").path("message").asText(""), pConnection);
		}
		final JsonNode result = root.path("result");
		JsonNode data = result.path("structuredContent");
		if (data.isMissingNode() || data.isNull())
		{
			// older servers: the data as text in the first content block
			final String text = result.path("content").path(0).path("text").asText("");
			try
			{
				data = text.isEmpty() ? null : Extraction.MAPPER.readTree(text);
			}
			catch (final Exception ex)
			{
				throw ConnectorsClient.classify(text, pConnection);
			}
		}
		if (data == null || data.isMissingNode())
		{
			throw new Failure(Failure.Kind.DOCUMENT, "ebx-connectors gave no result.");
		}
		if (data.has("error") || result.path("isError").asBoolean(false))
		{
			final JsonNode e = data.path("error");
			throw ConnectorsClient.classify(e.isTextual() ? e.asText() : e.isMissingNode() ? data.toString() : e.path("message").asText(e.toString()), pConnection);
		}
		final JsonNode document = data.path("document");
		if (!document.isObject())
		{
			throw new Failure(Failure.Kind.DOCUMENT, "ebx-connectors answered without a reading of the document.");
		}
		return document;
	}

	/** A refusal of ebx-connectors, in plain words, with what to do. */
	static Failure classify(final String pMessage, final String pConnection)
	{
		final String m = pMessage == null ? "" : pMessage;
		if (m.contains("CN-PREVIEW-CLOSED"))
		{
			return new Failure(Failure.Kind.CLOSED, "Document reading is switched off on this server. The administrator adds the word documents to the "
				+ "start option -Debx.connectors.preview and restarts EBX.");
		}
		if (m.contains("llm.connector"))
		{
			return new Failure(Failure.Kind.NOT_SET_UP, "The connection “" + pConnection + "” of ebx-connectors has no AI model. An administrator sets its "
				+ "property llm.connector to a language-model connection.");
		}
		final String lower = m.toLowerCase(java.util.Locale.ROOT);
		if (lower.contains("unknown connector") || lower.contains("no connector") || lower.contains("not found") && lower.contains(pConnection.toLowerCase(java.util.Locale.ROOT)))
		{
			return new Failure(Failure.Kind.NOT_SET_UP, "ebx-connectors has no connection named “" + pConnection + "”. An administrator creates it (type "
				+ "documents) or changes the setting Documents connection of Multimodal Ingestion.");
		}
		if (lower.contains("mcp endpoint is disabled") || lower.contains("an ebx session is required"))
		{
			return new Failure(Failure.Kind.NOT_INSTALLED, "The link to ebx-connectors is switched off on this server (ebx.connectors.mcp).");
		}
		return new Failure(Failure.Kind.DOCUMENT, m.isEmpty() ? "ebx-connectors could not read the document." : m);
	}
}
