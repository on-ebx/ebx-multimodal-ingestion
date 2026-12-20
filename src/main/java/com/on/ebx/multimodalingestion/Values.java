package com.on.ebx.multimodalingestion;

import java.math.BigDecimal;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

/**
 * Turns a value as the AI or a steward wrote it into the value a field expects, or says plainly why it cannot. Plain Java:
 * tested offline. The same rules check a correction on the review page and convert the value written at approval.
 */
public final class Values
{
	/** A converted value, or the reason it could not be converted. */
	public static final class Converted
	{
		public final Object value;
		/** Normalised text (what the review page shows and what is stored as the final value). */
		public final String text;
		public final String problem;

		private Converted(final Object pValue, final String pText, final String pProblem)
		{
			this.value = pValue;
			this.text = pText;
			this.problem = pProblem;
		}

		public boolean ok()
		{
			return this.problem == null;
		}

		static Converted of(final Object pValue, final String pText)
		{
			return new Converted(pValue, pText, null);
		}

		static Converted problem(final String pProblem)
		{
			return new Converted(null, null, pProblem);
		}
	}

	private static final String[] DATE_FORMATS = { "yyyy-MM-dd", "yyyy/MM/dd", "dd/MM/yyyy", "dd.MM.yyyy", "dd-MM-yyyy", "MMMM d, yyyy", "MMM d, yyyy",
		"d MMMM yyyy", "d MMM yyyy" };

	private Values()
	{
	}

	/** Converts a text for a field: empty text gives a null value (nothing to write). */
	public static Converted convert(final String pText, final FieldSpec pField)
	{
		final String t = pText == null ? "" : pText.trim();
		if (t.isEmpty())
		{
			return Converted.of(null, "");
		}
		switch (pField.dataType)
		{
			case NUMBER:
			{
				final BigDecimal n = Values.number(t);
				if (n == null)
				{
					return Converted.problem("“" + t + "” is not a number.");
				}
				final BigDecimal plain = n.stripTrailingZeros();
				final BigDecimal value = plain.scale() < 0 ? plain.setScale(0) : plain;
				return Converted.of(value, value.toPlainString());
			}
			case INTEGER:
			{
				final BigDecimal n = Values.number(t);
				if (n == null)
				{
					return Converted.problem("“" + t + "” is not a number.");
				}
				try
				{
					final int i = n.stripTrailingZeros().intValueExact();
					return Converted.of(Integer.valueOf(i), String.valueOf(i));
				}
				catch (final ArithmeticException ex)
				{
					return Converted.problem("“" + t + "” is not a whole number.");
				}
			}
			case BOOLEAN:
			{
				final Boolean b = Values.bool(t);
				return b == null ? Converted.problem("“" + t + "” is not yes or no.") : Converted.of(b, b.toString());
			}
			case DATE:
			{
				final Date d = Values.date(t);
				return d == null ? Converted.problem("“" + t + "” is not a date (expected as YYYY-MM-DD).")
					: Converted.of(d, new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(d));
			}
			case OPTION:
			{
				final String code = Values.option(t, pField.options);
				return code == null ? Converted.problem("“" + t + "” is not one of the allowed values.") : Converted.of(code, code);
			}
			default:
				return Converted.of(t, t);
		}
	}

	/**
	 * A number as people write it: "1,234.5", "1 234,5", "12.5 kg" (a trailing unit is dropped), "€ 12". Null when it is not
	 * one.
	 */
	static BigDecimal number(final String pText)
	{
		String s = pText.replace('\u00a0', ' ').replace('\u202f', ' ').trim();
		s = s.replaceAll("^[^0-9+\\-.,]+", "").replaceAll("[^0-9.,]+$", "").replace(" ", "");
		if (s.isEmpty() || !s.matches("[+\\-]?[0-9.,]+"))
		{
			return null;
		}
		final int dot = s.lastIndexOf('.');
		final int comma = s.lastIndexOf(',');
		if (dot >= 0 && comma >= 0)
		{
			// the last separator is the decimal one
			s = dot > comma ? s.replace(",", "") : s.replace(".", "").replace(',', '.');
		}
		else if (comma >= 0)
		{
			// "1,234" (thousands) vs "12,5" (decimal): three digits after a single comma read as thousands
			final boolean thousands = s.indexOf(',') == comma && s.length() - comma - 1 == 3 && comma > 0;
			s = thousands ? s.replace(",", "") : s.replace(',', '.');
		}
		else if (dot >= 0 && s.indexOf('.') != dot)
		{
			s = s.replace(".", ""); // "1.234.567"
		}
		try
		{
			return new BigDecimal(s);
		}
		catch (final NumberFormatException ex)
		{
			return null;
		}
	}

	static Boolean bool(final String pText)
	{
		switch (pText.trim().toLowerCase(Locale.ROOT))
		{
			case "true":
			case "yes":
			case "y":
			case "oui":
			case "1":
			case "x":
				return Boolean.TRUE;
			case "false":
			case "no":
			case "n":
			case "non":
			case "0":
				return Boolean.FALSE;
			default:
				return null;
		}
	}

	static Date date(final String pText)
	{
		for (final String pattern : Values.DATE_FORMATS)
		{
			for (final Locale locale : new Locale[] { Locale.ENGLISH, Locale.FRENCH })
			{
				final SimpleDateFormat f = new SimpleDateFormat(pattern, locale);
				f.setLenient(false);
				final java.text.ParsePosition pos = new java.text.ParsePosition(0);
				final Date d = f.parse(pText, pos);
				if (d != null && pos.getIndex() == pText.length())
				{
					return d;
				}
			}
		}
		return null;
	}

	/** The code of an allowed value given its code or its label (case and accents ignored). */
	public static String option(final String pText, final Map<String, String> pOptions)
	{
		final String wanted = Values.fold(pText);
		for (final Map.Entry<String, String> o : pOptions.entrySet())
		{
			if (Values.fold(o.getKey()).equals(wanted))
			{
				return o.getKey();
			}
		}
		for (final Map.Entry<String, String> o : pOptions.entrySet())
		{
			if (Values.fold(o.getValue()).equals(wanted))
			{
				return o.getKey();
			}
		}
		return null;
	}

	/** Lower case, no accents, single spaces: how two texts are compared (options, accuracy). */
	public static String fold(final String pText)
	{
		if (pText == null)
		{
			return "";
		}
		return java.text.Normalizer.normalize(pText, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ")
			.trim();
	}

	/** Whether two values of a field are the same once converted (used by the accuracy report and to skip unchanged values). */
	public static boolean same(final String pA, final String pB, final FieldSpec pField)
	{
		final Converted a = Values.convert(pA, pField);
		final Converted b = Values.convert(pB, pField);
		if (a.ok() && b.ok())
		{
			if (a.value instanceof BigDecimal && b.value instanceof BigDecimal)
			{
				return ((BigDecimal) a.value).compareTo((BigDecimal) b.value) == 0;
			}
			return Values.fold(a.text).equals(Values.fold(b.text));
		}
		return Values.fold(pA).equals(Values.fold(pB));
	}

	/** A date as stored for the "Decided on" fields: now. */
	static Date now()
	{
		return new Date();
	}

	static String format(final Date pDate)
	{
		try
		{
			return pDate == null ? "" : new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(pDate);
		}
		catch (final RuntimeException ex)
		{
			return "";
		}
	}

	static Date parseIso(final String pText) throws ParseException
	{
		return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(pText);
	}
}
