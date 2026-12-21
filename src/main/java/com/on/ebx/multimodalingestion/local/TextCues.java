package com.on.ebx.multimodalingestion.local;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.on.ebx.multimodalingestion.Extraction;
import com.on.ebx.multimodalingestion.FieldSpec;
import com.on.ebx.multimodalingestion.Values;

/**
 * Values written in running text rather than as "label: value", for fields the labelled lines left empty. Each cue is a
 * common way agreements, certificates and letters say something:
 * <ul>
 * <li>the parties: "between A, … and B";</li>
 * <li>the governing law: "the laws of the State of New York";</li>
 * <li>who signed: "By: name" lines;</li>
 * <li>when it starts: "entered into on", "dated", "made … as of" a date;</li>
 * <li>a duration under its heading ("3. Term" … "lasts one (1) year"), in the field's unit (years to months);</li>
 * <li>an option, or a yes/no field, named in the document's title ("Mutual Non-Disclosure Agreement").</li>
 * </ul>
 * Every pattern is bounded, and what it finds is weaker than a labelled line: the steward checks it.
 */
final class TextCues
{
	/** A value found for a field, where, and how well it fits. */
	static final class Cue
	{
		final Extraction.Asked asked;
		final String value;
		final String quote;
		final int page;
		final double score;

		Cue(final Extraction.Asked pAsked, final String pValue, final String pQuote, final int pPage, final double pScore)
		{
			this.asked = pAsked;
			this.value = pValue;
			this.quote = pQuote;
			this.page = pPage;
			this.score = pScore;
		}
	}

	private static final Pattern BETWEEN = Pattern.compile("\\bbetween\\s+(\\p{Lu}[^,()\"\\n]{1,80}?)(?=\\s*(?:,|\\(|\\.\\s|\\.$))[^.]{0,200}?\\band\\s+"
		+ "(\\p{Lu}[^,()\"\\n]{1,80}?)(?=\\s*(?:,|\\(|\\.\\s|\\.$))");

	private static final Pattern LAW = Pattern.compile("\\blaws?\\s+of\\s+(?:the\\s+)?((?:State|Province|Commonwealth|Republic|Kingdom|Canton)\\s+of\\s+"
		+ "\\p{Lu}[\\p{L} .'-]{1,40}?|\\p{Lu}[\\p{L} .'-]{1,40}?)(?=\\s*(?:,|\\.|;|\\s+(?:govern|without|shall|and|apply|applies)\\b))");

	/** "By: Morgan Ellery", several on a line when signature blocks sit side by side; the next "By" is not part of a name. */
	private static final Pattern SIGNED = Pattern.compile("\\b(?:By|BY|Signed by|Signature)\\s*:\\s*((?!By\\b)\\p{Lu}[\\p{L}.'-]+(?:[ \\t]+(?!By\\b|Title\\b|Date\\b)\\p{Lu}[\\p{L}.'-]+){0,3})");

	private static final Pattern STARTS = Pattern.compile("(?i)\\b(?:entered\\s+into|made|dated|effective)(?:\\s+(?:as\\s+of|on|from))?\\s+");

	private static final Pattern DURATION = Pattern.compile("(?i)\\(?\\b(\\d{1,3})\\)?\\s+(year|years|month|months|an|ans|annee|annees|mois)\\b");

	private TextCues()
	{
	}

	/** Cues for the fields not found yet ({@code pFound} holds their AI names). */
	static List<Cue> find(final LocalContent pContent, final List<Extraction.Asked> pAsked, final Set<String> pFound)
	{
		final List<Cue> cues = new ArrayList<>();
		final List<Extraction.Asked> open = new ArrayList<>();
		for (final Extraction.Asked a : pAsked)
		{
			if (!pFound.contains(a.aiName))
			{
				open.add(a);
			}
		}
		if (open.isEmpty())
		{
			return cues;
		}
		for (int p = 0; p < pContent.pages.size(); p++)
		{
			final String page = pContent.pages.get(p);
			final String text = TextCues.joined(page);
			TextCues.parties(cues, open, text, p + 1);
			TextCues.law(cues, open, text, p + 1);
			TextCues.signed(cues, open, page, p + 1);
			TextCues.starts(cues, open, text, p + 1);
			TextCues.durations(cues, open, page, p + 1);
		}
		if (!pContent.pages.isEmpty())
		{
			TextCues.title(cues, open, pContent.pages.get(0));
		}
		return cues;
	}

	/** Lines joined into sentences: a line break inside a sentence becomes a space. */
	static String joined(final String pPage)
	{
		final StringBuilder out = new StringBuilder();
		for (final String line : pPage.split("\\r?\\n"))
		{
			final String l = line.trim();
			if (l.isEmpty())
			{
				out.append('\n');
				continue;
			}
			if (out.length() > 0 && out.charAt(out.length() - 1) != '\n')
			{
				final char last = out.charAt(out.length() - 1);
				out.append(last == '.' || last == ':' ? '\n' : ' ');
			}
			out.append(l);
		}
		return out.toString();
	}

	private static void parties(final List<Cue> pCues, final List<Extraction.Asked> pOpen, final String pText, final int pPage)
	{
		final Matcher m = TextCues.BETWEEN.matcher(pText);
		if (!m.find())
		{
			return;
		}
		for (final Extraction.Asked a : pOpen)
		{
			final Set<String> w = TextCues.words(a.spec.label);
			if (!(w.contains("party") || w.contains("parties") || w.contains("partie")))
			{
				continue;
			}
			final boolean first = w.contains("first") || w.contains("premiere") || w.contains("disclosing") || w.contains("1");
			final boolean second = w.contains("second") || w.contains("seconde") || w.contains("recipient") || w.contains("receiving") || w.contains("2");
			if (first == second)
			{
				continue;
			}
			TextCues.add(pCues, a, (first ? m.group(1) : m.group(2)).trim(), m.group(), pPage, 0.7);
		}
	}

	private static void law(final List<Cue> pCues, final List<Extraction.Asked> pOpen, final String pText, final int pPage)
	{
		final Matcher m = TextCues.LAW.matcher(pText);
		if (!m.find())
		{
			return;
		}
		for (final Extraction.Asked a : pOpen)
		{
			final Set<String> w = TextCues.words(a.spec.label);
			if (a.spec.dataType == FieldSpec.DataType.TEXT && (w.contains("law") || w.contains("droit") || w.contains("jurisdiction") || w.contains("loi")))
			{
				TextCues.add(pCues, a, m.group(1).trim(), TextCues.around(pText, m.start(), m.end()), pPage, 0.7);
			}
		}
	}

	private static void signed(final List<Cue> pCues, final List<Extraction.Asked> pOpen, final String pPage, final int pPageNumber)
	{
		final Set<String> names = new LinkedHashSet<>();
		final Matcher m = TextCues.SIGNED.matcher(pPage);
		while (m.find() && names.size() < 6)
		{
			names.add(m.group(1).trim());
		}
		if (names.isEmpty())
		{
			return;
		}
		for (final Extraction.Asked a : pOpen)
		{
			final Set<String> w = TextCues.words(a.spec.label);
			if (a.spec.dataType == FieldSpec.DataType.TEXT && (w.contains("signed") || w.contains("signatory") || w.contains("signatories") || w.contains("signe")))
			{
				TextCues.add(pCues, a, String.join("; ", names), "By: " + String.join(" / By: ", names), pPageNumber, 0.65);
			}
		}
	}

	private static void starts(final List<Cue> pCues, final List<Extraction.Asked> pOpen, final String pText, final int pPage)
	{
		for (final Extraction.Asked a : pOpen)
		{
			final Set<String> w = TextCues.words(a.spec.label);
			if (a.spec.dataType != FieldSpec.DataType.DATE || !(w.contains("effective") || w.contains("start") || w.contains("starts")
				|| w.contains("commencement") || w.contains("debut") || w.contains("effet")))
			{
				continue;
			}
			final Matcher m = TextCues.STARTS.matcher(pText);
			while (m.find())
			{
				final Matcher d = FieldMatcher.dateIn(pText.substring(m.end(), Math.min(pText.length(), m.end() + 40)));
				if (d != null && d.start() == 0)
				{
					final String value = FieldMatcher.value(d.group(), a.spec);
					if (value != null)
					{
						TextCues.add(pCues, a, value, TextCues.around(pText, m.start(), m.end() + d.end()), pPage, 0.7);
						break;
					}
				}
			}
		}
	}

	/** A duration under the heading that names the field ("3. Term"), turned into the field's unit. */
	private static void durations(final List<Cue> pCues, final List<Extraction.Asked> pOpen, final String pPage, final int pPageNumber)
	{
		final String[] lines = pPage.split("\\r?\\n");
		for (final Extraction.Asked a : pOpen)
		{
			if (a.spec.dataType != FieldSpec.DataType.INTEGER && a.spec.dataType != FieldSpec.DataType.NUMBER)
			{
				continue;
			}
			final Matcher u = Pattern.compile("\\(([^)]{1,20})\\)\\s*$").matcher(a.spec.label == null ? "" : a.spec.label);
			if (!u.find())
			{
				continue;
			}
			final int unitMonths = TextCues.months(Values.fold(u.group(1)));
			if (unitMonths == 0)
			{
				continue;
			}
			final Set<String> main = TextCues.words(a.spec.label.substring(0, u.start()));
			for (int i = 0; i < lines.length; i++)
			{
				final String heading = lines[i].trim().replaceFirst("^\\d{1,2}[.)]\\s*", "");
				if (heading.isEmpty() || heading.length() > 40 || !TextCues.words(heading).equals(main))
				{
					continue;
				}
				final StringBuilder section = new StringBuilder();
				for (int j = i + 1; j < lines.length && j <= i + 4; j++)
				{
					section.append(lines[j]).append(' ');
				}
				final Matcher d = TextCues.DURATION.matcher(section);
				if (d.find())
				{
					final int n = Integer.parseInt(d.group(1));
					final int foundMonths = TextCues.months(d.group(2).toLowerCase(Locale.ROOT));
					final int total = n * foundMonths;
					if (total % unitMonths == 0)
					{
						final String value = FieldMatcher.value(String.valueOf(total / unitMonths), a.spec);
						if (value != null)
						{
							TextCues.add(pCues, a, value, heading + ": " + section.toString().trim(), pPageNumber, 0.65);
						}
					}
				}
			}
		}
	}

	private static int months(final String pUnit)
	{
		if (pUnit.startsWith("year") || pUnit.startsWith("an"))
		{
			return 12;
		}
		return pUnit.startsWith("month") || pUnit.equals("mois") ? 1 : 0;
	}

	/** An option, or a yes/no field, named in the title (the first line of the document). */
	private static void title(final List<Cue> pCues, final List<Extraction.Asked> pOpen, final String pFirstPage)
	{
		String title = "";
		for (final String line : pFirstPage.split("\\r?\\n"))
		{
			if (!line.trim().isEmpty())
			{
				title = line.trim();
				break;
			}
		}
		if (title.isEmpty() || title.length() > 120)
		{
			return;
		}
		final String folded = " " + Values.fold(title) + " ";
		for (final Extraction.Asked a : pOpen)
		{
			if (a.spec.dataType == FieldSpec.DataType.OPTION)
			{
				String code = null;
				int named = 0;
				for (final java.util.Map.Entry<String, String> o : a.spec.options.entrySet())
				{
					final String label = Values.fold(o.getValue());
					if (label.length() >= 4 && !label.equals("other") && !label.equals("autre") && folded.contains(" " + label + " "))
					{
						code = o.getKey();
						named++;
					}
				}
				if (named == 1)
				{
					TextCues.add(pCues, a, code, title, 1, 0.6);
				}
			}
			else if (a.spec.dataType == FieldSpec.DataType.BOOLEAN)
			{
				final String label = Values.fold(a.spec.label == null ? "" : a.spec.label);
				if (label.length() >= 4 && !label.contains(" ") && folded.contains(" " + label + " "))
				{
					TextCues.add(pCues, a, FieldMatcher.value("yes", a.spec), title, 1, 0.55);
				}
			}
		}
	}

	private static void add(final List<Cue> pCues, final Extraction.Asked pAsked, final String pValue, final String pQuote, final int pPage,
		final double pScore)
	{
		if (pValue != null && !pValue.trim().isEmpty())
		{
			pCues.add(new Cue(pAsked, pValue.trim(), pQuote, pPage, pScore));
		}
	}

	/** The sentence around a match, for the quote. */
	private static String around(final String pText, final int pStart, final int pEnd)
	{
		int from = Math.max(0, pText.lastIndexOf('\n', pStart) + 1);
		final int dot = pText.lastIndexOf(". ", pStart);
		from = Math.max(from, dot < 0 ? 0 : dot + 2);
		int to = pText.indexOf('\n', pEnd);
		to = to < 0 ? pText.length() : to;
		final int end = pText.indexOf(". ", pEnd);
		to = Math.min(to, end < 0 ? pText.length() : end + 1);
		return pText.substring(from, Math.min(to, from + 300)).trim();
	}

	private static Set<String> words(final String pText)
	{
		final Set<String> out = new LinkedHashSet<>();
		for (final String w : Values.fold(pText == null ? "" : pText).split("[^a-z0-9]+"))
		{
			if (!w.isEmpty() && !w.equals("the") && !w.equals("of") && !w.equals("le") && !w.equals("la") && !w.equals("de"))
			{
				out.add(w);
			}
		}
		return out;
	}
}
