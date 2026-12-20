package com.on.ebx.multimodalingestion;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.PrimaryKey;
import com.onwbp.adaptation.RequestResult;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.Procedure;
import com.orchestranetworks.service.ProcedureContext;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;

/** Small helpers to read and write the module's records. */
final class Records
{
	private Records()
	{
	}

	static String quote(final String pValue)
	{
		return "'" + (pValue == null ? "" : pValue.replace("'", "''")) + "'";
	}

	/** The record a foreign key of the same dataset points to, or null. */
	static Adaptation follow(final Adaptation pRecord, final String pField, final Path pTable)
	{
		final Object key = pRecord.get(IngestionPaths.field(pField));
		if (key == null)
		{
			return null;
		}
		final AdaptationTable table = pRecord.getContainer().getTable(pTable);
		return table.lookupAdaptationByPrimaryKey(PrimaryKey.parseString(String.valueOf(key)));
	}

	/** A record of the module's dataset by its integer identifier. */
	static Adaptation byId(final Adaptation pDataset, final Path pTable, final int pId)
	{
		final AdaptationTable table = pDataset.getTable(pTable);
		return table.lookupAdaptationByPrimaryKey(table.computePrimaryKey(new Object[] { Integer.valueOf(pId) }));
	}

	/** A record by its formatted primary key ("12", "CODE"). */
	static Adaptation byKey(final Adaptation pDataset, final Path pTable, final String pKey)
	{
		if (pKey == null || pKey.isEmpty())
		{
			return null;
		}
		return pDataset.getTable(pTable).lookupAdaptationByPrimaryKey(PrimaryKey.parseString(pKey));
	}

	/** Records matching an XPath predicate (null: all), in the table's default order. */
	static List<Adaptation> select(final Adaptation pDataset, final Path pTable, final String pPredicate)
	{
		final List<Adaptation> out = new ArrayList<>();
		final RequestResult r = pDataset.getTable(pTable).createRequestResult(pPredicate);
		try
		{
			for (Adaptation a; (a = r.nextAdaptation()) != null;)
			{
				out.add(a);
			}
		}
		finally
		{
			r.close();
		}
		return out;
	}

	static int intOf(final Adaptation pRecord, final String pField)
	{
		final Object v = pRecord.get(IngestionPaths.field(pField));
		return v instanceof Number ? ((Number) v).intValue() : 0;
	}

	static String str(final Adaptation pRecord, final String pField)
	{
		final Object v = pRecord.get(IngestionPaths.field(pField));
		return v == null ? null : String.valueOf(v);
	}

	static boolean bool(final Adaptation pRecord, final String pField)
	{
		return Boolean.TRUE.equals(pRecord.get(IngestionPaths.field(pField)));
	}

	static String id(final Adaptation pRecord)
	{
		return pRecord.getOccurrencePrimaryKey().format();
	}

	/** Runs a procedure in the module's dataspace with all privileges (the caller has checked the person's rights). */
	static void write(final Session pSession, final Adaptation pDataset, final Work pWork) throws OperationException
	{
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, pDataset.getHome()).execute(new Procedure()
		{
			@Override
			public void execute(final ProcedureContext pContext) throws Exception
			{
				pContext.setAllPrivileges(true);
				pWork.run(pContext);
			}
		});
		if (result.hasFailed())
		{
			final OperationException ex = result.getException();
			throw ex != null ? ex : OperationException.createError(result.getExceptionFullMessage(Locale.ENGLISH));
		}
	}

	@FunctionalInterface
	interface Work
	{
		void run(ProcedureContext pContext) throws Exception;
	}

	/** Creates a record from field values (fields absent from the model are skipped, so an older model does not stop the work). */
	static Adaptation create(final ProcedureContext pContext, final Adaptation pDataset, final Path pTable, final Map<String, Object> pValues)
		throws OperationException
	{
		final AdaptationTable table = pDataset.getTable(pTable);
		final ValueContextForUpdate v = pContext.getContextForNewOccurrence(table);
		Records.set(v, table, pValues);
		return pContext.doCreateOccurrence(v, table);
	}

	static void modify(final ProcedureContext pContext, final Adaptation pRecord, final Map<String, Object> pValues) throws OperationException
	{
		final ValueContextForUpdate v = pContext.getContext(pRecord.getAdaptationName());
		Records.set(v, pRecord.getContainerTable(), pValues);
		pContext.doModifyContent(pRecord, v);
	}

	private static void set(final ValueContextForUpdate pContext, final AdaptationTable pTable, final Map<String, Object> pValues)
	{
		for (final Map.Entry<String, Object> e : pValues.entrySet())
		{
			final Path p = IngestionPaths.field(e.getKey());
			if (pTable.getTableOccurrenceRootNode().getNode(p) != null)
			{
				pContext.setValue(e.getValue(), p);
			}
		}
	}

	/** A short text for a value read from a long text field (descriptions, quotes). */
	static String clip(final String pText, final int pMax)
	{
		if (pText == null)
		{
			return null;
		}
		return pText.length() <= pMax ? pText : pText.substring(0, pMax - 1) + "…";
	}
}
