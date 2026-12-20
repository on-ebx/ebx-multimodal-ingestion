package com.on.ebx.multimodalingestion;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.on.ebx.multimodalingestion.local.FieldMatcher;
import com.on.ebx.multimodalingestion.local.LocalContent;
import com.on.ebx.multimodalingestion.local.LocalReader;
import com.onwbp.adaptation.Adaptation;
import com.orchestranetworks.service.Session;

/**
 * Works out which document type a file is, so the person uploading does not have to say.
 *
 * <p>First without AI and without cost: the module reads the file itself and counts, for each candidate type, how many of
 * its fields it finds labelled in the document. A clear winner is taken. Otherwise, when AI may be used and reads this kind
 * of file, the AI is asked to pick among the candidates. Failing both, the best label match is taken if it found anything.
 */
final class TypeDetector
{
	/** The type chosen and how, or why none was. */
	static final class Choice
	{
		final Adaptation type;
		final String how;

		Choice(final Adaptation pType, final String pHow)
		{
			this.type = pType;
			this.how = pHow;
		}
	}

	private TypeDetector()
	{
	}

	static Choice choose(final List<Adaptation> pCandidates, final byte[] pContent, final String pFileName, final DocumentFiles.Format pFormat,
		final boolean pMayUseAi, final Session pSession, final String pConnection, final int pSeconds)
	{
		if (pCandidates.isEmpty())
		{
			return new Choice(null, "No active document type to choose from. An administrator sets one up (Settings › Document types, or "
				+ "Read a document from the table to fill).");
		}
		if (pCandidates.size() == 1)
		{
			return new Choice(pCandidates.get(0), "the only document type for this table");
		}
		// 1. without AI: which type's labels the document holds
		Adaptation best = null;
		int bestFound = 0;
		int second = 0;
		LocalContent content = null;
		try
		{
			content = LocalReader.content(pContent, pFileName, Math.min(pSeconds, 60));
		}
		catch (final LocalReader.Refused ex)
		{
			// not readable without AI: the AI may still tell
		}
		if (content != null)
		{
			for (final Adaptation t : pCandidates)
			{
				final int found = TypeDetector.found(t, content);
				if (found > bestFound)
				{
					second = bestFound;
					bestFound = found;
					best = t;
				}
				else if (found > second)
				{
					second = found;
				}
			}
		}
		if (best != null && bestFound >= 3 && bestFound >= 2 * second)
		{
			return new Choice(best, "its labels match this type best (" + bestFound + " fields found)");
		}
		// 2. with AI: pick among the candidates
		if (pMayUseAi && pFormat != null && pFormat.aiReads)
		{
			final Adaptation byAi = TypeDetector.askAi(pCandidates, pContent, pFileName, pSession, pConnection, pSeconds);
			if (byAi != null)
			{
				return new Choice(byAi, "the AI recognised it");
			}
		}
		if (best != null)
		{
			return new Choice(best, "its labels match this type best (" + bestFound + " field(s) found): check the type");
		}
		final StringBuilder names = new StringBuilder();
		for (final Adaptation t : pCandidates)
		{
			names.append(names.length() == 0 ? "" : ", ").append(Records.str(t, "name"));
		}
		return new Choice(null, "Nothing in this document matched the fields of the document types it could be (" + names
			+ "). Is it the right file? A steward can choose the type on the Review page and read it again.");
	}

	private static int found(final Adaptation pType, final LocalContent pContent)
	{
		try
		{
			final Target target = Target.of(pType);
			final List<Extraction.Asked> asked = Extraction.asked(target.fields(), target.languages);
			return asked.isEmpty() ? 0 : FieldMatcher.match(pContent, asked).values.size();
		}
		catch (final Target.TargetException | RuntimeException ex)
		{
			return 0;
		}
	}

	private static Adaptation askAi(final List<Adaptation> pCandidates, final byte[] pContent, final String pFileName, final Session pSession,
		final String pConnection, final int pSeconds)
	{
		final FieldSpec kind = new FieldSpec("documentType", "Kind of document", FieldSpec.DataType.OPTION, "field:./documentType");
		final StringBuilder hint = new StringBuilder("Which of these kinds of document is this file? ");
		for (final Adaptation t : pCandidates)
		{
			kind.options.put(Records.id(t), Records.str(t, "name"));
			final String d = Records.str(t, "description");
			hint.append(Records.str(t, "name")).append(d == null ? "" : " (" + Records.clip(d, 200) + ")").append("; ");
		}
		kind.hint = hint.toString();
		final List<Extraction.Asked> asked = Extraction.asked(Collections.singletonList(kind), Arrays.asList("en-US"));
		try
		{
			final JsonNode item = new ConnectorsClient(new ConnectorsBridge(pSession, pSeconds)).extract(pConnection,
				Extraction.inputs(pFileName, pContent, asked, 0.5));
			final Extraction.Found f = Extraction.read(item, asked).values.get(asked.get(0).aiName);
			if (f == null || f.value == null)
			{
				return null;
			}
			final Values.Converted c = Values.convert(f.value, kind);
			final String code = c.ok() && c.text != null ? c.text : f.value;
			for (final Adaptation t : pCandidates)
			{
				if (Records.id(t).equals(code))
				{
					return t;
				}
			}
			return null;
		}
		catch (final ConnectorsClient.Failure | RuntimeException ex)
		{
			ModuleLog.get().info("[multimodal-ingestion] the AI could not tell the document type of " + pFileName + ": " + ex.getMessage());
			return null;
		}
	}
}
