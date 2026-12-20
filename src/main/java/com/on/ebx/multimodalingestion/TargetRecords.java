package com.on.ebx.multimodalingestion;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.PrimaryKey;
import com.onwbp.adaptation.RequestResult;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.SchemaNode;
import com.orchestranetworks.schema.SchemaTypeName;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.Procedure;
import com.orchestranetworks.service.ProcedureContext;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;

/**
 * Reads and writes the records of the target: finds the record a document matches (by the fields marked "Used to find an
 * existing record"), reads its current values for the review page, and writes the approved values.
 *
 * <p>Writing runs with the <b>steward's own session</b> and without extra privileges: EBX permissions, validation and
 * triggers apply exactly as if the steward had typed the values. Nothing is written when one value cannot be converted.
 */
final class TargetRecords
{
	/** A value to write: the field, its language ("" when not translatable) and its converted value. */
	static final class Write
	{
		final FieldSpec field;
		final String language;
		final Values.Converted value;

		Write(final FieldSpec pField, final String pLanguage, final Values.Converted pValue)
		{
			this.field = pField;
			this.language = pLanguage == null ? "" : pLanguage;
			this.value = pValue;
		}
	}

	private final Target target;

	TargetRecords(final Target pTarget)
	{
		this.target = pTarget;
	}

	// ------------------------------------------------------------------ matching

	/**
	 * The existing record whose key fields equal the values read (all of them, at least one given), or null. Key fields that
	 * are PIM attributes are not used for matching.
	 */
	Adaptation match(final Map<String, String> pValuesByField, final List<FieldSpec> pFields)
	{
		final StringBuilder predicate = new StringBuilder();
		for (final FieldSpec f : pFields)
		{
			if (!f.keyField || f.fieldPath() == null)
			{
				continue;
			}
			final String text = pValuesByField.get(f.name);
			if (text == null || text.trim().isEmpty())
			{
				continue;
			}
			final Values.Converted c = Values.convert(text, f);
			final SchemaNode node = this.node(f);
			if (!c.ok() || c.value == null || node == null)
			{
				continue;
			}
			predicate.append(predicate.length() == 0 ? "" : " and ").append(f.fieldPath()).append('=').append(Records.quote(node.formatToXsString(
				TargetRecords.forNode(node, c.value))));
		}
		if (predicate.length() == 0)
		{
			return null;
		}
		try
		{
			final RequestResult r = this.target.table.createRequestResult(predicate.toString());
			try
			{
				return r.nextAdaptation();
			}
			finally
			{
				r.close();
			}
		}
		catch (final RuntimeException ex)
		{
			return null;
		}
	}

	SchemaNode node(final FieldSpec pField)
	{
		final String path = pField.fieldPath();
		return path == null ? null : this.target.table.getTableOccurrenceRootNode().getNode(Path.parse(path));
	}

	/** The current value of a field on a record, as text, or null. */
	String current(final Adaptation pRecord, final FieldSpec pField, final String pLanguage)
	{
		if (pRecord == null)
		{
			return null;
		}
		if (pField.isAttribute())
		{
			final Adaptation row = this.valueRow(Records.str(pRecord, "id"), pField.attributeCode(), Target.pimLanguage(pLanguage));
			return row == null ? null : TargetRecords.attributeText(row, pField);
		}
		final SchemaNode node = this.node(pField);
		if (node == null)
		{
			return null;
		}
		final Object v = pRecord.get(node);
		if (v == null)
		{
			return null;
		}
		if (v instanceof Date)
		{
			return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format((Date) v);
		}
		return node.formatToXsString(v);
	}

	private Adaptation valueRow(final String pProduct, final String pAttribute, final String pLocale)
	{
		if (pProduct == null)
		{
			return null;
		}
		final List<Adaptation> rows = Records.select(this.target.dataset, Target.PIM_PRODUCT_VALUE, "./product=" + Records.quote(pProduct) + " and ./attribute="
			+ Records.quote(pAttribute) + " and ./locale=" + Records.quote(pLocale));
		return rows.isEmpty() ? null : rows.get(0);
	}

	private static String attributeText(final Adaptation pRow, final FieldSpec pField)
	{
		switch (pField.dataType)
		{
			case NUMBER:
			{
				final Object n = pRow.get(IngestionPaths.field("numberValue"));
				return n instanceof BigDecimal ? ((BigDecimal) n).stripTrailingZeros().toPlainString() : n == null ? null : String.valueOf(n);
			}
			case BOOLEAN:
			{
				final Object b = pRow.get(IngestionPaths.field("booleanValue"));
				return b == null ? null : String.valueOf(b);
			}
			case DATE:
			{
				final Object d = pRow.get(IngestionPaths.field("dateValue"));
				return d instanceof Date ? new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format((Date) d) : null;
			}
			case OPTION:
			{
				final String key = Records.str(pRow, "optionValue");
				if (key == null)
				{
					return null;
				}
				final int bar = key.lastIndexOf('|');
				return bar < 0 ? key : key.substring(bar + 1);
			}
			default:
				return Records.str(pRow, "textValue");
		}
	}

	// ------------------------------------------------------------------ writing

	/** The outcome of an approval: the record written, or the problems that stopped it. */
	static final class Outcome
	{
		final List<String> problems = new ArrayList<>();
		String record;
		boolean created;
	}

	/**
	 * Writes the values into the matched record (update) or a new one (create), with the steward's session. A PIM product gets
	 * its family from the document type, and its attribute values in the value table.
	 */
	Outcome write(final Session pSteward, final Adaptation pMatched, final List<Write> pValues, final String pFallbackKey)
	{
		final Outcome outcome = new Outcome();
		for (final Write w : pValues)
		{
			if (!w.value.ok())
			{
				outcome.problems.add(w.field.label + ": " + w.value.problem);
			}
		}
		if (!outcome.problems.isEmpty())
		{
			return outcome;
		}
		final ProcedureResult result = ProgrammaticService.createForSession(pSteward, this.target.dataset.getHome()).execute(new Procedure()
		{
			@Override
			public void execute(final ProcedureContext pContext) throws Exception
			{
				final AdaptationTable table = TargetRecords.this.target.table;
				final Adaptation existing = pMatched == null ? null : table.lookupAdaptationByPrimaryKey(pMatched.getOccurrencePrimaryKey());
				final ValueContextForUpdate v = existing == null ? pContext.getContextForNewOccurrence(table) : pContext.getContext(existing.getAdaptationName());
				for (final Write w : pValues)
				{
					if (w.field.isAttribute())
					{
						continue;
					}
					final SchemaNode node = TargetRecords.this.node(w.field);
					if (node == null)
					{
						throw OperationException.createError(w.field.label + ": the field " + w.field.fieldPath() + " is no longer in the table.");
					}
					v.setValue(w.value.value == null ? null : TargetRecords.this.forTarget(node, w), node);
				}
				if (existing == null)
				{
					TargetRecords.this.completeNew(v, pValues, pFallbackKey);
				}
				final Adaptation record = existing == null ? pContext.doCreateOccurrence(v, table) : pContext.doModifyContent(existing, v);
				outcome.created = existing == null;
				outcome.record = record.getOccurrencePrimaryKey().format();
				if (TargetRecords.this.target.pim)
				{
					TargetRecords.this.writeAttributes(pContext, Records.str(record, "id"), pValues);
				}
			}
		});
		if (result.hasFailed())
		{
			outcome.record = null;
			outcome.problems.add(result.getExceptionFullMessage(Locale.ENGLISH));
		}
		return outcome;
	}

	/** A new record: the PIM family, and a primary key when none was read and the key is not automatic. */
	private void completeNew(final ValueContextForUpdate pContext, final List<Write> pValues, final String pFallbackKey)
	{
		final SchemaNode root = this.target.table.getTableOccurrenceRootNode();
		if (this.target.pim && this.target.family != null && root.getNode(Path.parse("./family")) != null)
		{
			pContext.setValue(this.target.family, Path.parse("./family"));
		}
		for (final SchemaNode k : this.target.table.getTableNode().getTablePrimaryKeyNodes())
		{
			if (k.isAutoIncrement() || pContext.getValue(k) != null)
			{
				continue;
			}
			// no key read: a key field's value (e.g. the SKU) when there is one, else one built from the document
			String key = null;
			for (final Write w : pValues)
			{
				if (w.field.keyField && w.value.value != null && !w.field.isAttribute())
				{
					key = w.value.text;
					break;
				}
			}
			final Object value = key != null ? key : pFallbackKey;
			if (SchemaTypeName.XS_STRING.equals(k.getXsTypeName()))
			{
				pContext.setValue(value, k);
			}
		}
	}

	private void writeAttributes(final ProcedureContext pContext, final String pProduct, final List<Write> pValues) throws OperationException
	{
		if (pProduct == null)
		{
			throw OperationException.createError("The product has no identifier: its attributes cannot be written.");
		}
		final AdaptationTable values = this.target.dataset.getTable(Target.PIM_PRODUCT_VALUE);
		final AdaptationTable options = this.target.dataset.getTable(Target.PIM_OPTION);
		for (final Write w : pValues)
		{
			if (!w.field.isAttribute() || w.value.value == null)
			{
				continue;
			}
			final String locale = Target.pimLanguage(w.field.translatable ? w.language : "");
			final Adaptation existing = this.valueRow(pProduct, w.field.attributeCode(), locale);
			final ValueContextForUpdate v = existing == null ? pContext.getContextForNewOccurrence(values) : pContext.getContext(existing.getAdaptationName());
			if (existing == null)
			{
				v.setValue(pProduct, IngestionPaths.field("product"));
				v.setValue(w.field.attributeCode(), IngestionPaths.field("attribute"));
				v.setValue(locale, IngestionPaths.field("locale"));
			}
			switch (w.field.dataType)
			{
				case NUMBER:
				case INTEGER:
					v.setValue(new BigDecimal(String.valueOf(w.value.value)), IngestionPaths.field("numberValue"));
					break;
				case BOOLEAN:
					v.setValue(w.value.value, IngestionPaths.field("booleanValue"));
					break;
				case DATE:
					v.setValue(w.value.value, IngestionPaths.field("dateValue"));
					break;
				case OPTION:
					v.setValue(options.computePrimaryKey(new Object[] { w.field.attributeCode(), w.value.text }).format(), IngestionPaths.field("optionValue"));
					break;
				default:
					v.setValue(w.value.text, IngestionPaths.field("textValue"));
			}
			if (existing == null)
			{
				pContext.doCreateOccurrence(v, values);
			}
			else
			{
				pContext.doModifyContent(existing, v);
			}
		}
	}

	/** A converted value as the field stores it (a foreign key: the key of the record named by its code or its label). */
	Object forTarget(final SchemaNode pNode, final Write pWrite) throws OperationException
	{
		if (pNode.getFacetOnTableReference() != null)
		{
			final String key = this.reference(pNode, pWrite.value.text);
			if (key == null)
			{
				throw OperationException.createError(pWrite.field.label + ": no “" + Target.label(pNode.getFacetOnTableReference().getTableNode())
					+ "” record is named “" + pWrite.value.text + "”.");
			}
			return key;
		}
		if (pWrite.field.dataType == FieldSpec.DataType.OPTION)
		{
			try
			{
				return pNode.parseXsString(pWrite.value.text);
			}
			catch (final Exception ex)
			{
				throw OperationException.createError(pWrite.field.label + ": “" + pWrite.value.text + "” is not an allowed value.");
			}
		}
		return TargetRecords.forNode(pNode, pWrite.value.value);
	}

	/** A Java value adjusted to the field's type (int for xs:int, BigDecimal for xs:decimal, text for strings). */
	static Object forNode(final SchemaNode pNode, final Object pValue)
	{
		final SchemaTypeName t = pNode.getXsTypeName();
		if (pValue instanceof BigDecimal && (SchemaTypeName.XS_INT.equals(t) || SchemaTypeName.XS_INTEGER.equals(t)))
		{
			return Integer.valueOf(((BigDecimal) pValue).intValue());
		}
		if (pValue instanceof Integer && SchemaTypeName.XS_DECIMAL.equals(t))
		{
			return new BigDecimal(((Integer) pValue).intValue());
		}
		if (!(pValue instanceof String) && (SchemaTypeName.XS_STRING.equals(t) || SchemaTypeName.OSD_TEXT.equals(t)))
		{
			return pValue instanceof Date ? new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format((Date) pValue) : String.valueOf(pValue);
		}
		return pValue;
	}

	/** The key of the referenced record whose key or label is the text (labels compared without case or accents). */
	private String reference(final SchemaNode pNode, final String pText)
	{
		final AdaptationTable table;
		try
		{
			table = pNode.getFacetOnTableReference().getTable(this.target.dataset.createValueContext());
		}
		catch (final RuntimeException ex)
		{
			return null;
		}
		if (table == null)
		{
			return null;
		}
		final Adaptation byKey = table.lookupAdaptationByPrimaryKey(PrimaryKey.parseString(pText));
		if (byKey != null)
		{
			return byKey.getOccurrencePrimaryKey().format();
		}
		final String wanted = Values.fold(pText);
		final RequestResult r = table.createRequestResult(null);
		try
		{
			int seen = 0;
			for (Adaptation a; (a = r.nextAdaptation()) != null && seen++ < 5000;)
			{
				if (Values.fold(a.getLabel(Locale.US)).equals(wanted))
				{
					return a.getOccurrencePrimaryKey().format();
				}
			}
		}
		finally
		{
			r.close();
		}
		return null;
	}

	/** Values read, by field name, from the drafts' values (the language-less or first-language reading). */
	static Map<String, String> byField(final List<Write> pValues)
	{
		final Map<String, String> out = new LinkedHashMap<>();
		for (final Write w : pValues)
		{
			if (w.value.ok() && w.value.text != null)
			{
				out.putIfAbsent(w.field.name, w.value.text);
			}
		}
		return out;
	}
}
