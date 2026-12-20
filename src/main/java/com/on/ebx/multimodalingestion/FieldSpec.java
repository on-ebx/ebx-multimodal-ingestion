package com.on.ebx.multimodalingestion;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One field of a document type: what the AI looks for, what kind of value it is, and where the value goes. Plain Java (no
 * EBX type), so the field lists, the request to the AI and the reading of its answer are tested without a server.
 *
 * <p>{@code target} is {@code field:<path in the table>} (for example {@code field:./name}) or {@code attribute:<code>} for
 * a family attribute of the PIM.
 */
public final class FieldSpec
{
	/** Kinds of value, as in the data model (DocumentTypeField/dataType). */
	public enum DataType
	{
		TEXT, NUMBER, INTEGER, BOOLEAN, DATE, OPTION;

		public static DataType parse(final String pCode)
		{
			try
			{
				return pCode == null ? TEXT : DataType.valueOf(pCode.trim().toUpperCase(Locale.ROOT));
			}
			catch (final IllegalArgumentException ex)
			{
				return TEXT;
			}
		}
	}

	public static final String FIELD_PREFIX = "field:";
	public static final String ATTRIBUTE_PREFIX = "attribute:";

	public String name;
	public String label;
	public String hint;
	public DataType dataType = DataType.TEXT;
	/** Allowed values, code to label, in order (OPTION only). */
	public final Map<String, String> options = new LinkedHashMap<>();
	public String unit;
	public boolean translatable;
	public boolean required;
	public boolean keyField;
	public boolean included = true;
	public String target;
	public int sortOrder;

	public FieldSpec()
	{
	}

	public FieldSpec(final String pName, final String pLabel, final DataType pType, final String pTarget)
	{
		this.name = pName;
		this.label = pLabel;
		this.dataType = pType;
		this.target = pTarget;
	}

	public boolean isAttribute()
	{
		return this.target != null && this.target.startsWith(FieldSpec.ATTRIBUTE_PREFIX);
	}

	/** The path of the field in its table ({@code ./name}), or null for a PIM attribute. */
	public String fieldPath()
	{
		return this.target != null && this.target.startsWith(FieldSpec.FIELD_PREFIX) ? FieldSpec.relative(this.target.substring(FieldSpec.FIELD_PREFIX.length()))
			: null;
	}

	/** A field path relative to the record ("./id"), whatever form it was stored in ("/id" or "./id"). */
	public static String relative(final String pPath)
	{
		if (pPath == null)
		{
			return null;
		}
		final String p = pPath.trim();
		return p.startsWith("./") ? p : p.startsWith("/") ? "." + p : "./" + p;
	}

	/** The target in its normal form: field:./x or attribute:CODE. */
	public static String normalTarget(final String pTarget)
	{
		return pTarget != null && pTarget.startsWith(FieldSpec.FIELD_PREFIX) ? FieldSpec.FIELD_PREFIX + FieldSpec.relative(pTarget.substring(FieldSpec.FIELD_PREFIX.length()))
			: pTarget;
	}

	/** The code of the PIM attribute, or null for a table field. */
	public String attributeCode()
	{
		return this.isAttribute() ? this.target.substring(FieldSpec.ATTRIBUTE_PREFIX.length()) : null;
	}

	// ------------------------------------------------------------------ names

	/**
	 * A name the AI and ebx-connectors accept ({@code [A-Za-z_][A-Za-z0-9_]{0,63}}), built from a field path, an attribute code
	 * or a label: accents dropped, other characters turned into {@code _}.
	 */
	public static String safeName(final String pText)
	{
		final String plain = java.text.Normalizer.normalize(pText == null ? "" : pText, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
		final StringBuilder b = new StringBuilder();
		for (final char c : plain.toCharArray())
		{
			if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_')
			{
				b.append(c);
			}
			else if (b.length() > 0 && b.charAt(b.length() - 1) != '_')
			{
				b.append('_');
			}
		}
		String s = b.toString().replaceAll("^_+|_+$", "");
		if (s.isEmpty())
		{
			s = "field";
		}
		if (Character.isDigit(s.charAt(0)))
		{
			s = "f_" + s;
		}
		return s.length() > 48 ? s.substring(0, 48) : s;
	}

	/** The name the AI answers under for a language ({@code ""} or null: the field is read once). */
	public String aiName(final String pLanguage)
	{
		if (!this.translatable || pLanguage == null || pLanguage.isEmpty())
		{
			return this.name;
		}
		return this.name + "__" + pLanguage.replace('-', '_');
	}

	/** The languages a field is read in: every language of the document type when translatable, else one reading (""). */
	public List<String> languages(final List<String> pTypeLanguages)
	{
		if (!this.translatable || pTypeLanguages == null || pTypeLanguages.isEmpty())
		{
			return Collections.singletonList("");
		}
		return new ArrayList<>(pTypeLanguages);
	}

	// ------------------------------------------------------------------ options

	/** Reads "code=label" lines (a line without "=" is a code that is its own label). */
	public static Map<String, String> parseOptions(final String pText)
	{
		final Map<String, String> out = new LinkedHashMap<>();
		if (pText == null)
		{
			return out;
		}
		for (final String raw : pText.split("\\r?\\n"))
		{
			final String line = raw.trim();
			if (line.isEmpty())
			{
				continue;
			}
			final int eq = line.indexOf('=');
			final String code = (eq < 0 ? line : line.substring(0, eq)).trim();
			final String label = (eq < 0 ? line : line.substring(eq + 1)).trim();
			if (!code.isEmpty())
			{
				out.put(code, label.isEmpty() ? code : label);
			}
		}
		return out;
	}

	public static String formatOptions(final Map<String, String> pOptions)
	{
		final StringBuilder b = new StringBuilder();
		for (final Map.Entry<String, String> o : pOptions.entrySet())
		{
			if (b.length() > 0)
			{
				b.append('\n');
			}
			b.append(o.getKey()).append('=').append(o.getValue());
		}
		return b.toString();
	}

	/** The languages of a document type, from "en-US,fr-FR" (blank parts dropped). */
	public static List<String> parseLanguages(final String pText)
	{
		final List<String> out = new ArrayList<>();
		if (pText != null)
		{
			for (final String l : pText.split("[,;\\s]+"))
			{
				if (!l.trim().isEmpty() && !out.contains(l.trim()))
				{
					out.add(l.trim());
				}
			}
		}
		return out;
	}

	@Override
	public String toString()
	{
		return this.name + " (" + this.dataType + ", " + this.target + ")";
	}
}
