package com.on.ebx.multimodalingestion;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * One document, several records: a document whose table of lines (a quote and its lines, an order and its items) gives
 * one record per line in a table of its own, linked to the record of the document.
 *
 * <p>The lines are asked of the AI in the same call as the other fields, as one more field whose value is a JSON array of
 * objects, one per line, keyed by the line fields' names. Each line becomes a record proposed of its own, reviewed like any
 * other, and approved after the record it belongs to, with its link to it. Pure Java: the parsing is tested offline.
 */
public final class Lines
{
	/** The name of the extra field asked of the AI. */
	public static final String FIELD = "documentLines";

	/** At most this many lines are proposed from one document. */
	public static final int MAX_LINES = 200;

	/** The confidence given to a line value: the AI gives none per cell, so every line value is checked. */
	static final double CONFIDENCE = 0.8;

	private Lines()
	{
	}

	/** The extra field that asks the AI for the lines, described by the line fields. */
	public static FieldSpec field(final List<FieldSpec> pLineFields)
	{
		final FieldSpec lines = new FieldSpec(Lines.FIELD, "Lines of the document's table", FieldSpec.DataType.TEXT, "lines:");
		final StringBuilder hint = new StringBuilder("Every line of the document's main table of items, in order, as a JSON array with one object per "
			+ "line and these keys: ");
		boolean first = true;
		for (final FieldSpec f : pLineFields)
		{
			hint.append(first ? "" : ", ").append(f.name).append(" (").append(f.label == null ? f.name : f.label)
				.append(f.hint == null ? "" : ": " + f.hint).append(')');
			first = false;
		}
		hint.append(". Numbers without currency symbol or thousands separator, with a dot as decimal separator. Leave out totals and empty lines.");
		lines.hint = hint.toString();
		return lines;
	}

	/**
	 * The lines of an answer: one map per line, from line field name to its value as text; only the names of the line
	 * fields are kept. Anything that is not a JSON array of objects gives no line.
	 */
	public static List<Map<String, String>> parse(final String pAnswer, final List<FieldSpec> pLineFields)
	{
		final List<Map<String, String>> out = new ArrayList<>();
		if (pAnswer == null || pAnswer.trim().isEmpty())
		{
			return out;
		}
		final JsonNode root;
		try
		{
			root = Extraction.MAPPER.readTree(pAnswer.trim());
		}
		catch (final Exception ex)
		{
			return out;
		}
		final JsonNode array = root != null && root.isObject() && root.size() == 1 && root.elements().next().isArray() ? root.elements().next() : root;
		if (array == null || !array.isArray())
		{
			return out;
		}
		for (final JsonNode line : array)
		{
			if (!line.isObject() || out.size() >= Lines.MAX_LINES)
			{
				continue;
			}
			final Map<String, String> values = new LinkedHashMap<>();
			for (final FieldSpec f : pLineFields)
			{
				final JsonNode v = Lines.value(line, f.name);
				if (v != null && !v.isNull() && !v.isContainerNode())
				{
					final String text = v.isNumber() ? v.decimalValue().stripTrailingZeros().toPlainString() : v.asText().trim();
					if (!text.isEmpty())
					{
						values.put(f.name, text);
					}
				}
			}
			if (!values.isEmpty())
			{
				out.add(values);
			}
		}
		return out;
	}

	/** A key of a line, matched without regard to case. */
	private static JsonNode value(final JsonNode pLine, final String pName)
	{
		if (pLine.has(pName))
		{
			return pLine.get(pName);
		}
		for (final Iterator<String> it = pLine.fieldNames(); it.hasNext();)
		{
			final String key = it.next();
			if (key.equalsIgnoreCase(pName))
			{
				return pLine.get(key);
			}
		}
		return null;
	}

	/** The confidence stored on a line value. */
	static BigDecimal confidence()
	{
		return BigDecimal.valueOf(Lines.CONFIDENCE);
	}
}
