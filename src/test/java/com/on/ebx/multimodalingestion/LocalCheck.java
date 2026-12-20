package com.on.ebx.multimodalingestion;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.on.ebx.multimodalingestion.local.LocalContent;
import com.on.ebx.multimodalingestion.local.LocalReader;

/**
 * Reads the synthetic samples without AI and compares with their expected values (samples/expected.json and
 * samples/batch2/expected.json). Not a pass/fail test: a report of what the non-AI path finds, run by build.sh with
 * {@code LOCAL_CHECK=1}. Usage: LocalCheck &lt;samples folder&gt;...
 */
public final class LocalCheck
{
	public static void main(final String[] pArgs) throws Exception
	{
		final JsonNode defs = Extraction.MAPPER.readTree(LocalCheck.class.getResourceAsStream("/local-fields.json"));
		int right = 0;
		int wrong = 0;
		int missed = 0;
		for (final String folder : pArgs)
		{
			final JsonNode expected = Extraction.MAPPER.readTree(new File(folder, "expected.json"));
			for (final Iterator<Map.Entry<String, JsonNode>> it = expected.fields(); it.hasNext();)
			{
				final Map.Entry<String, JsonNode> e = it.next();
				final String type = e.getValue().path("type").asText();
				final String table = type.startsWith("PRODUCT_SPEC") ? "Dress" : type.equals("SUPPLIER_SETUP") ? "Supplier" : type.equals("NDA") ? "Contract" : "Quote";
				final List<FieldSpec> fields = LocalCheck.fields(defs.path(table));
				final List<Extraction.Asked> asked = Extraction.asked(fields, java.util.Arrays.asList("en-US", "fr-FR"));
				final byte[] content = Files.readAllBytes(new File(folder, e.getKey()).toPath());
				System.out.println("\n== " + e.getKey() + " (" + table + ")");
				final Extraction.Result r;
				try
				{
					r = LocalReader.read(content, e.getKey(), asked, 120);
				}
				catch (final LocalReader.Refused ex)
				{
					System.out.println("   refused: " + ex.getMessage());
					continue;
				}
				System.out.println("   " + r.note);
				final JsonNode want = e.getValue().path("values");
				for (final Extraction.Asked a : asked)
				{
					final String key = a.spec.name;
					if (!want.has(key) || a.spec.translatable && !"en-US".equals(a.language) && !key.equals("name"))
					{
						continue;
					}
					final Extraction.Found f = r.values.get(a.aiName);
					final String exp = want.get(key).asText();
					if (f == null)
					{
						missed++;
						System.out.println("   MISSED " + a.aiName + "   expected: " + exp);
					}
					else if (LocalCheck.same(f.value, exp))
					{
						right++;
						System.out.println("   ok     " + a.aiName + " = " + f.value + "  (" + Math.round(f.confidence * 100) + "%, \"" + f.quote + "\")");
					}
					else
					{
						wrong++;
						System.out.println("   WRONG  " + a.aiName + " = " + f.value + "   expected: " + exp + "  (\"" + f.quote + "\")");
					}
				}
			}
		}
		System.out.println("\nwithout AI: " + right + " right, " + wrong + " wrong, " + missed + " missed");
	}

	static boolean same(final String pGot, final String pExpected)
	{
		final String g = Values.fold(pGot);
		final String x = Values.fold(pExpected);
		if (g.equals(x))
		{
			return true;
		}
		try
		{
			return new BigDecimal(pGot.replace(",", "")).compareTo(new BigDecimal(pExpected.replace(",", ""))) == 0;
		}
		catch (final NumberFormatException ex)
		{
			return g.replaceAll("[^a-z0-9]", "").equals(x.replaceAll("[^a-z0-9]", ""));
		}
	}

	static List<FieldSpec> fields(final JsonNode pDefs)
	{
		final List<FieldSpec> out = new ArrayList<>();
		for (final JsonNode d : pDefs)
		{
			final FieldSpec f = new FieldSpec(d.path("name").asText(), d.path("label").asText(), FieldSpec.DataType.parse(d.path("type").asText()),
				"field:./" + d.path("name").asText());
			d.path("options").fields().forEachRemaining(o -> f.options.put(o.getKey(), o.getValue().asText()));
			f.translatable = d.path("translatable").asBoolean(false);
			out.add(f);
		}
		return out;
	}

	static void dump(final LocalContent pContent)
	{
		pContent.pairs.forEach(p -> System.out.println("      " + p));
	}
}
