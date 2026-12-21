package com.on.ebx.multimodalingestion;

import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces identifiers in a document's text by placeholders before the text is sent to an AI model, and puts the real
 * values back in what the model answers.
 *
 * <p>Masked: e-mail addresses, IBANs (checked with their mod-97 key), payment card numbers (checked with the Luhn key),
 * US social security and employer numbers, EU-style VAT and company numbers, phone numbers of 10 to 15 digits, and any
 * run of 8 to 17 digits (account, routing and national numbers). The same value always gets the same placeholder, such as
 * {@code [IBAN-1]}, so the model can still say which field it belongs to.
 *
 * <p>Every pattern is bounded (no nested repetition), so a hostile text cannot make matching slow. Pure Java, no EBX class:
 * tested offline.
 */
public final class Masking
{
	/** A masked text and how to undo it. */
	public static final class Masked
	{
		public final String text;
		private final Map<String, String> originals;

		Masked(final String pText, final Map<String, String> pOriginals)
		{
			this.text = pText;
			this.originals = Collections.unmodifiableMap(pOriginals);
		}

		/** The same masking, with a text put before the masked text (instructions for the model). */
		public Masked withPreamble(final String pPreamble)
		{
			return new Masked(pPreamble + this.text, this.originals);
		}

		/** How many different values were replaced. */
		public int count()
		{
			return this.originals.size();
		}

		/** The text with every placeholder replaced by the value it stands for; null stays null. */
		public String unmask(final String pAnswer)
		{
			if (pAnswer == null || this.originals.isEmpty())
			{
				return pAnswer;
			}
			final Matcher m = Masking.PLACEHOLDER.matcher(pAnswer);
			final StringBuilder out = new StringBuilder();
			while (m.find())
			{
				final String original = this.originals.get(m.group());
				m.appendReplacement(out, Matcher.quoteReplacement(original == null ? m.group() : original));
			}
			m.appendTail(out);
			return out.toString();
		}
	}

	private static final class Rule
	{
		final String kind;
		final Pattern pattern;
		final Predicate<String> accept;

		Rule(final String pKind, final String pRegex, final Predicate<String> pAccept)
		{
			this.kind = pKind;
			this.pattern = Pattern.compile(pRegex);
			this.accept = pAccept;
		}
	}

	static final Pattern PLACEHOLDER = Pattern.compile("\\[(?:EMAIL|IBAN|CARD|ID|PHONE|NUMBER)-\\d{1,5}\\]");

	/** In order: the most specific first, so that an IBAN is not taken for a plain number. */
	private static final Rule[] RULES = {
		new Rule("EMAIL", "[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]{1,63}(?:\\.[A-Za-z0-9-]{1,63}){0,8}\\.[A-Za-z]{2,24}", s -> true),
		new Rule("IBAN", "\\b[A-Z]{2}\\d{2}(?: ?[A-Z0-9]{4}){2,7}(?: ?[A-Z0-9]{1,4})?\\b", Masking::ibanKeyOk),
		new Rule("CARD", "\\b\\d(?:[ -]?\\d){12,18}\\b", Masking::luhnOk),
		new Rule("ID", "\\b\\d{3}-\\d{2}-\\d{4}\\b", s -> true),
		new Rule("ID", "\\b\\d{2}-\\d{7}\\b", s -> true),
		new Rule("ID", "\\b[A-Z]{2}[A-Z0-9]{0,4}\\d{8,12}\\b", s -> true),
		new Rule("PHONE", "(?:\\+\\d{1,3}[ .-]?)?(?:\\(\\d{1,4}\\)[ .-]?)?\\d{2,4}(?:[ .-]\\d{2,4}){1,5}", Masking::phoneOk),
		new Rule("NUMBER", "\\b\\d{8,17}\\b", s -> true),
	};

	private Masking()
	{
	}

	/** Masks the identifiers of a text. */
	public static Masked mask(final String pText)
	{
		final Map<String, String> byOriginal = new LinkedHashMap<>();
		final Map<String, String> originals = new LinkedHashMap<>();
		final Map<String, Integer> counters = new LinkedHashMap<>();
		String text = pText == null ? "" : pText;
		for (final Rule rule : Masking.RULES)
		{
			final Matcher m = rule.pattern.matcher(text);
			final StringBuilder out = new StringBuilder();
			while (m.find())
			{
				final String found = m.group();
				if (!rule.accept.test(found))
				{
					m.appendReplacement(out, Matcher.quoteReplacement(found));
					continue;
				}
				String placeholder = byOriginal.get(found);
				if (placeholder == null)
				{
					final int n = counters.merge(rule.kind, Integer.valueOf(1), Integer::sum).intValue();
					placeholder = "[" + rule.kind + "-" + n + "]";
					byOriginal.put(found, placeholder);
					originals.put(placeholder, found);
				}
				m.appendReplacement(out, Matcher.quoteReplacement(placeholder));
			}
			m.appendTail(out);
			text = out.toString();
		}
		return new Masked(text, originals);
	}

	static boolean luhnOk(final String pCandidate)
	{
		final String digits = pCandidate.replaceAll("[ -]", "");
		if (digits.length() < 13 || digits.length() > 19)
		{
			return false;
		}
		int sum = 0;
		boolean twice = false;
		for (int i = digits.length() - 1; i >= 0; i--)
		{
			int d = digits.charAt(i) - '0';
			if (twice)
			{
				d *= 2;
				if (d > 9)
				{
					d -= 9;
				}
			}
			sum += d;
			twice = !twice;
		}
		return sum % 10 == 0;
	}

	static boolean ibanKeyOk(final String pCandidate)
	{
		final String iban = pCandidate.replace(" ", "").toUpperCase(Locale.ROOT);
		if (iban.length() < 15 || iban.length() > 34)
		{
			return false;
		}
		final String moved = iban.substring(4) + iban.substring(0, 4);
		final StringBuilder digits = new StringBuilder();
		for (final char c : moved.toCharArray())
		{
			digits.append(Character.isDigit(c) ? String.valueOf(c) : String.valueOf(c - 'A' + 10));
		}
		return new BigInteger(digits.toString()).mod(BigInteger.valueOf(97)).intValue() == 1;
	}

	/** A phone number: 10 to 15 digits. Dates (8 digits) and short codes are left alone. */
	static boolean phoneOk(final String pCandidate)
	{
		int digits = 0;
		for (final char c : pCandidate.toCharArray())
		{
			if (Character.isDigit(c))
			{
				digits++;
			}
		}
		return digits >= 10 && digits <= 15;
	}
}
