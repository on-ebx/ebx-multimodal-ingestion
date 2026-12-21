package com.on.ebx.multimodalingestion;

import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Offline tests of the parts of ebx-multimodal-ingestion that need no EBX server: field names, the request to the ebx-connectors
 * document engine, the reading of its answers (recorded in the shape of ebx-connectors' DocumentExtraction), value
 * conversion and the document store. Run by build.sh with the Jackson jars only; no test framework.
 */
public final class OfflineTests
{
	private static int run;
	private static final List<String> FAILED = new ArrayList<>();

	public static void main(final String[] pArgs) throws Exception
	{
		OfflineTests.names();
		OfflineTests.request();
		OfflineTests.answer();
		OfflineTests.refusals();
		OfflineTests.values();
		OfflineTests.masking();
		OfflineTests.workflowArchive();
		OfflineTests.files();
		OfflineTests.options();
		LocalTests.run(OfflineTests::check);
		LayoutCheck.run(OfflineTests::check);
		System.out.println(OfflineTests.run + " checks, " + OfflineTests.FAILED.size() + " failed");
		for (final String f : OfflineTests.FAILED)
		{
			System.out.println("  FAILED " + f);
		}
		System.exit(OfflineTests.FAILED.isEmpty() ? 0 : 1);
	}

	private static byte[] zip(final String pEntry)
	{
		try
		{
			final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
			try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(out))
			{
				z.putNextEntry(new java.util.zip.ZipEntry(pEntry));
				z.write(new byte[] { 1 });
				z.closeEntry();
			}
			return out.toByteArray();
		}
		catch (final java.io.IOException ex)
		{
			throw new IllegalStateException(ex);
		}
	}

	/** Identifiers are masked before text goes to an AI, and put back in its answer. */
	private static void masking()
	{
		final String text = "Supplier: Orchard Lane Mills Inc.\nTax ID: 84-3321907\nSSN 123-45-6789\nIBAN: FR76 3000 6000 0112 3456 7890 189\n"
			+ "Card 4111 1111 1111 1111\nContact: jane.doe@orchard-lane.example, +1 (555) 201-4477\nAccount 000123456789\n"
			+ "Founded 2026-03-14, 250 employees, invoice total 1 250.00\nVAT FR40303265045";
		final Masking.Masked m = Masking.mask(text);
		OfflineTests.check("masking: tax id masked", !m.text.contains("84-3321907"));
		OfflineTests.check("masking: ssn masked", !m.text.contains("123-45-6789"));
		OfflineTests.check("masking: iban masked", !m.text.contains("FR76 3000") && m.text.contains("[IBAN-1]"));
		OfflineTests.check("masking: card masked", !m.text.contains("4111 1111") && m.text.contains("[CARD-1]"));
		OfflineTests.check("masking: e-mail masked", !m.text.contains("jane.doe@") && m.text.contains("[EMAIL-1]"));
		OfflineTests.check("masking: phone masked", !m.text.contains("201-4477"));
		OfflineTests.check("masking: account masked", !m.text.contains("000123456789"));
		OfflineTests.check("masking: vat masked", !m.text.contains("FR40303265045"));
		OfflineTests.check("masking: name kept", m.text.contains("Orchard Lane Mills Inc."));
		OfflineTests.check("masking: date kept", m.text.contains("2026-03-14"));
		OfflineTests.check("masking: small numbers kept", m.text.contains("250 employees") && m.text.contains("1 250.00"));
		OfflineTests.check("masking: unmask restores", m.unmask(m.text).equals(text));
		OfflineTests.check("masking: unmask in an answer", "84-3321907".equals(m.unmask(OfflineTests.placeholderOf(m, "84-3321907"))));
		OfflineTests.check("masking: same value same placeholder", Masking.mask("a 84-3321907 b 84-3321907").count() == 1);
		OfflineTests.check("masking: bad luhn not a card", !Masking.luhnOk("4111 1111 1111 1112"));
		OfflineTests.check("masking: bad iban key not an iban", !Masking.ibanKeyOk("FR76 3000 6000 0112 3456 7890 188"));
		OfflineTests.check("masking: unknown placeholder kept", "[ID-99]".equals(m.unmask("[ID-99]")));
		OfflineTests.check("masking: null and empty", Masking.mask(null).count() == 0 && m.unmask(null) == null);
		final long started = System.nanoTime();
		Masking.mask("1".repeat(20000) + "-" + "2 ".repeat(20000) + "@".repeat(5000));
		OfflineTests.check("masking: hostile text stays fast", System.nanoTime() - started < 2_000_000_000L);
		OfflineTests.check("pages marked for the AI", AiGateway.withPages(java.util.Arrays.asList("one", "two")).contains("=== Page 2 ===\ntwo"));
		OfflineTests.check("quote found on its page", AiGateway.pageOf("Tax  ID: 84-3321907", java.util.Arrays.asList("Name", "x\ntax id: 84-3321907 y")) == 2);
		try
		{
			final java.util.Map<String, Object> u = Extraction.usage(Extraction.MAPPER.readTree("{\"model\":\"m-1\",\"inputTokens\":1200,\"outputTokens\":-3}"));
			OfflineTests.check("usage read when reported", "m-1".equals(u.get("model")) && Integer.valueOf(1200).equals(u.get("inputTokens"))
				&& !u.containsKey("outputTokens"));
			OfflineTests.check("usage empty when not reported", Extraction.usage(Extraction.MAPPER.readTree("{}")).isEmpty());
		}
		catch (final Exception ex)
		{
			OfflineTests.check("usage: " + ex, false);
		}
		final FieldSpec item = new FieldSpec("item", "Item", FieldSpec.DataType.TEXT, "field:./item");
		final FieldSpec qty = new FieldSpec("quantity", "Quantity", FieldSpec.DataType.INTEGER, "field:./quantity");
		final java.util.List<FieldSpec> lineFields = java.util.Arrays.asList(item, qty);
		final java.util.List<java.util.Map<String, String>> lines = Lines.parse("[{\"item\":\"Linen dress\",\"Quantity\":600,\"other\":1},"
			+ "{\"item\":\"\"},{\"item\":\"Tags\",\"quantity\":\"850\"},\"junk\"]", lineFields);
		OfflineTests.check("lines: one map per line, keys matched without case", lines.size() == 2 && "600".equals(lines.get(0).get("quantity"))
			&& "Tags".equals(lines.get(1).get("item")) && !lines.get(0).containsKey("other"));
		OfflineTests.check("lines: an object holding the array", Lines.parse("{\"lines\":[{\"item\":\"A\"}]}", lineFields).size() == 1);
		OfflineTests.check("lines: not JSON gives none", Lines.parse("Linen dress, 600", lineFields).isEmpty() && Lines.parse(null, lineFields).isEmpty());
		OfflineTests.check("lines: the hint names every line field", Lines.field(lineFields).hint.contains("item (Item)") && Lines.field(lineFields).hint
			.contains("quantity (Quantity)"));
		final StringBuilder many = new StringBuilder("[");
		for (int i = 0; i < 300; i++)
		{
			many.append(i == 0 ? "" : ",").append("{\"item\":\"x").append(i).append("\"}");
		}
		OfflineTests.check("lines: at most " + Lines.MAX_LINES, Lines.parse(many.append(']').toString(), lineFields).size() == Lines.MAX_LINES);
		OfflineTests.check("fingerprint is SHA-256", Reuse.fingerprint("abc").equals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));
		OfflineTests.check("policy levels only get stricter", AiPolicy.Level.FILE.stricter(AiPolicy.Level.NONE) == AiPolicy.Level.NONE
			&& AiPolicy.Level.NONE.stricter(AiPolicy.Level.FILE) == AiPolicy.Level.NONE && AiPolicy.Level.ofCode(null) == AiPolicy.Level.FILE);
	}

	/** The workflow model shipped in the war: the Staging archive holds an EBX archive of the model's dataset. */
	private static void workflowArchive() throws java.io.IOException
	{
		try (java.io.InputStream in = OfflineTests.class.getResourceAsStream("workflow/MultimodalIngestionApproval-staging.zip"))
		{
			OfflineTests.check("workflow: Staging archive in the module", in != null);
			if (in == null)
			{
				return;
			}
			final java.util.List<String> names = new java.util.ArrayList<>();
			String header = "";
			try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(WorkflowArchive.model(in))))
			{
				for (java.util.zip.ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry())
				{
					names.add(e.getName());
					if ("header.xml".equals(e.getName()))
					{
						header = new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
					}
				}
			}
			OfflineTests.check("workflow: model archive has its header and the model's content", names.contains("header.xml")
				&& names.stream().filter(n -> n.startsWith("MultimodalIngestionApproval.cf/")).count() == 5);
			OfflineTests.check("workflow: model archive is for the workflow definitions", header.contains("homeName=\"Bebx-workflow-definitions\""));
		}
		final java.io.ByteArrayOutputStream hostile = new java.io.ByteArrayOutputStream();
		try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(hostile))
		{
			zip.putNextEntry(new java.util.zip.ZipEntry("model/../../etc/passwd"));
			zip.write(1);
			zip.closeEntry();
		}
		boolean refused = false;
		try
		{
			WorkflowArchive.model(new java.io.ByteArrayInputStream(hostile.toByteArray()));
		}
		catch (final java.io.IOException ex)
		{
			refused = true;
		}
		OfflineTests.check("workflow: an entry leaving the archive's folder is refused", refused);
	}

	private static String placeholderOf(final Masking.Masked pMasked, final String pOriginal)
	{
		final java.util.regex.Matcher m = Masking.PLACEHOLDER.matcher(pMasked.text);
		while (m.find())
		{
			if (pOriginal.equals(pMasked.unmask(m.group())))
			{
				return m.group();
			}
		}
		return "";
	}

	private static void check(final String pWhat, final boolean pOk)
	{
		OfflineTests.run++;
		if (!pOk)
		{
			OfflineTests.FAILED.add(pWhat);
		}
	}

	private static void eq(final String pWhat, final Object pExpected, final Object pActual)
	{
		OfflineTests.check(pWhat + " (expected " + pExpected + ", got " + pActual + ")", pExpected == null ? pActual == null : pExpected.equals(pActual));
	}

	// ------------------------------------------------------------------

	private static void names()
	{
		eq("safe name from a path", "dimensions_height", FieldSpec.safeName("./dimensions/height"));
		eq("safe name drops accents", "Poids_net", FieldSpec.safeName("Poids net"));
		eq("safe name starting with a digit", "f_3D_view", FieldSpec.safeName("3D view"));
		eq("safe name of nothing", "field", FieldSpec.safeName("  "));
		check("safe name length", FieldSpec.safeName("x".repeat(200)).length() <= 48);
		final FieldSpec name = new FieldSpec("name", "Product name", FieldSpec.DataType.TEXT, "field:./name");
		name.translatable = true;
		eq("ai name, translatable", "name__fr_FR", name.aiName("fr-FR"));
		eq("ai name, single reading", "name", name.aiName(""));
		check("ai name matches the engine's rule", name.aiName("en-US").matches("[A-Za-z_][A-Za-z0-9_]{0,63}"));
		eq("languages", Arrays.asList("en-US", "fr-FR"), FieldSpec.parseLanguages(" en-US, fr-FR ,en-US"));
		eq("target path", "./name", name.fieldPath());
		final FieldSpec color = new FieldSpec("COLOR", "Color", FieldSpec.DataType.OPTION, "attribute:COLOR");
		eq("attribute code", "COLOR", color.attributeCode());
		check("attribute has no path", color.fieldPath() == null);
		// EBX gives table-field paths as /x: the target must still resolve relative to the record (bug found 2026-12-18)
		eq("absolute path made relative", "./id", new FieldSpec("id", "Id", FieldSpec.DataType.TEXT, "field:/id").fieldPath());
		eq("relative path kept", "./id", FieldSpec.relative("./id"));
		eq("bare name made relative", "./id", FieldSpec.relative("id"));
		eq("normal target", "field:./nameEn", FieldSpec.normalTarget("field:/nameEn"));
		eq("attribute target untouched", "attribute:FIT", FieldSpec.normalTarget("attribute:FIT"));
	}

	private static List<FieldSpec> specs()
	{
		final FieldSpec sku = new FieldSpec("sku", "SKU", FieldSpec.DataType.TEXT, "field:./sku");
		sku.keyField = true;
		final FieldSpec name = new FieldSpec("name", "Product name", FieldSpec.DataType.TEXT, "field:./name");
		name.translatable = true;
		final FieldSpec weight = new FieldSpec("WEIGHT", "Net weight", FieldSpec.DataType.NUMBER, "attribute:WEIGHT");
		weight.unit = "kg";
		final FieldSpec color = new FieldSpec("COLOR", "Color", FieldSpec.DataType.OPTION, "attribute:COLOR");
		color.options.put("BLK", "Black");
		color.options.put("WHT", "White");
		final FieldSpec skipped = new FieldSpec("internal", "Internal note", FieldSpec.DataType.TEXT, "field:./note");
		skipped.included = false;
		return Arrays.asList(sku, name, weight, color, skipped);
	}

	private static void request() throws Exception
	{
		final List<Extraction.Asked> asked = Extraction.asked(OfflineTests.specs(), Arrays.asList("en-US", "fr-FR"));
		eq("asked count (sku, name x2, weight, color; excluded left out)", 5, asked.size());
		eq("asked order", "name__en_US", asked.get(1).aiName);
		final JsonNode fields = Extraction.MAPPER.readTree(Extraction.fieldsJson(asked));
		eq("fields json size", 5, fields.size());
		eq("type of a number", "decimal", fields.get(3).path("type").asText());
		check("unit in the description", fields.get(3).path("description").asText().contains("In kg, without the unit"));
		check("language in the description", fields.get(2).path("description").asText().contains("In French only"));
		check("options in the description", fields.get(4).path("description").asText().contains("BLK (Black); WHT (White)"));
		final Map<String, String> inputs = Extraction.inputs("spec.pdf", "%PDF-1.4".getBytes(StandardCharsets.US_ASCII), asked, 0.9);
		eq("inputs name", "spec.pdf", inputs.get("name"));
		eq("inputs threshold", "0.9", inputs.get("threshold"));
		eq("inputs content", "JVBERi0xLjQ=", inputs.get("content"));
	}

	/** An answer in the shape ebx-connectors' DocumentExtraction.item writes, wrapped as connectors_call answers it. */
	static final String RECORDED = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"...\"}],\"isError\":false,"
		+ "\"structuredContent\":{\"connector\":\"Documents\",\"operation\":\"extract\",\"durationMs\":5123,\"document\":{"
		+ "\"document\":\"spec.pdf\",\"pages\":2,\"sku\":\"AX-1042\",\"name__en_US\":\"Mesh office chair\",\"WEIGHT\":12.5,\"COLOR\":\"Black\","
		+ "\"_confidence\":{\"sku\":0.97,\"name__en_US\":0.9,\"WEIGHT\":0.5,\"COLOR\":0.85},\"_minConfidence\":0.9,"
		+ "\"_sources\":{\"sku\":\"spec.pdf p.1: \\\"Item AX-1042\\\"\"},"
		+ "\"_evidence\":{\"sku\":{\"page\":1,\"snippet\":\"Item AX-1042\",\"verified\":true,\"confidence\":0.97},"
		+ "\"name__en_US\":{\"page\":1,\"snippet\":\"Mesh office chair\",\"verified\":true,\"confidence\":0.9},"
		+ "\"WEIGHT\":{\"page\":2,\"snippet\":\"Net weight 12,5 kg\",\"verified\":false,\"confidence\":0.95},"
		+ "\"COLOR\":{\"page\":1,\"snippet\":\"Colour: black\",\"verified\":true,\"confidence\":0.85}},"
		+ "\"_proposed\":[\"WEIGHT\",\"COLOR\"]}}}}";

	private static void answer() throws Exception
	{
		final List<Extraction.Asked> asked = Extraction.asked(OfflineTests.specs(), Arrays.asList("en-US", "fr-FR"));
		final ConnectorsClient client = new ConnectorsClient(m -> {
			final JsonNode sent;
			try
			{
				sent = Extraction.MAPPER.readTree(m);
			}
			catch (final java.io.IOException ex)
			{
				throw new ConnectorsClient.Failure(ConnectorsClient.Failure.Kind.DOCUMENT, ex.toString());
			}
			OfflineTests.eq("tool called", "connectors_call", sent.path("params").path("name").asText());
			OfflineTests.eq("operation", "extract", sent.path("params").path("arguments").path("operation").asText());
			OfflineTests.check("inputs sent as JSON text", sent.path("params").path("arguments").path("inputs").isTextual());
			return OfflineTests.RECORDED;
		});
		final JsonNode item;
		try
		{
			item = client.extract("Documents", Extraction.inputs("spec.pdf", new byte[] { 1 }, asked, 0.9));
		}
		catch (final ConnectorsClient.Failure f)
		{
			OfflineTests.check("extract answered: " + f.getMessage(), false);
			return;
		}
		final Extraction.Result r = Extraction.read(item, asked);
		eq("pages", 2, r.pages);
		eq("values found (french name absent)", 4, r.values.size());
		eq("sku value", "AX-1042", r.values.get("sku").value);
		eq("number given as JSON number", "12.5", r.values.get("WEIGHT").value);
		eq("unverified quote kept", Boolean.FALSE, r.values.get("WEIGHT").verified);
		eq("confidence kept by the engine", 0.5, r.values.get("WEIGHT").confidence);
		eq("page of evidence", 2, r.values.get("WEIGHT").page);
		check("not from an image", !r.readFromImage);
		eq("option by label", "BLK", Values.convert(r.values.get("COLOR").value, OfflineTests.specs().get(3)).value);
		// an image read by the model
		final JsonNode image = Extraction.MAPPER.readTree("{\"document\":\"photo.jpg\",\"pages\":1,\"readBy\":\"model (attachment, not checked against a text)\","
			+ "\"sku\":\"AX-1042\",\"_confidence\":{\"sku\":0.7},\"_evidence\":{\"sku\":{\"page\":1,\"snippet\":\"AX-1042\",\"verified\":false,\"confidence\":0.98}}}");
		final Extraction.Result ri = Extraction.read(image, asked);
		check("read from an image", ri.readFromImage);
		eq("image confidence capped", 0.7, ri.values.get("sku").confidence);
		// a scanned PDF without vision: nothing found, a note
		final JsonNode scan = Extraction.MAPPER.readTree("{\"document\":\"scan.pdf\",\"pages\":3,\"note\":\"no text layer (scanned document?)\",\"_confidence\":{}}");
		final Extraction.Result rs = Extraction.read(scan, asked);
		eq("scan: nothing", 0, rs.values.size());
		check("scan: note", rs.note != null && rs.note.contains("no text layer"));
	}

	private static void refusals()
	{
		final String closed = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"isError\":true,\"structuredContent\":{\"error\":\"[CN-PREVIEW-CLOSED] The documents function is closed\"}}}";
		try
		{
			ConnectorsClient.read(closed, "Documents");
			check("closed is refused", false);
		}
		catch (final ConnectorsClient.Failure f)
		{
			eq("closed kind", ConnectorsClient.Failure.Kind.CLOSED, f.kind);
			check("closed says what to do", f.getMessage().contains("-Debx.connectors.preview"));
		}
		final String noModel = "{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32000,\"message\":\"property llm.connector must name an LLM connector\"}}";
		try
		{
			ConnectorsClient.read(noModel, "Documents");
			check("no model is refused", false);
		}
		catch (final ConnectorsClient.Failure f)
		{
			eq("no model kind", ConnectorsClient.Failure.Kind.NOT_SET_UP, f.kind);
		}
		try
		{
			ConnectorsClient.read("not json", "Documents");
			check("garbage is refused", false);
		}
		catch (final ConnectorsClient.Failure f)
		{
			eq("garbage kind", ConnectorsClient.Failure.Kind.DOCUMENT, f.kind);
		}
	}

	private static void values()
	{
		final FieldSpec n = new FieldSpec("n", "n", FieldSpec.DataType.NUMBER, "field:./n");
		eq("number with comma decimal", new BigDecimal("12.5"), Values.convert("12,5 kg", n).value);
		eq("number with thousands", new BigDecimal("1234.5"), Values.convert("1,234.50", n).value);
		eq("european thousands", new BigDecimal("1234.5"), Values.convert("1.234,5", n).value);
		eq("comma thousands only", new BigDecimal("1234"), Values.convert("1,234", n).value);
		eq("currency sign", new BigDecimal("12"), Values.convert("€ 12", n).value);
		check("not a number", !Values.convert("twelve", n).ok());
		final FieldSpec i = new FieldSpec("i", "i", FieldSpec.DataType.INTEGER, "field:./i");
		eq("integer", Integer.valueOf(3), Values.convert("3.0", i).value);
		check("integer with decimals refused", !Values.convert("3.5", i).ok());
		final FieldSpec b = new FieldSpec("b", "b", FieldSpec.DataType.BOOLEAN, "field:./b");
		eq("oui", Boolean.TRUE, Values.convert("Oui", b).value);
		eq("no", Boolean.FALSE, Values.convert("no", b).value);
		final FieldSpec d = new FieldSpec("d", "d", FieldSpec.DataType.DATE, "field:./d");
		eq("iso date", "2026-03-04", Values.convert("2026-03-04", d).text);
		eq("written date", "2026-03-04", Values.convert("March 4, 2026", d).text);
		eq("day first", "2026-03-04", Values.convert("04/03/2026", d).text);
		check("not a date", !Values.convert("soon", d).ok());
		eq("empty is nothing", "", Values.convert("  ", d).text);
		check("same numbers", Values.same("12,50", "12.5", n));
		check("same text ignoring case and accents", Values.same("Chaise Bleue", "chaise bleue", new FieldSpec("t", "t", FieldSpec.DataType.TEXT, "field:./t")));
	}

	private static void files() throws Exception
	{
		eq("pdf by bytes", DocumentFiles.Format.PDF, DocumentFiles.detect("x.bin", "%PDF-1.7".getBytes(StandardCharsets.US_ASCII)));
		eq("png by bytes", DocumentFiles.Format.PNG, DocumentFiles.detect("x", new byte[] { (byte) 0x89, 'P', 'N', 'G' }));
		eq("jpeg by bytes", DocumentFiles.Format.JPEG, DocumentFiles.detect("x", new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0 }));
		eq("docx by its entries, whatever its name", DocumentFiles.Format.DOCX, DocumentFiles.detect("renamed.bin", OfflineTests.zip("word/document.xml")));
		eq("xlsx by its entries", DocumentFiles.Format.XLSX, DocumentFiles.detect("a.xlsx", OfflineTests.zip("xl/workbook.xml")));
		check("a plain zip is refused", DocumentFiles.detect("a.zip", OfflineTests.zip("readme.txt")) == null);
		eq("xml by content", DocumentFiles.Format.XML, DocumentFiles.detect("x.txt", "<?xml version=\"1.0\"?><a/>".getBytes(StandardCharsets.UTF_8)));
		eq("json by content", DocumentFiles.Format.JSON, DocumentFiles.detect("x", "{\"a\":1}".getBytes(StandardCharsets.UTF_8)));
		check("old Word refused", DocumentFiles.detect("a.doc", new byte[] { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0 }) == null
			&& DocumentFiles.isOldWord("a.doc", new byte[] { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0 }));
		check("xml is read without AI", !DocumentFiles.Format.XML.aiReads && DocumentFiles.Format.PDF.aiReads);
		check("a .pdf that is not a pdf is refused", DocumentFiles.detect("fake.pdf", "hello".getBytes(StandardCharsets.US_ASCII)) == null);
		eq("text by name", DocumentFiles.Format.TXT, DocumentFiles.detect("notes.txt", "hello".getBytes(StandardCharsets.US_ASCII)));
		eq("safe file name", "spec.pdf", DocumentFiles.safeFileName("C:\\Users\\x\\spec.pdf"));
		eq("safe file name strips leading dots", "passwd", DocumentFiles.safeFileName("../../etc/../.passwd"));
		final File root = Files.createTempDirectory("docs").toFile();
		final DocumentFiles store = new DocumentFiles(root);
		final String rel = store.store(12, "../spec sheet.pdf", "%PDF".getBytes(StandardCharsets.US_ASCII));
		eq("stored path", "12/spec sheet.pdf", rel);
		eq("read back", "%PDF", new String(store.read(rel), StandardCharsets.US_ASCII));
		try
		{
			store.read("../../etc/passwd");
			check("escape refused", false);
		}
		catch (final java.io.IOException ex)
		{
			check("escape refused", ex.getMessage().contains("outside"));
		}
		store.delete(rel);
		check("deleted with its folder", !new File(root, "12").exists());
	}

	private static void options()
	{
		final Map<String, String> o = FieldSpec.parseOptions("BLK=Black\n  WHT = White \nRED\n\n");
		eq("options parsed", 3, o.size());
		eq("option label", "White", o.get("WHT"));
		eq("option without label", "RED", o.get("RED"));
		eq("options formatted", "BLK=Black\nWHT=White\nRED=RED", FieldSpec.formatOptions(o));
	}
}
