package com.on.ebx.multimodalingestion;

import java.util.List;

import com.onwbp.adaptation.Adaptation;

/**
 * Decides what of a document may be sent to an AI model. Three levels can only make it stricter, never looser:
 * <ol>
 * <li>the setting "How documents are read" (Without AI: nothing is ever sent);</li>
 * <li>the Confidential tick on the document, set at upload (nothing is sent);</li>
 * <li>the document type's "What the AI may see": the whole file, only its text with identifiers masked, or nothing.</li>
 * </ol>
 * To choose a document type, the strictest of the candidate types applies.
 */
final class AiPolicy
{
	/** What may leave the server, from the loosest to the strictest. */
	enum Level
	{
		FILE, TEXT_MASKED, NONE;

		static Level ofCode(final String pCode)
		{
			for (final Level l : Level.values())
			{
				if (l.name().equals(pCode))
				{
					return l;
				}
			}
			return FILE;
		}

		Level stricter(final Level pOther)
		{
			return pOther.ordinal() > this.ordinal() ? pOther : this;
		}
	}

	/** The level and, when it is not the whole file, why, in words for the steward. */
	static final class Decision
	{
		final Level level;
		final String reason;

		Decision(final Level pLevel, final String pReason)
		{
			this.level = pLevel;
			this.reason = pReason;
		}

		boolean mayUseAi()
		{
			return this.level != Level.NONE;
		}
	}

	private AiPolicy()
	{
	}

	/** For reading the values of a document of a known type. */
	static Decision forReading(final Adaptation pDataset, final Adaptation pDocument, final Adaptation pType)
	{
		final Decision base = AiPolicy.base(pDataset, pDocument);
		if (base != null)
		{
			return base;
		}
		final Level level = Level.ofCode(Records.str(pType, "aiUse"));
		return new Decision(level, AiPolicy.typeReason(level, Records.str(pType, "name")));
	}

	/** For choosing among candidate types: the strictest candidate decides. */
	static Decision forDetection(final Adaptation pDataset, final Adaptation pDocument, final List<Adaptation> pCandidates)
	{
		final Decision base = AiPolicy.base(pDataset, pDocument);
		if (base != null)
		{
			return base;
		}
		Level level = Level.FILE;
		String strictest = null;
		for (final Adaptation t : pCandidates)
		{
			final Level l = Level.ofCode(Records.str(t, "aiUse"));
			if (l.ordinal() > level.ordinal())
			{
				level = l;
				strictest = Records.str(t, "name");
			}
		}
		return new Decision(level, AiPolicy.typeReason(level, strictest));
	}

	private static Decision base(final Adaptation pDataset, final Adaptation pDocument)
	{
		if ("NO_AI".equals(Reader.setting(pDataset, "readingMode", "AUTO")))
		{
			return new Decision(Level.NONE, "The setting “How documents are read” is Without AI.");
		}
		if (Boolean.TRUE.equals(pDocument.get(IngestionPaths.field("confidential"))))
		{
			return new Decision(Level.NONE, "This document was marked Confidential at upload, so it is never sent to an AI.");
		}
		return null;
	}

	private static String typeReason(final Level pLevel, final String pTypeName)
	{
		switch (pLevel)
		{
			case NONE:
				return "The document type “" + pTypeName + "” does not allow AI.";
			case TEXT_MASKED:
				return "The document type “" + pTypeName + "” lets the AI see only the text, with identifiers masked.";
			default:
				return null;
		}
	}
}
