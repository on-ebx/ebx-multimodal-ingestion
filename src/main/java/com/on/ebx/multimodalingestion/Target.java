package com.on.ebx.multimodalingestion;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.PrimaryKey;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.SchemaNode;
import com.orchestranetworks.schema.SchemaTypeName;

/**
 * The table a document type fills, and the fields a document of that type is read for.
 *
 * <ul>
 * <li><b>Any table</b>: its fields, groups flattened, become the fields read; computed, automatic, hidden, list and
 * association fields are left out; an enumeration becomes "one of a list" with its labels.</li>
 * <li><b>A PIM product</b> (ebx-pim, Data Model Assistant publication {@code PIM}): the product table's own fields as above
 * (the family is set by the document type), then the attributes the family and its parent families declare for products,
 * with their type, unit, allowed values and whether they are translatable. Attribute values live in
 * {@code /root/ProductAttributeValue}, one row per attribute and language ({@code *} when not translatable).</li>
 * </ul>
 */
final class Target
{
	static final Path PIM_PRODUCT = Path.parse("/root/Product");
	static final Path PIM_FAMILY = Path.parse("/root/Family");
	static final Path PIM_ATTRIBUTE = Path.parse("/root/Attribute");
	static final Path PIM_OPTION = Path.parse("/root/AttributeOption");
	static final Path PIM_FAMILY_ATTRIBUTE = Path.parse("/root/FamilyAttribute");
	static final Path PIM_PRODUCT_VALUE = Path.parse("/root/ProductAttributeValue");
	static final String PIM_ANY_LANGUAGE = "*";

	final Adaptation type;
	final boolean pim;
	final Adaptation dataset;
	final AdaptationTable table;
	final String family;
	final List<String> languages;

	private Target(final Adaptation pType, final Adaptation pDataset, final AdaptationTable pTable)
	{
		this.type = pType;
		this.pim = "PIM_PRODUCT".equals(Records.str(pType, "targetKind"));
		this.dataset = pDataset;
		this.table = pTable;
		this.family = Records.str(pType, "pimFamily");
		final List<String> l = FieldSpec.parseLanguages(Records.str(pType, "languages"));
		this.languages = l.isEmpty() ? Arrays.asList("en-US") : l;
	}

	/** The same target in another dataspace (governed mode: the child dataspace of an approval). */
	Target in(final com.onwbp.adaptation.AdaptationHome pHome) throws TargetException
	{
		final Adaptation dataset = pHome.findAdaptationOrNull(this.dataset.getAdaptationName());
		if (dataset == null)
		{
			throw new TargetException("The dataset " + this.dataset.getAdaptationName().getStringName() + " is not in the dataspace "
				+ pHome.getKey().getName() + ".");
		}
		return new Target(this.type, dataset, dataset.getTable(this.table.getTablePath()));
	}

	/** The target in plain words, for example "product of PIM / Global" or "Suppliers". */
	String label()
	{
		final String table = Target.label(this.table.getTableNode());
		return this.pim ? "product" : table == null ? this.table.getTablePath().format() : table;
	}

	/** The target of a document type; a plain error message when it cannot be found. */
	static Target of(final Adaptation pType) throws TargetException
	{
		final Repository repository = pType.getHome().getRepository();
		final String space = Records.str(pType, "targetDataspace");
		final String name = Records.str(pType, "targetDataset");
		final boolean pim = "PIM_PRODUCT".equals(Records.str(pType, "targetKind"));
		final String tablePath = pim ? Target.PIM_PRODUCT.format() : Records.str(pType, "targetTable");
		final AdaptationHome home = space == null ? null : repository.lookupHome(HomeKey.forBranchName(space));
		if (home == null)
		{
			throw new TargetException("The dataspace “" + space + "” of this document type does not exist.");
		}
		final Adaptation dataset = name == null ? null : home.findAdaptationOrNull(AdaptationName.forName(name));
		if (dataset == null)
		{
			throw new TargetException("The dataset “" + name + "” does not exist in dataspace “" + space + "”.");
		}
		final Path path;
		try
		{
			path = Path.parse(tablePath == null ? "" : tablePath.trim());
		}
		catch (final RuntimeException ex)
		{
			throw new TargetException("“" + tablePath + "” is not a table path (for example /root/Product).");
		}
		final SchemaNode node = dataset.getSchemaNode().getNode(path);
		if (node == null || !node.isTableNode())
		{
			throw new TargetException("The dataset “" + name + "” has no table " + tablePath + ".");
		}
		if (pim && dataset.getSchemaNode().getNode(Target.PIM_FAMILY_ATTRIBUTE) == null)
		{
			throw new TargetException("The dataset “" + name + "” is not a PIM dataset (no family attributes).");
		}
		return new Target(pType, dataset, dataset.getTable(path));
	}

	static final class TargetException extends Exception
	{
		private static final long serialVersionUID = 1L;

		TargetException(final String pMessage)
		{
			super(pMessage);
		}
	}

	// ------------------------------------------------------------------ fields from the target

	/** The fields a document of this type can be read for, built from the target (step "Fill in the fields"). */
	List<FieldSpec> discover()
	{
		final List<FieldSpec> out = new ArrayList<>();
		final Set<String> names = new LinkedHashSet<>();
		int order = 0;
		for (final SchemaNode n : Target.terminals(this.table.getTableOccurrenceRootNode()))
		{
			final String path = n.getPathInAdaptation().format();
			if (this.pim && ("./family".equals(path) || n.isAutoIncrement()))
			{
				continue;
			}
			final FieldSpec f = Target.fromNode(n, this.dataset);
			if (f == null)
			{
				continue;
			}
			f.name = Target.unique(f.name, names);
			f.sortOrder = order += 10;
			out.add(f);
		}
		if (this.pim)
		{
			for (final FieldSpec f : this.attributes())
			{
				f.name = Target.unique(f.name, names);
				f.sortOrder = order += 10;
				out.add(f);
			}
		}
		return out;
	}

	private static String unique(final String pName, final Set<String> pTaken)
	{
		String n = pName;
		for (int i = 2; !pTaken.add(n); i++)
		{
			n = pName + "_" + i;
		}
		return n;
	}

	/** Terminal fields under a node, groups flattened, in model order. */
	static List<SchemaNode> terminals(final SchemaNode pNode)
	{
		final List<SchemaNode> out = new ArrayList<>();
		for (final SchemaNode c : pNode.getNodeChildren())
		{
			if (c.isAssociationNode())
			{
				continue;
			}
			if (c.isTerminalValue())
			{
				out.add(c);
			}
			else if (c.isComplex() && c.getMaxOccurs() == 1)
			{
				out.addAll(Target.terminals(c));
			}
		}
		return out;
	}

	/** A field of a table as a field to read, or null when it cannot be filled from a document. */
	static FieldSpec fromNode(final SchemaNode pNode, final Adaptation pDataset)
	{
		if (pNode.isValueFunction() || pNode.isAutoIncrement() || pNode.getMaxOccurs() != 1 || pNode.isTerminalValueComputed())
		{
			return null;
		}
		try
		{
			if (pNode.getDefaultViewProperties() != null && pNode.getDefaultViewProperties().isHidden())
			{
				return null;
			}
		}
		catch (final RuntimeException ex)
		{
			// no default view information
		}
		final SchemaTypeName t = pNode.getXsTypeName();
		final FieldSpec.DataType type;
		if (t == null || SchemaTypeName.OSD_PASSWORD.equals(t) || SchemaTypeName.OSD_UDA.equals(t) || SchemaTypeName.OSD_UDA_CATALOG.equals(t)
			|| SchemaTypeName.OSD_MEDIA.equals(t) || SchemaTypeName.OSD_RESOURCE.equals(t) || SchemaTypeName.OSD_DATASPACE_KEY.equals(t)
			|| SchemaTypeName.OSD_DATASET_NAME.equals(t) || SchemaTypeName.OSD_LOCALE.equals(t) || SchemaTypeName.XS_TIME.equals(t))
		{
			return null;
		}
		else if (SchemaTypeName.XS_INT.equals(t) || SchemaTypeName.XS_INTEGER.equals(t))
		{
			type = FieldSpec.DataType.INTEGER;
		}
		else if (SchemaTypeName.XS_DECIMAL.equals(t))
		{
			type = FieldSpec.DataType.NUMBER;
		}
		else if (SchemaTypeName.XS_BOOLEAN.equals(t))
		{
			type = FieldSpec.DataType.BOOLEAN;
		}
		else if (SchemaTypeName.XS_DATE.equals(t) || SchemaTypeName.XS_DATETIME.equals(t))
		{
			type = FieldSpec.DataType.DATE;
		}
		else
		{
			type = FieldSpec.DataType.TEXT;
		}
		final String path = FieldSpec.relative(pNode.getPathInAdaptation().format());
		final FieldSpec f = new FieldSpec(FieldSpec.safeName(path.startsWith("./") ? path.substring(2) : path), Target.label(pNode), type,
			FieldSpec.FIELD_PREFIX + path);
		final String description = pNode.getDescription(Locale.US);
		f.hint = description == null || description.trim().isEmpty() ? null : Records.clip(description.trim(), 400);
		f.required = pNode.getMinOccurs() > 0;
		for (final SchemaNode k : pNode.getTableNode().getTablePrimaryKeyNodes())
		{
			if (k.getPathInAdaptation().equals(pNode.getPathInAdaptation()))
			{
				f.keyField = true;
			}
		}
		if (pNode.getFacetOnTableReference() != null)
		{
			f.hint = (f.hint == null ? "" : f.hint + ". ") + "The name or code of a “" + Target.label(pNode.getFacetOnTableReference().getTableNode())
				+ "” record";
		}
		else if (type == FieldSpec.DataType.TEXT && pNode.getFacetEnumeration() != null)
		{
			try
			{
				final List<Object> values = pNode.getFacetEnumeration().getValues();
				if (values != null && !values.isEmpty() && values.size() <= 200)
				{
					f.dataType = FieldSpec.DataType.OPTION;
					for (final Object v : values)
					{
						final String code = pNode.formatToXsString(v);
						final String label = pNode.displayOccurrence(v, true, pDataset.createValueContext(), Locale.US);
						f.options.put(code, label == null || label.isEmpty() ? code : label);
					}
				}
			}
			catch (final RuntimeException ex)
			{
				// a dynamic enumeration: read as text
			}
		}
		return f;
	}

	static String label(final SchemaNode pNode)
	{
		final String l = pNode.getLabel(Locale.US);
		return l == null || l.trim().isEmpty() ? pNode.getPathInSchema().getLastStep().format() : l.trim();
	}

	// ------------------------------------------------------------------ PIM attributes

	/** The product attributes of the family and its parents, in display order, as fields to read. */
	List<FieldSpec> attributes()
	{
		final List<FieldSpec> out = new ArrayList<>();
		if (this.family == null || this.family.isEmpty())
		{
			return out;
		}
		final AdaptationTable families = this.dataset.getTable(Target.PIM_FAMILY);
		final AdaptationTable attributes = this.dataset.getTable(Target.PIM_ATTRIBUTE);
		final Set<String> chain = new LinkedHashSet<>();
		for (String f = this.family; f != null && chain.add(f);)
		{
			final Adaptation node = families.lookupAdaptationByPrimaryKey(PrimaryKey.parseString(f));
			f = node == null ? null : Records.str(node, "parent");
		}
		final Map<String, FieldSpec> byCode = new LinkedHashMap<>();
		for (final String f : chain)
		{
			for (final Adaptation link : Records.select(this.dataset, Target.PIM_FAMILY_ATTRIBUTE, "./family=" + Records.quote(f)))
			{
				final String code = Records.str(link, "attribute");
				if (code == null || byCode.containsKey(code))
				{
					continue;
				}
				final Adaptation a = attributes.lookupAdaptationByPrimaryKey(PrimaryKey.parseString(code));
				if (a == null || !"PRODUCT".equals(Records.str(a, "level")))
				{
					continue;
				}
				final String pimType = Records.str(a, "type");
				if (pimType == null)
				{
					continue;
				}
				final String name = Target.text(a, "name");
				final FieldSpec spec = new FieldSpec(FieldSpec.safeName(code), name == null ? code : name, Target.pimType(pimType),
					FieldSpec.ATTRIBUTE_PREFIX + code);
				final String description = Target.text(a, "description");
				spec.hint = description == null ? null : Records.clip(description, 400);
				spec.unit = Records.str(a, "unit");
				spec.translatable = Records.bool(a, "localizable");
				spec.required = Records.bool(link, "mandatory");
				if ("LIST".equals(pimType))
				{
					final List<Adaptation> options = Records.select(this.dataset, Target.PIM_OPTION, "./attribute=" + Records.quote(code));
					options.sort((x, y) -> Integer.compare(Records.intOf(x, "sortOrder"), Records.intOf(y, "sortOrder")));
					for (final Adaptation o : options)
					{
						final String oc = Records.str(o, "code");
						final String ol = Target.text(o, "label");
						spec.options.put(oc, ol == null ? oc : ol);
					}
				}
				byCode.put(code, spec);
			}
		}
		out.addAll(byCode.values());
		return out;
	}

	static FieldSpec.DataType pimType(final String pType)
	{
		switch (pType)
		{
			case "NUMBER":
				return FieldSpec.DataType.NUMBER;
			case "BOOLEAN":
				return FieldSpec.DataType.BOOLEAN;
			case "DATE":
				return FieldSpec.DataType.DATE;
			case "LIST":
				return FieldSpec.DataType.OPTION;
			default:
				return FieldSpec.DataType.TEXT;
		}
	}

	/** A text field that may be a plain string or a localized value (its English text first). */
	static String text(final Adaptation pRecord, final String pField)
	{
		final Object v;
		try
		{
			v = pRecord.get(IngestionPaths.field(pField));
		}
		catch (final RuntimeException ex)
		{
			return null;
		}
		if (v == null)
		{
			return null;
		}
		if (v instanceof String)
		{
			return ((String) v).trim().isEmpty() ? null : ((String) v).trim();
		}
		if (v instanceof Map)
		{
			for (final Object key : new Object[] { Locale.US, "en-US", Locale.ENGLISH, "en" })
			{
				final Object t = ((Map<?, ?>) v).get(key);
				if (t != null)
				{
					return String.valueOf(t);
				}
			}
			return ((Map<?, ?>) v).isEmpty() ? null : String.valueOf(((Map<?, ?>) v).values().iterator().next());
		}
		return String.valueOf(v);
	}

	// ------------------------------------------------------------------ the fields of a document type

	/** The fields read for this document type, from its "Fields read" rows, in order. */
	List<FieldSpec> fields()
	{
		final List<FieldSpec> out = new ArrayList<>();
		final List<Adaptation> rows = Records.select(this.type.getContainer(), IngestionPaths.TYPE_FIELD, "./type=" + Records.quote(Records.id(this.type)));
		rows.sort((a, b) -> Integer.compare(Records.intOf(a, "sortOrder"), Records.intOf(b, "sortOrder")));
		for (final Adaptation r : rows)
		{
			out.add(Target.spec(r));
		}
		return out;
	}

	static FieldSpec spec(final Adaptation pRow)
	{
		final FieldSpec f = new FieldSpec(Records.str(pRow, "name"), Records.str(pRow, "label"), FieldSpec.DataType.parse(Records.str(pRow, "dataType")),
			Records.str(pRow, "target"));
		f.hint = Records.str(pRow, "hint");
		f.options.putAll(FieldSpec.parseOptions(Records.str(pRow, "options")));
		f.unit = Records.str(pRow, "unit");
		f.translatable = Records.bool(pRow, "translatable");
		f.required = Records.bool(pRow, "required");
		f.keyField = Records.bool(pRow, "keyField");
		f.included = !Boolean.FALSE.equals(pRow.get(IngestionPaths.field("included")));
		f.sortOrder = Records.intOf(pRow, "sortOrder");
		return f;
	}

	/** The row of "Fields read" of a field name in this document type. */
	Adaptation fieldRow(final String pName)
	{
		final List<Adaptation> rows = Records.select(this.type.getContainer(), IngestionPaths.TYPE_FIELD,
			"./type=" + Records.quote(Records.id(this.type)) + " and ./name=" + Records.quote(pName));
		return rows.isEmpty() ? null : rows.get(0);
	}

	/** The language code used in the PIM value tables for a reading ("" means not translatable). */
	static String pimLanguage(final String pLanguage)
	{
		return pLanguage == null || pLanguage.isEmpty() ? Target.PIM_ANY_LANGUAGE : pLanguage;
	}
}
