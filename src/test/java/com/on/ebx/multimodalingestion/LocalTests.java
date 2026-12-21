package com.on.ebx.multimodalingestion;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;

import com.on.ebx.multimodalingestion.local.FieldMatcher;
import com.on.ebx.multimodalingestion.local.FileKind;
import com.on.ebx.multimodalingestion.local.LocalContent;
import com.on.ebx.multimodalingestion.local.LocalReader;

/** Offline checks of the reader without AI: file kinds, labelled lines, value cleaning. No file, no network. */
final class LocalTests
{
	private LocalTests()
	{
	}

	static void run(final BiConsumer<String, Boolean> pCheck)
	{
		LocalTests.runningText(pCheck);
		LocalTests.language(pCheck);
		final BiConsumer<String, Object[]> eq = (w, p) -> pCheck.accept(w + " (expected " + p[0] + ", got " + p[1] + ")",
			p[0] == null ? p[1] == null : p[0].equals(p[1]));
		// file kinds come from the content, not the name
		eq.accept("pdf by content", new Object[] { FileKind.PDF, FileKind.detect("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII), "x.txt") });
		eq.accept("png by content", new Object[] { FileKind.IMAGE, FileKind.detect(new byte[] { (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10 }, "x.pdf") });
		eq.accept("jpeg by content", new Object[] { FileKind.IMAGE, FileKind.detect(new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0 }, "x") });
		eq.accept("xml by content", new Object[] { FileKind.XML, FileKind.detect("<?xml version=\"1.0\"?><a/>".getBytes(StandardCharsets.UTF_8), "x") });
		eq.accept("json by content", new Object[] { FileKind.JSON, FileKind.detect("{\"a\":1}".getBytes(StandardCharsets.UTF_8), "x") });
		eq.accept("text", new Object[] { FileKind.TEXT, FileKind.detect("Legal name Acme".getBytes(StandardCharsets.UTF_8), "notes.txt") });
		pCheck.accept("binary is unknown", FileKind.detect(new byte[] { 0, 1, 2, 3, (byte) 0xF0, 5 }, "x.bin") == FileKind.UNKNOWN);
		pCheck.accept("value-like: digits", FieldMatcher.valueLike("100%"));
		pCheck.accept("value-like: code", FieldMatcher.valueLike("V-neck"));
		pCheck.accept("not value-like: word", !FieldMatcher.valueLike("Neckline"));

		// labelled lines
		final List<Extraction.Asked> asked = Extraction.asked(LocalTests.fields(), Arrays.asList("en-US"));
		final Extraction.Result r = LocalTests.read(asked, "Supplier setup\nLegal name Harborline Textiles LLC\nDate of formation March 14, 2019\n"
			+ "Street 1200 Loom Street\nEmployees 1,250\nBased in the United States? [X] Yes   [ ] No\nMaterials and care / Matieres et entretien\n"
			+ "Neckline V-neck\nAgreement: Mutual Non-Disclosure Agreement\nTitle: General Counsel   Title: Chief Executive Officer\n"
			+ "Contact name Robin Achebe\nThe obligations of confidentiality survive for three (3) years after expiry.");
		eq.accept("plain line", new Object[] { "Harborline Textiles LLC", LocalTests.value(r, "legalName") });
		eq.accept("date with a generic first word", new Object[] { "2019-03-14", LocalTests.value(r, "formationDate") });
		eq.accept("value starting like a label word", new Object[] { "1200 Loom Street", LocalTests.value(r, "street") });
		eq.accept("number with thousands", new Object[] { "1250", LocalTests.value(r, "employees") });
		eq.accept("ticked box", new Object[] { "true", LocalTests.value(r, "domestic") });
		eq.accept("hyphenated value kept", new Object[] { "V-neck", LocalTests.value(r, "neckline") });
		eq.accept("heading is not a value", new Object[] { null, LocalTests.value(r, "care") });
		eq.accept("'Non-' is not an answer", new Object[] { null, LocalTests.value(r, "mutual") });
		eq.accept("signature table skipped", new Object[] { null, LocalTests.value(r, "title") });
		eq.accept("generic noun dropped from value", new Object[] { "Robin Achebe", LocalTests.value(r, "contactName") });
		eq.accept("number in a sentence, with its unit", new Object[] { "3", LocalTests.value(r, "years") });
		pCheck.accept("never pre-accepted", r.values.values().stream().allMatch(f -> f.withoutAi && f.confidence <= 0.85));

		// languages: the marked label goes to the field of that language
		final List<FieldSpec> names = new ArrayList<>();
		names.add(new FieldSpec("name", "Name", FieldSpec.DataType.TEXT, "field:./name"));
		names.add(new FieldSpec("nameEn", "Name (English)", FieldSpec.DataType.TEXT, "field:./nameEn"));
		final Extraction.Result n = LocalTests.read(Extraction.asked(names, Arrays.asList("en-US")),
			"Product name (EN) Fjord linen midi dress\nNom du produit (FR) Robe midi en lin Fjord");
		eq.accept("english name", new Object[] { "Fjord linen midi dress", LocalTests.value(n, "nameEn") });
		eq.accept("french name", new Object[] { "Robe midi en lin Fjord", LocalTests.value(n, "name") });

		// a refused kind says why
		try
		{
			LocalReader.read(new byte[] { 0, 1, 2, 3, (byte) 0xF0, 5 }, "x.bin", asked, 5);
			pCheck.accept("unknown kind refused", false);
		}
		catch (final LocalReader.Refused ex)
		{
			pCheck.accept("unknown kind refused with a reason", ex.getMessage() != null && !ex.getMessage().isEmpty());
		}
		catch (final Exception ex)
		{
			pCheck.accept("unknown kind refused (" + ex + ")", false);
		}
	}

	private static Extraction.Result read(final List<Extraction.Asked> pAsked, final String pText)
	{
		final LocalContent c = new LocalContent(FileKind.TEXT);
		c.pages.add(pText);
		return FieldMatcher.match(c, pAsked);
	}

	private static String value(final Extraction.Result pResult, final String pField)
	{
		final Extraction.Found f = pResult.values.get(pField);
		return f == null ? null : f.value;
	}

	private static List<FieldSpec> fields()
	{
		final List<FieldSpec> out = new ArrayList<>();
		out.add(new FieldSpec("legalName", "Legal name", FieldSpec.DataType.TEXT, "field:./legalName"));
		out.add(new FieldSpec("formationDate", "Formed on", FieldSpec.DataType.DATE, "field:./formationDate"));
		out.add(new FieldSpec("street", "Street", FieldSpec.DataType.TEXT, "field:./street"));
		out.add(new FieldSpec("employees", "Employees", FieldSpec.DataType.INTEGER, "field:./employees"));
		out.add(new FieldSpec("domestic", "Based in the United States", FieldSpec.DataType.BOOLEAN, "field:./domestic"));
		out.add(new FieldSpec("composition", "Composition", FieldSpec.DataType.TEXT, "field:./composition"));
		out.add(new FieldSpec("care", "Care instructions", FieldSpec.DataType.TEXT, "field:./care"));
		out.add(new FieldSpec("neckline", "Neckline", FieldSpec.DataType.TEXT, "field:./neckline"));
		out.add(new FieldSpec("mutual", "Mutual", FieldSpec.DataType.BOOLEAN, "field:./mutual"));
		out.add(new FieldSpec("title", "Title", FieldSpec.DataType.TEXT, "field:./title"));
		out.add(new FieldSpec("contactName", "Billing contact", FieldSpec.DataType.TEXT, "field:./contactName"));
		out.add(new FieldSpec("years", "Confidentiality lasts (years)", FieldSpec.DataType.INTEGER, "field:./years"));
		return out;
	}
	/** Running text: parties, law, signatories, start date, a duration under its heading, an option named in the title. */
	private static void runningText(final BiConsumer<String, Boolean> pCheck)
	{
		final com.on.ebx.multimodalingestion.local.LocalContent c = new com.on.ebx.multimodalingestion.local.LocalContent(
			com.on.ebx.multimodalingestion.local.FileKind.TEXT);
		c.pages.add("Service Agreement\n1. Parties\nThis Agreement is entered into on March 3, 2026 between Alder Mills Ltd. (the \"Provider\") and\n"
			+ "Birch & Co., a Texas company.\n2. Term\nIt lasts two (2) years.\n3. Law\nIt is governed by the laws of the State of Texas, without regard to conflicts.\n"
			+ "By: Casey Lund        By: Drew Moss\nTitle: CEO           Title: CFO");
		final FieldSpec kind = new FieldSpec("kind", "Kind of agreement", FieldSpec.DataType.OPTION, "field:./kind");
		kind.options.put("SVC", "Service agreement");
		kind.options.put("NDA", "Non-disclosure agreement");
		final java.util.List<FieldSpec> fields = java.util.Arrays.asList(kind,
			new FieldSpec("p1", "First party", FieldSpec.DataType.TEXT, "field:./p1"),
			new FieldSpec("p2", "Second party", FieldSpec.DataType.TEXT, "field:./p2"),
			new FieldSpec("start", "Effective on", FieldSpec.DataType.DATE, "field:./start"),
			new FieldSpec("term", "Term (months)", FieldSpec.DataType.INTEGER, "field:./term"),
			new FieldSpec("law", "Governing law", FieldSpec.DataType.TEXT, "field:./law"),
			new FieldSpec("signed", "Signed by", FieldSpec.DataType.TEXT, "field:./signed"));
		final java.util.List<Extraction.Asked> asked = Extraction.asked(fields, java.util.Arrays.asList("en-US"));
		final Extraction.Result r = com.on.ebx.multimodalingestion.local.FieldMatcher.match(c, asked);
		final java.util.function.Function<String, String> v = n -> {
			for (final Extraction.Asked a : asked)
			{
				if (a.spec.name.equals(n) && r.values.get(a.aiName) != null)
				{
					return r.values.get(a.aiName).value;
				}
			}
			return null;
		};
		pCheck.accept("running text: option named in the title (" + v.apply("kind") + ")", "SVC".equals(v.apply("kind")));
		pCheck.accept("running text: first party (" + v.apply("p1") + ")", "Alder Mills Ltd.".equals(v.apply("p1")));
		pCheck.accept("running text: second party (" + v.apply("p2") + ")", "Birch & Co.".equals(v.apply("p2")));
		pCheck.accept("running text: entered into on (" + v.apply("start") + ")", "2026-03-03".equals(v.apply("start")));
		pCheck.accept("running text: years under the Term heading, in months (" + v.apply("term") + ")", "24".equals(v.apply("term")));
		pCheck.accept("running text: governing law (" + v.apply("law") + ")", "State of Texas".equals(v.apply("law")));
		pCheck.accept("running text: signatories side by side (" + v.apply("signed") + ")", "Casey Lund; Drew Moss".equals(v.apply("signed")));
		pCheck.accept("running text: values read without AI are never sure", r.values.values().stream().allMatch(f -> f.withoutAi && f.confidence < 0.9));
	}
	/** A translatable value with no language mark goes to the document's own language. */
	private static void language(final BiConsumer<String, Boolean> pCheck)
	{
		final FieldSpec name = new FieldSpec("name", "Nom du produit", FieldSpec.DataType.TEXT, "field:./name");
		name.translatable = true;
		final java.util.List<Extraction.Asked> asked = Extraction.asked(java.util.Arrays.asList(name), java.util.Arrays.asList("en-US", "fr-FR"));
		final LocalContent fr = new LocalContent(FileKind.TEXT);
		fr.pages.add("Fiche technique\nNom du produit : Robe chemise en popeline\nLa robe est livrée avec une ceinture et des boutons. Elle est "
			+ "lavable en machine pour un entretien simple, dans le respect de la matière et des couleurs.");
		final Extraction.Result r = FieldMatcher.match(fr, asked);
		String where = null;
		for (final Extraction.Asked a : asked)
		{
			if (r.values.containsKey(a.aiName))
			{
				where = a.language;
			}
		}
		pCheck.accept("language: a French sheet fills the French value (" + where + ")", "fr-FR".equals(where));
		final LocalContent en = new LocalContent(FileKind.TEXT);
		en.pages.add("Spec sheet\nNom du produit : Poplin shirt dress\nThe dress comes with a belt and buttons. It is machine washable for easy care, "
			+ "and the colour will stay with the fabric for years.");
		final Extraction.Result r2 = FieldMatcher.match(en, asked);
		String where2 = null;
		for (final Extraction.Asked a : asked)
		{
			if (r2.values.containsKey(a.aiName))
			{
				where2 = a.language;
			}
		}
		pCheck.accept("language: an English sheet fills the English value (" + where2 + ")", "en-US".equals(where2));
	}
}
