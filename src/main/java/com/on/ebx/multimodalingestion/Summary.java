package com.on.ebx.multimodalingestion;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import com.onwbp.adaptation.Adaptation;
import com.orchestranetworks.service.ProcedureContext;

/**
 * The figures a document shows on its card in the explorer: kind of document, values found, values still to check, average
 * confidence. Stored on the document (the explorer reads stored fields) and recomputed after each reading and each decision.
 */
final class Summary
{
	private Summary()
	{
	}

	/** The summary values of a document, from its open or approved proposed records. */
	static Map<String, Object> of(final Adaptation pDataset, final Adaptation pDocument)
	{
		int asked = 0;
		int found = 0;
		int toCheck = 0;
		double confidence = 0;
		final String id = Records.id(pDocument);
		for (final Adaptation draft : Records.select(pDataset, IngestionPaths.DRAFT, "./document=" + Records.quote(id)))
		{
			if ("REJECTED".equals(Records.str(draft, "status")))
			{
				continue;
			}
			for (final Adaptation v : Records.select(pDataset, IngestionPaths.DRAFT_VALUE, "./draft=" + Records.quote(Records.id(draft))))
			{
				asked++;
				final Object c = v.get(IngestionPaths.field("confidence"));
				if (Records.str(v, "proposedValue") != null)
				{
					found++;
					confidence += c instanceof BigDecimal ? ((BigDecimal) c).doubleValue() : 0;
				}
				if ("PENDING".equals(Records.str(v, "decision")) && Records.str(v, "proposedValue") != null)
				{
					toCheck++;
				}
			}
		}
		final Map<String, Object> out = new LinkedHashMap<>();
		final Adaptation type = Records.follow(pDocument, "type", IngestionPaths.DOCUMENT_TYPE);
		out.put("typeName", type == null ? null : Records.clip(Records.str(type, "name"), 120));
		out.put("valuesAsked", Integer.valueOf(asked));
		out.put("valuesFound", Integer.valueOf(found));
		out.put("valuesToCheck", Integer.valueOf(toCheck));
		out.put("averageConfidence", found == 0 ? null : Integer.valueOf((int) Math.round(confidence * 100 / found)));
		return out;
	}

	/** Recomputes and stores the summary of a document in its own write (after the decision was committed). Never fails. */
	static void update(final Adaptation pDataset, final Adaptation pDocument)
	{
		if (pDocument == null)
		{
			return;
		}
		final int id = Records.intOf(pDocument, "id");
		try
		{
			Records.write(Reader.systemSession(), pDataset, c -> Summary.refresh(c, pDataset, id));
		}
		catch (final Exception ex)
		{
			ModuleLog.get().warn("[multimodal-ingestion] summary of document " + id + " not updated: " + ex);
		}
	}

	/** Recomputes and stores the summary of a document, inside a running procedure. */
	static void refresh(final ProcedureContext pContext, final Adaptation pDataset, final int pDocument) throws Exception
	{
		final Adaptation document = Records.byId(pDataset, IngestionPaths.DOCUMENT, pDocument);
		if (document != null)
		{
			Records.modify(pContext, document, Summary.of(pDataset, document));
		}
	}
}
