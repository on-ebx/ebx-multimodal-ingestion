package com.on.ebx.multimodalingestion.local;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.on.ebx.multimodalingestion.Extraction;
import com.on.ebx.multimodalingestion.FieldSpec;
import com.on.ebx.multimodalingestion.Values;

/**
 * Puts what a processor found on the fields of the document type, without AI.
 * <ul>
 * <li>Exact pairs first: fields of a fillable form, XML and JSON elements, two-cell table rows, header and data rows.</li>
 * <li>Then the text, line by line: the longest start of a line that reads like a field's label (its words, English and
 * French synonyms, light stemming) is the label, the rest of the line is the value; a line that is only a label takes the
 * next line as its value. A label written "City / State / ZIP" shares its value "Bayonne, NJ 07002" between the fields.</li>
 * <li>Each line goes to the field it fits best; the value must convert to the field's kind (number, date, option, yes or
 * no), a ticked box picks its option, and a value that itself reads like a label (a heading) is refused.</li>
 * <li>Last, patterns (e-mail, phone, tax number, web site) fill what labels did not.</li>
 * </ul>
 * Confidences stay below the AI's: the steward checks everything read without AI.
 */
public final class FieldMatcher
{
	/** Below this, a label is not taken for a field. */
	static final double MIN_SCORE = 0.6;

	private static final Set<String> STOP = new HashSet<>(Arrays.asList("the", "of", "a", "an", "and", "or", "for", "to", "in", "on", "de", "du",
		"des", "la", "le", "les", "et", "ou", "en", "au", "aux", "number", "no", "nr", "numero", "num", "your", "votre", "is", "are", "if", "with",
		"as", "by", "par", "this", "that", "be", "will", "you", "we", "our", "product", "produit", "preferred", "federal", "company", "fr",
		"please", "enter", "here", "ici"));

	private static final boolean DEBUG = Boolean.getBoolean("ebx.multimodalingestion.debugMatch");

	/** Label nouns that start many labels ("Date of formation", "Name ...") without saying which field. */
	private static final Set<String> GENERIC = new HashSet<>(Arrays.asList("date", "name", "nom", "type", "kind", "code", "detail", "details"));

	private static final Set<String> FR = new HashSet<>(Arrays.asList("francais", "french"));
	private static final Set<String> EN = new HashSet<>(Arrays.asList("english", "anglais"));
	/** "(EN)", "(FR)": a language marker only between brackets, so the French word "en" is not one. */
	private static final Pattern LANG_MARK = Pattern.compile("[(\\[]\\s*(en|eng|fr|fra)\\s*(?:[)\\]]|$)", Pattern.CASE_INSENSITIVE);

	/** Words that mean the same in labels: each group is one meaning (stemmed forms). */
	private static final String[][] SYNONYMS = { { "id", "identifier", "identification", "reference", "ref", "sku", "style", "code", "article", "item" },
		{ "tax", "ein", "tin", "vat", "fein", "siren", "siret" }, { "postal", "postcode", "zip", "cp" }, { "street", "address", "adresse", "rue" },
		{ "city", "ville", "town" }, { "state", "province", "region" }, { "country", "pay", "nation" }, { "email", "mail", "courriel" },
		{ "phone", "telephone", "tel", "mobile" }, { "price", "prix", "rrp", "retail", "msrp", "tarif" },
		{ "composition", "fabric", "material", "matiere", "fibre", "fiber" }, { "care", "entretien", "washing" },
		{ "origin", "fabrication", "made", "manufacture", "manufactured" }, { "name", "nom", "designation", "libelle" },
		{ "description", "descriptif" }, { "brand", "marque" }, { "legal", "registered", "raison", "sociale" }, { "kind", "type", "form" },
		{ "contact", "attention" }, { "total", "amount", "montant", "grand" }, { "currency", "devise" },
		{ "effective", "start", "commencement" }, { "law", "governing", "jurisdiction", "droit" }, { "gauge", "jauge" },
		{ "neckline", "neck", "encolure" }, { "sleeve", "manche" }, { "length", "longueur" }, { "payment", "paiement" },
		{ "customer", "client", "buyer", "prepared" }, { "valid", "expiry", "until", "expire" }, { "signed", "signature", "signatory" },
		{ "formed", "formation", "incorporated", "incorporation", "established" } };

	private static final Map<String, Set<String>> SYN = new HashMap<>();
	static
	{
		for (final String[] group : FieldMatcher.SYNONYMS)
		{
			final Set<String> all = new HashSet<>(Arrays.asList(group));
			for (final String w : group)
			{
				FieldMatcher.SYN.computeIfAbsent(w, k -> new HashSet<>()).addAll(all);
			}
		}
	}

	private static final Pattern CHECKED = Pattern.compile("(?:\\[\\s*[xX✓✔]\\s*\\]|☒|☑|\\(\\s*[xX]\\s*\\))\\s*([^\\[☐☒☑]+)");
	private static final Pattern EMPTY_BOX = Pattern.compile("\\[\\s*\\]|☐");
	private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
	private static final Pattern PHONE = Pattern.compile("(?:\\+\\d{1,3}[\\s.-]?)?\\(?\\d{2,4}\\)?[\\s.-]\\d{3,4}[\\s.-]\\d{3,4}");
	private static final Pattern EIN = Pattern.compile("\\b\\d{2}-\\d{7}\\b");
	private static final Pattern URL = Pattern.compile("\\bhttps?://[^\\s]+|\\bwww\\.[^\\s]+");
	private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}'’.-]*");

	/** One possible value for a field, before the best one is kept. */
	private static final class Candidate
	{
		final String value;
		final String quote;
		final int page;
		final LocalContent.Source source;
		final double score;

		Candidate(final String pValue, final String pQuote, final int pPage, final LocalContent.Source pSource, final double pScore)
		{
			this.value = pValue;
			this.quote = pQuote;
			this.page = pPage;
			this.source = pSource;
			this.score = pScore;
		}

		double weight()
		{
			return this.score * this.source.weight;
		}
	}

	private FieldMatcher()
	{
	}

	/** The values of the asked fields found in the content. */
	public static Extraction.Result match(final LocalContent pContent, final List<Extraction.Asked> pAsked)
	{
		final Extraction.Result r = new Extraction.Result();
		r.pages = pContent.pages.size();
		r.readFromImage = pContent.fromImage;
		final Map<FieldSpec, String> firstLanguage = new HashMap<>();
		for (final Extraction.Asked a : pAsked)
		{
			firstLanguage.putIfAbsent(a.spec, a.language);
		}
		// a translatable value with no language mark goes to the document's own language, when the type asks for it
		final String language = FieldMatcher.languageOf(pContent.allText());
		if (language != null)
		{
			for (final Extraction.Asked a : pAsked)
			{
				if (a.spec.translatable && language.equals(FieldMatcher.lang(a.language)))
				{
					firstLanguage.put(a.spec, a.language);
				}
			}
		}
		final Map<String, Candidate> best = new HashMap<>();
		// exact pairs (forms, XML, JSON, tables)
		for (final LocalContent.Pair p : pContent.pairs)
		{
			if (p.source == LocalContent.Source.TEXT || p.source == LocalContent.Source.NEXT_LINE || p.source == LocalContent.Source.OCR)
			{
				continue; // text lines are read below, with the fields in view
			}
			FieldMatcher.offer(best, pAsked, firstLanguage, p.label, p.value, p.label + " " + p.value, p.page, p.source, pContent.fromImage);
		}
		// the text, line by line
		for (int page = 0; page < pContent.pages.size(); page++)
		{
			final String[] lines = pContent.pages.get(page).split("\\r?\\n");
			for (int i = 0; i < lines.length; i++)
			{
				FieldMatcher.line(best, pAsked, firstLanguage, lines, i, page + 1, pContent.fromImage);
			}
		}
		// running text: a date or a number in the sentence that names the field ("in force for twenty-four (24) months")
		for (final Extraction.Asked a : pAsked)
		{
			if (!best.containsKey(a.aiName))
			{
				FieldMatcher.sentence(best, pContent, a, firstLanguage);
			}
		}
		// running text: parties, governing law, signatories, start date, durations under their heading, the title
		for (final TextCues.Cue cue : TextCues.find(pContent, pAsked, best.keySet()))
		{
			FieldMatcher.keep(best, cue.asked, new Candidate(cue.value, cue.quote, cue.page, pContent.fromImage ? LocalContent.Source.OCR
				: LocalContent.Source.TEXT, cue.score));
		}
		for (final Extraction.Asked a : pAsked)
		{
			Candidate c = best.get(a.aiName);
			if (c == null)
			{
				c = FieldMatcher.pattern(pContent, a);
			}
			if (c != null)
			{
				final Extraction.Found f = new Extraction.Found();
				f.value = c.value;
				f.confidence = Math.min(0.85, c.source.weight * (0.7 + 0.3 * Math.min(1, c.score)));
				f.page = c.page;
				f.quote = FieldMatcher.clip(c.quote.replaceAll("\\s+", " ").trim(), 200);
				f.verified = !pContent.fromImage;
				f.withoutAi = true;
				f.exact = c.source == LocalContent.Source.FORM || c.source == LocalContent.Source.STRUCTURE;
				r.values.put(a.aiName, f);
			}
		}
		final String how = pContent.fromImage ? "Read without AI, by text recognition (OCR)" : "Read without AI";
		r.note = how + ": " + r.values.size() + " of " + pAsked.size() + " value(s) found. Check every value against the document."
			+ (pContent.note == null ? "" : " " + pContent.note);
		return r;
	}

	private static final Pattern DATE_IN_TEXT = Pattern.compile("(?i)\\b(?:\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[/.]\\d{1,2}[/.]\\d{4}|"
		+ "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\.?\\s+\\d{1,2},?\\s+\\d{4}|"
		+ "\\d{1,2}\\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\.?\\s+\\d{4})\\b");

	/** The first date written in a text, or null. */
	static Matcher dateIn(final String pText)
	{
		final Matcher m = FieldMatcher.DATE_IN_TEXT.matcher(pText);
		return m.find() ? m : null;
	}

	/**
	 * For a date or number field still empty: the sentence that holds the field's words, and in it the value of that type
	 * nearest to them. Weaker than a labelled line, so its weight is lowered.
	 */
	private static void sentence(final Map<String, Candidate> pBest, final LocalContent pContent, final Extraction.Asked pAsked,
		final Map<FieldSpec, String> pFirst)
	{
		final FieldSpec.DataType type = pAsked.spec.dataType;
		if (type != FieldSpec.DataType.DATE && type != FieldSpec.DataType.NUMBER && type != FieldSpec.DataType.INTEGER)
		{
			return;
		}
		final Set<String> fieldWords = FieldMatcher.fieldWords(pAsked.spec).words;
		if (fieldWords.isEmpty())
		{
			return;
		}
		final Matcher u = Pattern.compile("\\(([^)]+)\\)\\s*$").matcher(pAsked.spec.label == null ? "" : pAsked.spec.label);
		final String unit = u.find() ? FieldMatcher.stem(Values.fold(u.group(1)).trim()) : null;
		for (int page = 0; page < pContent.pages.size(); page++)
		{
			// a long line wraps into the next one; a short line (a label, a heading) ends its sentence
			final StringBuilder text = new StringBuilder();
			for (final String line : pContent.pages.get(page).split("\\r?\\n"))
			{
				final String l = line.trim();
				if (text.length() > 0)
				{
					text.append(text.length() - text.lastIndexOf("\n") > 60 ? " " : "\n");
				}
				text.append(l);
			}
			for (final String sentence : text.toString().split("(?<=[.!?;])\\s+(?=[A-Z0-9\"(])|\\n"))
			{
				// where the field's words sit in the sentence
				final Matcher w = FieldMatcher.WORD.matcher(sentence);
				final Set<String> hit = new HashSet<>();
				int at = -1;
				while (w.find())
				{
					final Words tw = FieldMatcher.words(w.group());
					for (final String word : tw.words)
					{
						for (final String f : fieldWords)
						{
							if (FieldMatcher.matches(word, Collections.singleton(f)))
							{
								hit.add(f);
								at = at < 0 ? w.start() : at;
							}
						}
					}
				}
				if (sentence.length() > 400 || hit.size() * 2 < fieldWords.size() || at < 0 || !hit.contains(fieldWords.iterator().next()))
				{
					continue; // a table read as one long sentence, or the field's main word is missing
				}
				final Matcher v = type == FieldSpec.DataType.DATE ? FieldMatcher.DATE_IN_TEXT.matcher(sentence) : FieldMatcher.NUMBER.matcher(sentence);
				String found = null;
				int distance = Integer.MAX_VALUE;
				final List<int[]> dates = new ArrayList<>();
				final Matcher d = FieldMatcher.DATE_IN_TEXT.matcher(sentence);
				while (d.find())
				{
					dates.add(new int[] { d.start(), d.end() });
				}
				while (v.find())
				{
					if (type != FieldSpec.DataType.DATE && FieldMatcher.inside(v.start(), dates))
					{
						continue; // the day or year of a date is not the number asked
					}
					if (unit != null && !FieldMatcher.followedBy(sentence, v.end(), unit))
					{
						continue; // "Term (months)": the number must be counted in months
					}
					final int dist = v.start() >= at ? v.start() - at : 3 * (at - v.start()); // values follow their words
					final String value = FieldMatcher.value(v.group(), pAsked.spec);
					if (value != null && dist < distance)
					{
						distance = dist;
						found = value;
					}
				}
				if (found != null)
				{
					final double score = 0.8 * (0.5 + 0.5 * hit.size() / (double) fieldWords.size());
					FieldMatcher.keep(pBest, pAsked, new Candidate(found, sentence, page + 1,
						pContent.fromImage ? LocalContent.Source.OCR : LocalContent.Source.TEXT, score));
				}
			}
		}
	}

	/** "twenty-four (24) months": the unit within a few characters after the number. */
	private static boolean followedBy(final String pText, final int pEnd, final String pUnit)
	{
		final String after = Values.fold(pText.substring(pEnd, Math.min(pText.length(), pEnd + 20)));
		for (final String t : after.split("[^a-z]+"))
		{
			if (!t.isEmpty())
			{
				return FieldMatcher.stem(t).equals(pUnit);
			}
		}
		return false;
	}

	private static boolean inside(final int pAt, final List<int[]> pSpans)
	{
		for (final int[] span : pSpans)
		{
			if (pAt >= span[0] && pAt < span[1])
			{
				return true;
			}
		}
		return false;
	}

	/** Offers a label and its value to every field; each field keeps its best candidate. */
	private static void offer(final Map<String, Candidate> pBest, final List<Extraction.Asked> pAsked, final Map<FieldSpec, String> pFirst,
		final String pLabel, final String pValue, final String pQuote, final int pPage, final LocalContent.Source pSource, final boolean pOcr)
	{
		final Words label = FieldMatcher.words(pLabel);
		for (final Extraction.Asked a : pAsked)
		{
			final double score = FieldMatcher.fit(label, a, pFirst);
			if (score < FieldMatcher.MIN_SCORE)
			{
				continue;
			}
			final String value = FieldMatcher.value(pValue, a.spec);
			if (value != null)
			{
				FieldMatcher.keep(pBest, a, new Candidate(value, pQuote, pPage, pOcr ? LocalContent.Source.OCR : pSource, score));
			}
		}
	}

	/** One line of text: its label part (longest start that reads like a field label) and its value part. */
	private static void line(final Map<String, Candidate> pBest, final List<Extraction.Asked> pAsked, final Map<FieldSpec, String> pFirst,
		final String[] pLines, final int pIndex, final int pPage, final boolean pOcr)
	{
		final String raw = pLines[pIndex];
		if (raw.trim().isEmpty())
		{
			return;
		}
		final List<int[]> tokens = new ArrayList<>(); // start and end offsets of each word
		final Matcher m = FieldMatcher.WORD.matcher(raw);
		while (m.find() && tokens.size() < 40)
		{
			tokens.add(new int[] { m.start(), m.end() });
		}
		if (tokens.isEmpty())
		{
			return;
		}
		// for each field, its best label on this line: the longest start that fits the field, never through a value-like word
		final double[] scores = new double[pAsked.size()];
		final int[] ends = new int[pAsked.size()];
		double lineBest = 0;
		for (int f = 0; f < pAsked.size(); f++)
		{
			final Set<String> fieldWords = FieldMatcher.fieldWords(pAsked.get(f).spec).words;
			boolean first = true;
			for (int k = 1; k <= Math.min(10, tokens.size()); k++)
			{
				final String token = raw.substring(tokens.get(k - 1)[0], tokens.get(k - 1)[1]);
				if (FieldMatcher.valueLike(token))
				{
					break; // a digit, a code, a single letter: the value has started
				}
				final Words tw = FieldMatcher.words(token);
				final String w = tw.words.isEmpty() ? null : tw.words.iterator().next();
				if (first && w != null)
				{
					if (!FieldMatcher.matches(w, fieldWords) && !FieldMatcher.GENERIC.contains(w))
					{
						break; // a label starts with one of the field's words, or a generic label noun (after small words)
					}
					first = false;
				}
				final double s = FieldMatcher.fit(FieldMatcher.words(raw.substring(0, tokens.get(k - 1)[1])), pAsked.get(f), pFirst);
				final String gap = k == 1 ? "" : raw.substring(tokens.get(k - 2)[1], tokens.get(k - 1)[0]);
				if (s > scores[f] || s == scores[f] && s > 0 && (w == null || (FieldMatcher.matches(w, fieldWords) && (gap.indexOf('/') >= 0 || gap.indexOf('|') >= 0)
					|| fieldWords.contains(w) && !FieldMatcher.words(raw.substring(0, tokens.get(k - 2)[1])).words.contains(w))))
				{
					scores[f] = s;
					ends[f] = tokens.get(k - 1)[1];
				}
			}
			if (scores[f] > 0)
			{
				final Matcher close = Pattern.compile("^\\s*[)\\]]").matcher(raw.substring(ends[f]));
				if (close.find())
				{
					ends[f] += close.end(); // the bracket of a mark the label already holds: "(EN" + ")"
				}
				// a language mark right after the label belongs to it: "Product name (EN)"
				final Matcher after = Pattern.compile("^\\s*[(\\[]\\s*(?:en|eng|fr|fra)\\s*[)\\]]", Pattern.CASE_INSENSITIVE).matcher(raw.substring(ends[f]));
				if (after.find())
				{
					ends[f] += after.end();
					scores[f] = FieldMatcher.fit(FieldMatcher.words(raw.substring(0, ends[f])), pAsked.get(f), pFirst);
				}
			}
			lineBest = Math.max(lineBest, scores[f]);
		}
		if (FieldMatcher.DEBUG)
		{
			for (int f = 0; f < pAsked.size(); f++)
			{
				if (scores[f] > 0)
				{
					System.err.println("[match] " + raw.trim() + " | " + pAsked.get(f).aiName + " " + scores[f] + " end=" + ends[f]);
				}
			}
		}
		if (lineBest < FieldMatcher.MIN_SCORE)
		{
			return;
		}
		// the line belongs to the fields it fits best, and among them to the most specific label ("Quote date" over "Quote")
		int longest = 0;
		for (int f = 0; f < pAsked.size(); f++)
		{
			if (scores[f] >= FieldMatcher.MIN_SCORE && scores[f] >= lineBest - 0.15)
			{
				longest = Math.max(longest, ends[f]);
			}
		}
		double groupBest = 0;
		for (int f = 0; f < pAsked.size(); f++)
		{
			if (scores[f] >= FieldMatcher.MIN_SCORE && scores[f] >= lineBest - 0.15 && ends[f] == longest)
			{
				groupBest = Math.max(groupBest, scores[f]);
			}
		}
		int sharers = 0;
		for (int f = 0; f < pAsked.size(); f++)
		{
			if (scores[f] >= FieldMatcher.MIN_SCORE && scores[f] >= groupBest - 0.05 && ends[f] == longest)
			{
				sharers++;
			}
		}
		final LocalContent.Source sameLine = pOcr ? LocalContent.Source.OCR : LocalContent.Source.TEXT;
		final LocalContent.Source nextLine = pOcr ? LocalContent.Source.OCR : LocalContent.Source.NEXT_LINE;
		for (int f = 0; f < pAsked.size(); f++)
		{
			if (scores[f] < FieldMatcher.MIN_SCORE || scores[f] < groupBest - 0.05 || ends[f] != longest)
			{
				continue; // the line belongs to a field it fits better
			}
			final Extraction.Asked a = pAsked.get(f);
			String rest = raw.substring(ends[f]);
			if (rest.matches("^\\s*/.*"))
			{
				FieldMatcher.compound(pBest, pAsked, pFirst, raw, pPage, sameLine);
				continue;
			}
			rest = rest.replaceFirst("^[\\s:：\\-–—|)\\]]+", "").replaceFirst("[\\s|]+$", "").trim();
			rest = rest.split("\\s\\|\\s")[0].trim(); // an OCR table border: the next cell is not part of the value
			if (Pattern.compile("(?i)\\b" + Pattern.quote(raw.substring(0, ends[f]).trim()) + "\\s*:").matcher(rest).find())
			{
				continue; // "Title: General Counsel   Title: Chief Executive Officer": a signature table, not one value
			}
			rest = rest.replaceFirst("(?i)^(name|nom|number)\\s*[:：]?\\s+(?=\\p{Lu}|\\d)", ""); // "Contact | name Robin Achebe"
			String quote = raw.trim();
			LocalContent.Source source = sameLine;
			if (rest.isEmpty() && pIndex + 1 < pLines.length)
			{
				rest = pLines[pIndex + 1].trim();
				quote = raw.trim() + " " + rest;
				source = nextLine;
				if (FieldMatcher.labelLike(rest, pAsked, pFirst))
				{
					continue;
				}
			}
			if (!FieldMatcher.long_(a.spec))
			{
				rest = rest.replaceFirst("(?<=\\p{Ll})\\.\\s+\\p{Lu}.*$", ""); // "hand wash cold, dry flat. Recommended retail price...": the first sentence
			}
			if (rest.isEmpty() || rest.length() > 150 && !FieldMatcher.long_(a.spec))
			{
				continue;
			}
			if (FieldMatcher.heading(rest, pAsked, pFirst))
			{
				continue; // the value reads like a label: a heading, not a value
			}
			final String value = FieldMatcher.value(rest, a.spec);
			if (value != null)
			{
				// a line shared by several fields counts a little less, so a line that names one field wins
				FieldMatcher.keep(pBest, a, new Candidate(value, quote, pPage, source, scores[f] - 0.02 * (sharers - 1)));
			}
		}
	}

	/** "City / State / ZIP  Bayonne, NJ 07002": each part of the label gets its part of the value. */
	private static void compound(final Map<String, Candidate> pBest, final List<Extraction.Asked> pAsked, final Map<FieldSpec, String> pFirst,
		final String pRaw, final int pPage, final LocalContent.Source pSource)
	{
		final String[] slash = pRaw.split("\\s*/\\s*");
		if (slash.length < 2 || slash.length > 5)
		{
			return;
		}
		// the last part holds the last label word(s) and the whole value: "ZIP Bayonne, NJ 07002"
		final String last = slash[slash.length - 1].trim();
		final int space = last.indexOf(' ');
		if (space < 0)
		{
			return;
		}
		final List<String> labels = new ArrayList<>(Arrays.asList(slash).subList(0, slash.length - 1));
		labels.add(last.substring(0, space));
		final List<String> values = new ArrayList<>();
		for (final String v : last.substring(space + 1).split("\\s*,\\s*"))
		{
			values.add(v.trim());
		}
		while (values.size() < labels.size() && !values.isEmpty())
		{
			final String tail = values.remove(values.size() - 1);
			final int sp = tail.lastIndexOf(' ');
			if (sp < 0)
			{
				values.add(tail);
				break;
			}
			values.add(tail.substring(0, sp).trim());
			values.add(tail.substring(sp + 1).trim());
		}
		if (values.size() != labels.size())
		{
			return;
		}
		for (int j = 0; j < labels.size(); j++)
		{
			FieldMatcher.offer(pBest, pAsked, pFirst, labels.get(j), values.get(j), pRaw.trim(), pPage, pSource, pSource == LocalContent.Source.OCR);
		}
	}

	/** "Matières et entretien": a value that starts with a field's word and fits that field's label is a heading. */
	private static boolean heading(final String pValue, final List<Extraction.Asked> pAsked, final Map<FieldSpec, String> pFirst)
	{
		final String firstToken = pValue.trim().split("\\s+")[0];
		if (FieldMatcher.valueLike(firstToken))
		{
			return false; // "V-neck", "1200 Loom Street"
		}
		final Words fw = FieldMatcher.words(firstToken);
		if (fw.words.isEmpty())
		{
			return false;
		}
		final String first = fw.words.iterator().next();
		final Words all = FieldMatcher.words(pValue);
		boolean allLabels = !all.words.isEmpty();
		for (final String w : all.words)
		{
			boolean named = false;
			for (final Extraction.Asked a : pAsked)
			{
				named |= FieldMatcher.matches(w, FieldMatcher.fieldWords(a.spec).words);
			}
			allLabels &= named;
		}
		if (allLabels)
		{
			return true;
		}
		for (final Extraction.Asked a : pAsked)
		{
			if (FieldMatcher.matches(first, FieldMatcher.fieldWords(a.spec).words) && FieldMatcher.fit(all, a, pFirst) >= FieldMatcher.MIN_SCORE)
			{
				return true;
			}
		}
		return false;
	}

	/** A word that starts a value, not a label: digits, a code like V-neck or Q-2026, a single letter, a box. */
	public static boolean valueLike(final String pToken)
	{
		return pToken.length() < 2 || pToken.chars().anyMatch(Character::isDigit) || pToken.matches("\\p{L}+-\\p{L}.*") && !pToken.matches("(?i)e-mail|non-.*");
	}

	private static final Pattern NUMBER = Pattern.compile("[-+]?\\d{1,3}(?:[ \\u00a0\\u202f.,]\\d{3})+(?:[.,]\\d+)?|[-+]?\\d+(?:[.,]\\d+)?");

	private static boolean labelLike(final String pText, final List<Extraction.Asked> pAsked, final Map<FieldSpec, String> pFirst)
	{
		final Words w = FieldMatcher.words(pText);
		for (final Extraction.Asked a : pAsked)
		{
			if (FieldMatcher.fit(w, a, pFirst) >= 0.8)
			{
				return true;
			}
		}
		return false;
	}

	private static boolean long_(final FieldSpec pSpec)
	{
		final Set<String> w = FieldMatcher.fieldWords(pSpec).words;
		return w.contains("description") || w.contains("note") || w.contains("comment") || w.contains("summary");
	}

	private static void keep(final Map<String, Candidate> pBest, final Extraction.Asked pAsked, final Candidate pCandidate)
	{
		final Candidate current = pBest.get(pAsked.aiName);
		if (current == null || pCandidate.weight() > current.weight())
		{
			pBest.put(pAsked.aiName, pCandidate);
		}
	}

	/** How well a label fits a field, language included (0 when the label names another language). */
	private static double fit(final Words pLabel, final Extraction.Asked pAsked, final Map<FieldSpec, String> pFirst)
	{
		final Words field = FieldMatcher.fieldWords(pAsked.spec);
		final String want = pAsked.spec.translatable ? FieldMatcher.lang(pAsked.language) : field.lang;
		if (want != null && pLabel.lang != null && !want.equals(pLabel.lang))
		{
			return 0;
		}
		if (pAsked.spec.translatable && pLabel.lang == null && !pAsked.language.equals(pFirst.get(pAsked.spec)))
		{
			return 0; // an unmarked value belongs to the type's first language only
		}
		double s = FieldMatcher.score(pLabel.words, field.words);
		if (field.lang != null && pLabel.lang == null || field.lang == null && pLabel.lang != null && !pAsked.spec.translatable)
		{
			s *= 0.9;
		}
		return s;
	}

	/** Share of the field's words found in the label (synonyms count), weighted with the share of the label's words used. */
	static double score(final Set<String> pLabel, final Set<String> pField)
	{
		if (pLabel.isEmpty() || pField.isEmpty())
		{
			return 0;
		}
		int fieldHits = 0;
		for (final String f : pField)
		{
			if (FieldMatcher.matches(f, pLabel))
			{
				fieldHits++;
			}
		}
		int labelHits = 0;
		for (final String l : pLabel)
		{
			if (FieldMatcher.matches(l, pField))
			{
				labelHits++;
			}
		}
		final double coverage = (double) fieldHits / pField.size();
		final double precision = (double) labelHits / pLabel.size();
		return coverage < 0.5 ? 0 : 0.7 * coverage + 0.3 * precision;
	}

	private static boolean matches(final String pWord, final Set<String> pIn)
	{
		if (pIn.contains(pWord))
		{
			return true;
		}
		final Set<String> alternatives = FieldMatcher.SYN.get(pWord);
		if (alternatives != null)
		{
			for (final String a : alternatives)
			{
				if (pIn.contains(a))
				{
					return true;
				}
			}
		}
		return false;
	}

	/** The value converted for the field, or null when it does not fit (not a date, not one of the options...). */
	static String value(final String pRaw, final FieldSpec pSpec)
	{
		String v = pRaw == null ? "" : pRaw.trim();
		final Matcher checked = FieldMatcher.CHECKED.matcher(v);
		if (checked.find())
		{
			v = checked.group(1).trim();
		}
		else if (FieldMatcher.EMPTY_BOX.matcher(v).find())
		{
			return null; // boxes, none ticked
		}
		v = v.replaceAll("[\\s,;]+$", "").trim();
		if (v.isEmpty())
		{
			return null;
		}
		switch (pSpec.dataType)
		{
			case OPTION:
			{
				String code = Values.option(v, pSpec.options);
				if (code == null)
				{
					final String folded = Values.fold(v);
					for (final Map.Entry<String, String> o : pSpec.options.entrySet())
					{
						final String label = Values.fold(o.getValue());
						final String key = Values.fold(o.getKey());
						if (!label.isEmpty() && folded.contains(label) || key.length() >= 2 && (" " + folded + " ").contains(" " + key + " ")
							|| folded.length() >= 3 && label.startsWith(folded))
						{
							code = o.getKey();
							break;
						}
					}
				}
				return code;
			}
			case BOOLEAN:
			{
				final String token = Values.fold(v).trim().split("\\s+")[0];
				if (token.contains("-"))
				{
					return null; // "Non-Disclosure", "No-show": not an answer
				}
				final String word = token.replaceAll("[^a-z]", "");
				return word.equals("yes") || word.equals("oui") || word.equals("true") || word.equals("y") ? "true"
					: word.equals("no") || word.equals("non") || word.equals("false") || word.equals("n") ? "false" : null;
			}
			case NUMBER:
			case INTEGER:
			{
				final Matcher n = FieldMatcher.NUMBER.matcher(v);
				if (!n.find())
				{
					return null;
				}
				final Values.Converted c = Values.convert(n.group(), pSpec);
				return c.ok() && c.text != null && !c.text.isEmpty() ? c.text : null;
			}
			case DATE:
			{
				Values.Converted c = Values.convert(v, pSpec);
				if (!c.ok() || c.text == null || c.text.isEmpty())
				{
					final Matcher d = FieldMatcher.DATE_IN_TEXT.matcher(v); // "December 2, 2026 (Effective Date)"
					if (!d.find())
					{
						return null;
					}
					c = Values.convert(d.group(), pSpec);
				}
				return c.ok() && c.text != null && !c.text.isEmpty() ? c.text : null;
			}
			default:
				return FieldMatcher.clip(v, 2000);
		}
	}

	/** E-mail, phone, tax number and web site found anywhere in the text, for fields whose words ask for them. */
	private static Candidate pattern(final LocalContent pContent, final Extraction.Asked pAsked)
	{
		if (pAsked.spec.dataType != FieldSpec.DataType.TEXT)
		{
			return null;
		}
		final Set<String> w = FieldMatcher.fieldWords(pAsked.spec).words;
		final Pattern p = w.contains("email") || w.contains("mail") ? FieldMatcher.EMAIL
			: w.contains("phone") || w.contains("telephone") ? FieldMatcher.PHONE
				: w.contains("tax") || w.contains("ein") ? FieldMatcher.EIN
					: w.contains("website") || w.contains("web") || w.contains("url") ? FieldMatcher.URL : null;
		if (p == null)
		{
			return null;
		}
		for (int i = 0; i < pContent.pages.size(); i++)
		{
			final Matcher m = p.matcher(pContent.pages.get(i));
			if (m.find())
			{
				return new Candidate(m.group().trim(), m.group().trim(), i + 1, pContent.fromImage ? LocalContent.Source.OCR : LocalContent.Source.NEXT_LINE,
					0.6);
			}
		}
		return null;
	}

	/** Words of a text (stemmed), and the language it names (fr, en), if any. */
	static final class Words
	{
		final Set<String> words = new LinkedHashSet<>();
		String lang;
	}

	static Words words(final String pText)
	{
		final Words w = new Words();
		final Matcher mark = FieldMatcher.LANG_MARK.matcher(pText == null ? "" : pText);
		if (mark.find())
		{
			w.lang = mark.group(1).toLowerCase(Locale.ROOT).startsWith("f") ? "fr" : "en";
		}
		final String split = pText == null ? "" : FieldMatcher.LANG_MARK.matcher(pText).replaceAll(" ").replaceAll("([a-z])([A-Z])", "$1 $2").replace('_', ' ');
		for (final String t : Values.fold(split).split("[^a-z0-9]+"))
		{
			if (FieldMatcher.FR.contains(t))
			{
				w.lang = "fr";
			}
			else if (FieldMatcher.EN.contains(t))
			{
				w.lang = "en";
			}
			else if (t.length() > 1 && !FieldMatcher.STOP.contains(t) && !t.matches("\\d+"))
			{
				w.words.add(FieldMatcher.stem(t));
			}
		}
		return w;
	}

	/** Light stemming: plural and a few endings, so "states", "performs", "services" meet "state", "perform", "service". */
	static String stem(final String pWord)
	{
		if (pWord.length() > 4 && pWord.endsWith("s") && !pWord.endsWith("ss"))
		{
			return pWord.substring(0, pWord.length() - 1);
		}
		return pWord;
	}

	static Words fieldWords(final FieldSpec pSpec)
	{
		final Words label = FieldMatcher.words(pSpec.label);
		final Words name = FieldMatcher.words(pSpec.name);
		final Words w = new Words();
		w.words.addAll(label.words.isEmpty() ? name.words : label.words);
		w.lang = label.lang != null ? label.lang : name.lang;
		if (w.lang == null && pSpec.name != null)
		{
			w.lang = pSpec.name.matches(".*[a-z0-9](En|EN)$") ? "en" : pSpec.name.matches(".*[a-z0-9](Fr|FR)$") ? "fr" : null;
		}
		return w;
	}

	private static final Set<String> EN_WORDS = new HashSet<>(Arrays.asList("the", "and", "of", "to", "with", "for", "is", "are", "this", "that", "from",
		"by", "or", "be", "will", "your", "on", "at", "as", "which"));

	private static final Set<String> FR_WORDS = new HashSet<>(Arrays.asList("le", "la", "les", "et", "des", "du", "un", "une", "pour", "avec", "est",
		"sont", "dans", "sur", "par", "au", "aux", "ce", "cette", "qui"));

	/**
	 * The language of a document, "en" or "fr", from its most common short words; null when the text is too short or
	 * mixed (a bilingual sheet keeps its labels' language marks).
	 */
	static String languageOf(final String pText)
	{
		int en = 0;
		int fr = 0;
		final Matcher w = FieldMatcher.WORD.matcher(Values.fold(pText == null ? "" : pText));
		int seen = 0;
		while (w.find() && seen++ < 20000)
		{
			final String word = w.group();
			en += FieldMatcher.EN_WORDS.contains(word) ? 1 : 0;
			fr += FieldMatcher.FR_WORDS.contains(word) ? 1 : 0;
		}
		if (en + fr < 8)
		{
			return null;
		}
		return en >= 3 * fr ? "en" : fr >= 3 * en ? "fr" : null;
	}

	static String lang(final String pTag)
	{
		return pTag == null ? null : pTag.toLowerCase(Locale.ROOT).startsWith("fr") ? "fr" : pTag.toLowerCase(Locale.ROOT).startsWith("en") ? "en" : null;
	}

	private static String clip(final String pText, final int pMax)
	{
		return pText.length() <= pMax ? pText : pText.substring(0, pMax);
	}
}
