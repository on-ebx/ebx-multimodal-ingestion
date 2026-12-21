package com.on.ebx.multimodalingestion;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.service.LoggingCategory;
import com.orchestranetworks.service.Session;

/**
 * The document types a fresh install starts with, so a demonstration works at once: product spec sheets into the PIM, and
 * supplier setup forms, non-disclosure agreements and quotes into the demo tables of this module. A type is created only when
 * no type with its code exists, and its "Fields read" are built from its target the same way as the "Fill in the fields"
 * action. Nothing is written outside this module's dataset: the PIM is only read here.
 */
final class Seeds
{
	/** Fields never read from a document: audit, workflow and classification fields of the targets. */
	private static final Set<String> NOT_READ = new HashSet<>(Arrays.asList("field:./updatedOn", "field:./updatedBy", "field:./status",
		"field:./gpcBrick", "field:./code"));

	private static final class Seed
	{
		final String code, name, description, kind, dataspace, dataset, table, family, languages;
		final String[] keys;
		final Map<String, String> hints = new LinkedHashMap<>();
		/** What the AI may see of documents of this type ({@link AiPolicy}); whole file unless set. */
		String aiUse = "FILE";
		/** For a document with a table of lines: the code of the line type and the link field of the line table. */
		String linesType;
		String linesLink;

		Seed(final String pCode, final String pName, final String pDescription, final String pKind, final String pDataspace, final String pDataset,
			final String pTable, final String pFamily, final String pLanguages, final String... pKeys)
		{
			this.code = pCode;
			this.name = pName;
			this.description = pDescription;
			this.kind = pKind;
			this.dataspace = pDataspace;
			this.dataset = pDataset;
			this.table = pTable;
			this.family = pFamily;
			this.languages = pLanguages;
			this.keys = pKeys;
		}

		Seed lines(final String pType, final String pLink)
		{
			this.linesType = pType;
			this.linesLink = pLink;
			return this;
		}

		Seed aiUse(final String pLevel)
		{
			this.aiUse = pLevel;
			return this;
		}

		Seed hint(final String pTarget, final String pHint)
		{
			this.hints.put(pTarget, pHint);
			return this;
		}
	}

	private Seeds()
	{
	}

	private static List<Seed> seeds()
	{
		final String demo = IngestionPaths.DATASPACE;
		final String demoSet = IngestionPaths.DEMO_DATASET;
		return Arrays.asList(
			new Seed("PRODUCT_SPEC_DRESS", "Product spec sheet – dresses",
				"A supplier's technical sheet for a dress: names, composition, care, price and the attributes of the Dresses family. "
					+ "Fills a product of the PIM.",
				"PIM_PRODUCT", "PIM", "Global", null, "W-DRESS", "en-US,fr-FR", "field:./id")
					.hint("field:./id", "The style number, SKU or reference of the product, exactly as printed.")
					.hint("field:./name", "The product name in French, when the sheet gives one.")
					.hint("field:./nameEn", "The product name in English.")
					.hint("field:./description", "The marketing description in French, when the sheet gives one.")
					.hint("field:./descriptionEn", "The marketing description in English.")
					.hint("field:./composition", "The fibre composition with percentages, for example 95% cotton, 5% elastane.")
					.hint("field:./price", "The recommended retail price, without the currency symbol."),
			new Seed("PRODUCT_SPEC_KNIT", "Product spec sheet – women's knitwear",
				"A supplier's technical sheet for a sweater or cardigan, with gauge, neckline and sleeve length. Fills a product of the PIM.",
				"PIM_PRODUCT", "PIM", "Global", null, "W-KNIT", "en-US,fr-FR", "field:./id")
					.hint("field:./id", "The style number, SKU or reference of the product, exactly as printed.")
					.hint("field:./nameEn", "The product name in English.")
					.hint("field:./name", "The product name in French, when the sheet gives one."),
			new Seed("SUPPLIER_SETUP", "Supplier setup form",
				"A new supplier's setup or registration form: legal name, tax number, address, contact and payment method.", "TABLE", demo,
				demoSet, "/root/Supplier", null, "en-US", "field:./taxId").aiUse("TEXT_MASKED")
					.hint("field:./taxId", "The federal tax or employer identification number, digits and dashes as printed.")
					.hint("field:./domestic", "Yes when the supplier says it is a United States company."),
			new Seed("NDA", "Non-disclosure agreement",
				"A signed non-disclosure agreement: the parties, when it starts, how long it lasts and which law applies.", "TABLE", demo,
				demoSet, "/root/Contract", null, "en-US", "field:./title").aiUse("TEXT_MASKED")
					.hint("field:./title", "A short title: the kind of agreement and the two parties, for example NDA – Northwind / Contoso.")
					.hint("field:./confidentialityYears", "How many years the confidentiality obligations last after the agreement ends."),
			new Seed("QUOTE_LINE", "Quote line", "One line of a quote's table of items: item, quantity, unit price and amount. Read with its quote.",
				"TABLE", demo, demoSet, "/root/QuoteLine", null, "en-US"),
			new Seed("QUOTE", "Quote", "A quote or estimate: number, customer, dates, currency, total and payment terms, and its lines.", "TABLE", demo,
				demoSet, "/root/Quote", null, "en-US", "field:./number").lines("QUOTE_LINE", "./quote")
					.hint("field:./total", "The grand total of the quote, taxes included when shown, without the currency symbol."));
	}

	static void install(final Repository pRepository, final Session pSession, final LoggingCategory pLog)
	{
		final AdaptationHome home = pRepository.lookupHome(HomeKey.forBranchName(IngestionPaths.DATASPACE));
		final Adaptation dataset = home == null ? null : home.findAdaptationOrNull(AdaptationName.forName(IngestionPaths.DATASET));
		if (dataset == null)
		{
			return;
		}
		int created = 0;
		for (final Seed s : Seeds.seeds())
		{
			if (Records.byKey(dataset, IngestionPaths.DOCUMENT_TYPE, s.code) != null)
			{
				Seeds.repair(pSession, dataset, s, pLog);
				continue;
			}
			try
			{
				Seeds.create(pSession, dataset, s, pLog);
				created++;
			}
			catch (final Exception ex)
			{
				pLog.warn("[multimodal-ingestion] document type " + s.code + " not created: " + (ex.getMessage() == null ? ex.toString() : ex.getMessage()));
			}
		}
		if (created > 0)
		{
			pLog.info("[multimodal-ingestion] " + created + " starter document type(s) created");
		}
	}

	private static void create(final Session pSession, final Adaptation pDataset, final Seed pSeed, final LoggingCategory pLog) throws Exception
	{
		// the type first (inactive while its fields are written), so Target.of can resolve it
		Records.write(pSession, pDataset, c -> {
			final Map<String, Object> v = new LinkedHashMap<>();
			v.put("code", pSeed.code);
			v.put("name", pSeed.name);
			v.put("description", pSeed.description);
			v.put("targetKind", pSeed.kind);
			v.put("targetDataspace", pSeed.dataspace);
			v.put("targetDataset", pSeed.dataset);
			v.put("targetTable", pSeed.table);
			v.put("pimFamily", pSeed.family);
			v.put("languages", pSeed.languages);
			v.put("aiUse", pSeed.aiUse);
			v.put("linesType", pSeed.linesType);
			v.put("linesLink", pSeed.linesLink);
			v.put("active", Boolean.FALSE);
			Records.create(c, pDataset, IngestionPaths.DOCUMENT_TYPE, v);
		});
		final Adaptation type = Records.byKey(pDataset, IngestionPaths.DOCUMENT_TYPE, pSeed.code);
		final List<FieldSpec> fields;
		try
		{
			fields = Target.of(type).discover();
		}
		catch (final Target.TargetException ex)
		{
			// target missing (for example no PIM here): the type stays inactive, an administrator fills it in later
			pLog.info("[multimodal-ingestion] document type " + pSeed.code + " left inactive: " + ex.getMessage());
			return;
		}
		final Set<String> keys = new HashSet<>(Arrays.asList(pSeed.keys));
		Records.write(pSession, pDataset, c -> {
			for (final FieldSpec f : fields)
			{
				final Map<String, Object> v = Seeds.fieldRow(pSeed.code, f);
				if (pSeed.hints.containsKey(f.target))
				{
					v.put("hint", pSeed.hints.get(f.target));
				}
				if (keys.contains(f.target))
				{
					v.put("keyField", Boolean.TRUE);
				}
				if (Seeds.NOT_READ.contains(f.target) && !keys.contains(f.target))
				{
					v.put("included", Boolean.FALSE);
				}
				Records.create(c, pDataset, IngestionPaths.TYPE_FIELD, v);
			}
			final Map<String, Object> on = new LinkedHashMap<>();
			on.put("active", Boolean.TRUE);
			Records.modify(c, Records.byKey(pDataset, IngestionPaths.DOCUMENT_TYPE, pSeed.code), on);
		});
		pLog.info("[multimodal-ingestion] document type " + pSeed.code + " created with " + fields.size() + " field(s)");
	}

	/**
	 * 0.1.0 stored table-field targets as field:/x, so the starter types missed their hints, key field and the fields not to
	 * read. Rows still in that old form are put right once; a row already in the form field:./x is never touched again, so
	 * an administrator's changes stay.
	 */
	private static void repair(final Session pSession, final Adaptation pDataset, final Seed pSeed, final LoggingCategory pLog)
	{
		final java.util.List<Adaptation> old = new java.util.ArrayList<>();
		for (final Adaptation row : Records.select(pDataset, IngestionPaths.TYPE_FIELD, "./type=" + Records.quote(pSeed.code)))
		{
			final String t = Records.str(row, "target");
			if (t != null && t.startsWith(FieldSpec.FIELD_PREFIX + "/"))
			{
				old.add(row);
			}
		}
		if (old.isEmpty())
		{
			return;
		}
		final Set<String> keys = new HashSet<>(Arrays.asList(pSeed.keys));
		try
		{
			Records.write(pSession, pDataset, c -> {
				for (final Adaptation row : old)
				{
					final String target = FieldSpec.normalTarget(Records.str(row, "target"));
					final Map<String, Object> v = new LinkedHashMap<>();
					v.put("target", target);
					if (pSeed.hints.containsKey(target) && Records.str(row, "hint") == null)
					{
						v.put("hint", pSeed.hints.get(target));
					}
					if (keys.contains(target))
					{
						v.put("keyField", Boolean.TRUE);
						v.put("included", Boolean.TRUE);
					}
					else if (Seeds.NOT_READ.contains(target))
					{
						v.put("included", Boolean.FALSE);
					}
					Records.modify(c, row, v);
				}
			});
			pLog.info("[multimodal-ingestion] document type " + pSeed.code + ": " + old.size() + " field target(s) put in the form field:./x");
		}
		catch (final Exception ex)
		{
			pLog.warn("[multimodal-ingestion] document type " + pSeed.code + " not repaired: " + ex);
		}
	}

	/** A "Fields read" row for a field found in the target. */
	static Map<String, Object> fieldRow(final String pTypeId, final FieldSpec pField)
	{
		final Map<String, Object> v = new LinkedHashMap<>();
		v.put("type", pTypeId);
		v.put("name", pField.name);
		v.put("label", Records.clip(pField.label, 200));
		v.put("hint", pField.hint);
		v.put("dataType", pField.dataType.name());
		v.put("options", pField.options.isEmpty() ? null : FieldSpec.formatOptions(pField.options));
		v.put("unit", pField.unit);
		v.put("translatable", Boolean.valueOf(pField.translatable));
		v.put("required", Boolean.valueOf(pField.required));
		v.put("keyField", Boolean.valueOf(pField.keyField));
		v.put("included", Boolean.TRUE);
		v.put("target", pField.target);
		v.put("sortOrder", Integer.valueOf(pField.sortOrder));
		return v;
	}
}
