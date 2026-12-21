package com.on.ebx.multimodalingestion;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The two pure halves of an extraction: the field list sent to the ebx-connectors document engine (operation
 * {@code extract} of a {@code documents} connection), and the reading of the item it answers. No EBX type: tested offline.
 *
 * <p>The engine's item (ebx-connectors DocumentExtraction): one top-level value per field found, {@code _confidence}
 * (confidence kept, capped at 0.99, at 0.5 when the quoted words are not in the text, at 0.7 for an image),
 * {@code _evidence} (page, snippet, verified, confidence as the model said it), {@code _sources}, {@code _proposed},
 * {@code pages}, {@code document}, and {@code note} or {@code readBy} in special cases.
 */
public final class Extraction
{
	static final ObjectMapper MAPPER = new ObjectMapper();

	/** One field as the AI is asked for it: a field of the document type in one language. */
	public static final class Asked
	{
		public final FieldSpec spec;
		public final String language;
		public final String aiName;

		Asked(final FieldSpec pSpec, final String pLanguage)
		{
			this.spec = pSpec;
			this.language = pLanguage;
			this.aiName = pSpec.aiName(pLanguage);
		}
	}

	/** One value read from the document. */
	public static final class Found
	{
		public String value;
		/** Confidence kept by the engine, 0 to 0.99. */
		public double confidence;
		public int page;
		public String quote;
		public boolean verified;
		/** True when read without AI (the module's own reader): never pre-accepted. */
		public boolean withoutAi;
		/** True when taken from a fillable form field or a structured file (XML, JSON, CSV): exact, not interpreted. */
		public boolean exact;
	}

	/** What the engine answered for one document. */
	public static final class Result
	{
		public final Map<String, Found> values = new LinkedHashMap<>();
		public int pages;
		/** True when the document was an image or a PDF without text, read by the model itself (nothing could check the words). */
		public boolean readFromImage;
		/** A remark of the engine (text cut, no text layer...), or null. */
		public String note;
	}

	private Extraction()
	{
	}

	/** The fields to ask for, in order: each included field once, a translatable one once per language of the document type. */
	public static List<Asked> asked(final List<FieldSpec> pFields, final List<String> pLanguages)
	{
		final List<Asked> out = new ArrayList<>();
		for (final FieldSpec f : pFields)
		{
			if (!f.included)
			{
				continue;
			}
			for (final String language : f.languages(pLanguages))
			{
				out.add(new Asked(f, language));
			}
		}
		return out;
	}

	/** The {@code fields} input of {@code extract}: a JSON array of {name, description, type}. */
	public static String fieldsJson(final List<Asked> pAsked)
	{
		final ArrayNode array = Extraction.MAPPER.createArrayNode();
		for (final Asked a : pAsked)
		{
			final ObjectNode f = array.addObject();
			f.put("name", a.aiName);
			f.put("description", Extraction.describe(a));
			f.put("type", Extraction.type(a.spec));
		}
		return array.toString();
	}

	/** What the AI is told about a field: its label, the hint, the unit, the language and the allowed values. */
	static String describe(final Asked pAsked)
	{
		final FieldSpec f = pAsked.spec;
		final StringBuilder b = new StringBuilder(f.label == null ? f.name : f.label);
		if (f.hint != null && !f.hint.trim().isEmpty())
		{
			b.append(". ").append(f.hint.trim());
		}
		if (f.unit != null && !f.unit.trim().isEmpty())
		{
			b.append(". In ").append(f.unit.trim()).append(", without the unit");
		}
		if (pAsked.language != null && !pAsked.language.isEmpty())
		{
			b.append(". In ").append(Extraction.languageName(pAsked.language)).append(" only, as the document states it; leave it out if the document gives no ")
				.append(Extraction.languageName(pAsked.language)).append(" text");
		}
		if (f.dataType == FieldSpec.DataType.OPTION && !f.options.isEmpty())
		{
			b.append(". One of these codes: ");
			boolean first = true;
			for (final Map.Entry<String, String> o : f.options.entrySet())
			{
				b.append(first ? "" : "; ").append(o.getKey());
				if (!o.getValue().equals(o.getKey()))
				{
					b.append(" (").append(o.getValue()).append(')');
				}
				first = false;
			}
		}
		final String text = b.toString().replace('\n', ' ');
		return text.length() > 600 ? text.substring(0, 600) : text;
	}

	static String type(final FieldSpec pField)
	{
		switch (pField.dataType)
		{
			case NUMBER:
				return "decimal";
			case INTEGER:
				return "integer";
			case BOOLEAN:
				return "boolean";
			case DATE:
				return "date";
			case OPTION:
				return "code";
			default:
				return "text";
		}
	}

	static String languageName(final String pTag)
	{
		final Locale l = Locale.forLanguageTag(pTag);
		final String name = l.getDisplayLanguage(Locale.ENGLISH);
		return name == null || name.isEmpty() ? pTag : name;
	}

	/** The inputs of {@code extract} for an uploaded document, as ebx-connectors reads them (strings). */
	public static Map<String, String> inputs(final String pFileName, final byte[] pContent, final List<Asked> pAsked, final double pThreshold)
	{
		final Map<String, String> inputs = new LinkedHashMap<>();
		inputs.put("name", pFileName);
		inputs.put("content", java.util.Base64.getEncoder().encodeToString(pContent));
		inputs.put("fields", Extraction.fieldsJson(pAsked));
		inputs.put("threshold", String.valueOf(pThreshold));
		return inputs;
	}

	/**
	 * The model and token counts of an answer, when ebx-connectors reports them ({@code model}, {@code inputTokens},
	 * {@code outputTokens} in the item); empty until it does.
	 */
	public static Map<String, Object> usage(final JsonNode pItem)
	{
		final Map<String, Object> usage = new LinkedHashMap<>();
		if (pItem == null)
		{
			return usage;
		}
		final String model = pItem.path("model").asText("").trim();
		if (!model.isEmpty())
		{
			usage.put("model", model.length() > 120 ? model.substring(0, 120) : model);
		}
		for (final String name : new String[] { "inputTokens", "outputTokens" })
		{
			final JsonNode n = pItem.path(name);
			if (n.isIntegralNumber() && n.asLong() >= 0 && n.asLong() <= Integer.MAX_VALUE)
			{
				usage.put(name, Integer.valueOf(n.asInt()));
			}
		}
		return usage;
	}

	/** Reads the engine's item (the {@code document} of {@code connectors_call}'s answer). */
	public static Result read(final JsonNode pItem, final List<Asked> pAsked)
	{
		final Result result = new Result();
		if (pItem == null || !pItem.isObject())
		{
			return result;
		}
		result.pages = pItem.path("pages").asInt(0);
		result.readFromImage = pItem.hasNonNull("readBy");
		result.note = pItem.hasNonNull("note") ? pItem.get("note").asText() : null;
		final JsonNode confidence = pItem.path("_confidence");
		final JsonNode evidence = pItem.path("_evidence");
		for (final Asked a : pAsked)
		{
			final JsonNode value = pItem.get(a.aiName);
			if (value == null || value.isNull())
			{
				continue;
			}
			final String text = value.isTextual() ? value.asText() : value.toString();
			if (text.trim().isEmpty())
			{
				continue;
			}
			final Found f = new Found();
			f.value = text.trim();
			f.confidence = Math.max(0, Math.min(0.99, confidence.path(a.aiName).asDouble(0)));
			final JsonNode proof = evidence.path(a.aiName);
			f.page = proof.path("page").asInt(0);
			f.quote = proof.path("snippet").asText("").trim();
			f.verified = proof.path("verified").asBoolean(false);
			result.values.put(a.aiName, f);
		}
		return result;
	}
}
