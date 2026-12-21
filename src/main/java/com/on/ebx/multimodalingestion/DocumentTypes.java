package com.on.ebx.multimodalingestion;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.onwbp.adaptation.Adaptation;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.Session;

/**
 * Document types seen from a target table: which types fill a given table, and setting one up for a table in one step
 * (the type, then its fields from the table's own fields, as "Fill in the fields" does).
 */
final class DocumentTypes
{
	private DocumentTypes()
	{
	}

	/** The active document types that fill this table of this dataset (in a request's dataspace: of the dataspace it came from). */
	static List<Adaptation> forTable(final Adaptation pModuleDataset, final Adaptation pTargetDataset, final Path pTable)
	{
		final List<Adaptation> out = new ArrayList<>();
		// in a request of the workflow "Read documents with approval", the types of the dataspace it was launched from
		final com.onwbp.adaptation.AdaptationHome home = pTargetDataset.getHome();
		final com.onwbp.adaptation.AdaptationHome master = ApprovalWorkflow.requestOn(home) == null ? home : home.getParentBranch();
		final String space = master == null ? home.getKey().getName() : master.getKey().getName();
		final String dataset = pTargetDataset.getAdaptationName().getStringName();
		final String table = pTable.format();
		for (final Adaptation t : Records.select(pModuleDataset, IngestionPaths.DOCUMENT_TYPE, "./active=true"))
		{
			if (!space.equals(Records.str(t, "targetDataspace")) || !dataset.equals(Records.str(t, "targetDataset")))
			{
				continue;
			}
			final boolean pim = "PIM_PRODUCT".equals(Records.str(t, "targetKind"));
			final String own = pim ? Target.PIM_PRODUCT.format() : Records.str(t, "targetTable");
			if (own != null && DocumentTypes.samePath(own, table))
			{
				out.add(t);
			}
		}
		return out;
	}

	/** True when the table is a PIM product table (it needs a product family, set up in Settings, not in one click). */
	static boolean isPimProducts(final Adaptation pTargetDataset, final Path pTable)
	{
		return Target.PIM_PRODUCT.equals(pTable) && pTargetDataset.getSchemaNode().getNode(Target.PIM_FAMILY_ATTRIBUTE) != null;
	}

	/**
	 * Creates a document type for a table, with every field of the table listed; answers its code. Administrators only:
	 * the caller has checked.
	 */
	static String createForTable(final Session pSession, final Adaptation pModuleDataset, final Adaptation pTargetDataset, final Path pTable)
		throws Exception
	{
		final String tableLabel = Target.label(pTargetDataset.getSchemaNode().getNode(pTable));
		final String base = DocumentTypes.code(pTargetDataset.getAdaptationName().getStringName() + "-" + pTable.getLastStep().format());
		String code = base;
		for (int i = 2; Records.byKey(pModuleDataset, IngestionPaths.DOCUMENT_TYPE, code) != null; i++)
		{
			code = base + "-" + i;
		}
		final String typeCode = code;
		final Map<String, Object> v = new LinkedHashMap<>();
		v.put("code", typeCode);
		v.put("name", Records.clip((tableLabel == null ? pTable.getLastStep().format() : tableLabel) + " document", 120));
		v.put("description", "Set up from the table " + pTable.format() + " of " + pTargetDataset.getAdaptationName().getStringName() + ".");
		v.put("targetKind", "TABLE");
		v.put("targetDataspace", pTargetDataset.getHome().getKey().getName());
		v.put("targetDataset", pTargetDataset.getAdaptationName().getStringName());
		v.put("targetTable", pTable.format());
		v.put("active", Boolean.TRUE);
		Records.write(pSession, pModuleDataset, c -> Records.create(c, pModuleDataset, IngestionPaths.DOCUMENT_TYPE, v));
		DocumentTypes.addMissingFields(pSession, Records.byKey(pModuleDataset, IngestionPaths.DOCUMENT_TYPE, typeCode));
		ModuleLog.get().info("[multimodal-ingestion] document type " + typeCode + " set up for " + pTable.format() + " by "
			+ IngestionAccess.userId(pSession));
		return typeCode;
	}

	/** Adds the target's fields not yet listed on the type; answers how many were added. */
	static int addMissingFields(final Session pSession, final Adaptation pType) throws Exception
	{
		final Adaptation dataset = pType.getContainer();
		final Target target = Target.of(pType);
		final Set<String> have = new HashSet<>();
		final Set<String> names = new HashSet<>();
		for (final Adaptation r : Records.select(dataset, IngestionPaths.TYPE_FIELD, "./type=" + Records.quote(Records.id(pType))))
		{
			have.add(Records.str(r, "target"));
			names.add(Records.str(r, "name"));
		}
		final List<FieldSpec> toAdd = new ArrayList<>();
		for (final FieldSpec f : target.discover())
		{
			if (have.contains(f.target))
			{
				continue;
			}
			String n = f.name;
			for (int i = 2; names.contains(n); i++)
			{
				n = f.name + "_" + i;
			}
			names.add(n);
			f.name = n;
			toAdd.add(f);
		}
		final String typeId = Records.id(pType);
		Records.write(pSession, dataset, c -> {
			for (final FieldSpec f : toAdd)
			{
				final Map<String, Object> v = new LinkedHashMap<>();
				v.put("type", typeId);
				v.put("name", f.name);
				v.put("label", Records.clip(f.label, 200));
				v.put("hint", f.hint);
				v.put("dataType", f.dataType.name());
				v.put("options", f.options.isEmpty() ? null : FieldSpec.formatOptions(f.options));
				v.put("unit", f.unit);
				v.put("translatable", Boolean.valueOf(f.translatable));
				v.put("required", Boolean.valueOf(f.required));
				v.put("keyField", Boolean.valueOf(f.keyField));
				v.put("included", Boolean.TRUE);
				v.put("target", f.target);
				v.put("sortOrder", Integer.valueOf(f.sortOrder));
				Records.create(c, dataset, IngestionPaths.TYPE_FIELD, v);
			}
		});
		return toAdd.size();
	}

	/** Codes of the types as stored on a document ("a,b,c"), and back. */
	static String joinCodes(final List<Adaptation> pTypes)
	{
		final List<String> codes = new ArrayList<>();
		for (final Adaptation t : pTypes)
		{
			codes.add(Records.id(t));
		}
		return String.join(",", codes);
	}

	static List<Adaptation> candidates(final Adaptation pModuleDataset, final String pCodes)
	{
		final List<Adaptation> out = new ArrayList<>();
		if (pCodes == null || pCodes.trim().isEmpty())
		{
			// a type that only reads the lines of another type's table is not a document of its own
			final java.util.Set<String> lineTypes = new java.util.HashSet<>();
			for (final Adaptation t : Records.select(pModuleDataset, IngestionPaths.DOCUMENT_TYPE, "./active=true"))
			{
				if (Records.str(t, "linesType") != null)
				{
					lineTypes.add(Records.str(t, "linesType"));
				}
			}
			for (final Adaptation t : Records.select(pModuleDataset, IngestionPaths.DOCUMENT_TYPE, "./active=true"))
			{
				if (!lineTypes.contains(Records.id(t)))
				{
					out.add(t);
				}
			}
			return out;
		}
		for (final String c : pCodes.split(","))
		{
			final Adaptation t = Records.byKey(pModuleDataset, IngestionPaths.DOCUMENT_TYPE, c.trim());
			if (t != null && Records.bool(t, "active"))
			{
				out.add(t);
			}
		}
		return out;
	}

	static String code(final String pText)
	{
		final String c = Values.fold(pText).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
		return c.isEmpty() ? "type" : c.length() > 50 ? c.substring(0, 50) : c;
	}

	private static boolean samePath(final String pA, final String pB)
	{
		return FieldSpec.relative(pA.trim()).equals(FieldSpec.relative(pB.trim()));
	}
}
