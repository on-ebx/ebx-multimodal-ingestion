package com.on.ebx.multimodalingestion;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

import com.onwbp.adaptation.Adaptation;

/**
 * Saves an AI call when the same file comes again: an identical file (same SHA-256) of the same document type, already
 * read with AI at the same level ({@link AiPolicy.Level}), gives its reading to the new document. No new call, no new
 * cost; the steward still reviews and approves the new document as usual.
 */
final class Reuse
{
	private Reuse()
	{
	}

	/** The SHA-256 of a file, in hexadecimal. */
	static String fingerprint(final byte[] pContent)
	{
		try
		{
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pContent));
		}
		catch (final NoSuchAlgorithmException ex)
		{
			throw new IllegalStateException("SHA-256 is part of every Java runtime", ex);
		}
	}

	/** The fingerprint of a text, for tests and logs. */
	static String fingerprint(final String pText)
	{
		return Reuse.fingerprint(pText.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * The reading of an earlier identical document, or null when there is none to reuse.
	 *
	 * @param pLevel what the AI was allowed to see: a reading is reused only from a call made at the same level
	 */
	static Found earlier(final Adaptation pDataset, final Adaptation pDocument, final Adaptation pType, final Target pTarget,
		final List<Extraction.Asked> pAsked, final AiPolicy.Level pLevel)
	{
		final String hash = Records.str(pDocument, "contentHash");
		if (hash == null || !hash.matches("[0-9a-f]{64}"))
		{
			return null;
		}
		final int self = Records.intOf(pDocument, "id");
		for (final Adaptation other : Records.select(pDataset, IngestionPaths.DOCUMENT, "./contentHash=" + Records.quote(hash) + " and ./type="
			+ Records.quote(Records.id(pType)) + " and (./status='READY' or ./status='APPROVED')"))
		{
			final int id = Records.intOf(other, "id");
			if (id == self || Records.select(pDataset, IngestionPaths.AI_CALL, "./document=" + id + " and ./purpose='EXTRACT' and ./outcome='OK' and ./sent='"
				+ pLevel.name() + "'").isEmpty())
			{
				continue;
			}
			final Extraction.Result result = Reuse.readingOf(pDataset, id, pTarget, pAsked);
			if (result != null && !result.values.isEmpty())
			{
				return new Found(id, result);
			}
		}
		return null;
	}

	/** The type of an earlier identical document, when it is one of the candidates; else null. */
	static Adaptation earlierType(final Adaptation pDataset, final Adaptation pDocument, final List<Adaptation> pCandidates)
	{
		final String hash = Records.str(pDocument, "contentHash");
		if (hash == null || !hash.matches("[0-9a-f]{64}"))
		{
			return null;
		}
		final int self = Records.intOf(pDocument, "id");
		for (final Adaptation other : Records.select(pDataset, IngestionPaths.DOCUMENT, "./contentHash=" + Records.quote(hash)
			+ " and (./status='READY' or ./status='APPROVED')"))
		{
			final String type = Records.str(other, "type");
			if (Records.intOf(other, "id") == self || type == null)
			{
				continue;
			}
			for (final Adaptation candidate : pCandidates)
			{
				if (Records.id(candidate).equals(type))
				{
					return candidate;
				}
			}
		}
		return null;
	}

	/** An earlier reading and the document it comes from. */
	static final class Found
	{
		final int document;
		final Extraction.Result result;

		Found(final int pDocument, final Extraction.Result pResult)
		{
			this.document = pDocument;
			this.result = pResult;
		}
	}

	private static Extraction.Result readingOf(final Adaptation pDataset, final int pDocument, final Target pTarget, final List<Extraction.Asked> pAsked)
	{
		final List<Adaptation> drafts = Records.select(pDataset, IngestionPaths.DRAFT, "./document=" + Records.quote(String.valueOf(pDocument)));
		if (drafts.isEmpty())
		{
			return null;
		}
		final String draftId = Records.id(drafts.get(0));
		final Extraction.Result result = new Extraction.Result();
		for (final Extraction.Asked a : pAsked)
		{
			final Adaptation fieldRow = pTarget.fieldRow(a.spec.name);
			if (fieldRow == null)
			{
				continue;
			}
			final String language = a.language == null || a.language.isEmpty() ? null : a.language;
			for (final Adaptation v : Records.select(pDataset, IngestionPaths.DRAFT_VALUE, "./draft=" + Records.quote(draftId) + " and ./field=" + Records.quote(Records.id(fieldRow))))
			{
				final String proposed = Records.str(v, "proposedValue");
				final String valueLanguage = Records.str(v, "language");
				if (proposed == null || (language == null ? valueLanguage != null : !language.equals(valueLanguage)))
				{
					continue;
				}
				final Extraction.Found f = new Extraction.Found();
				f.value = proposed;
				final Object confidence = v.get(IngestionPaths.field("confidence"));
				f.confidence = confidence instanceof BigDecimal ? ((BigDecimal) confidence).doubleValue() : 0;
				f.page = Records.intOf(v, "page");
				f.quote = Records.str(v, "quote");
				f.verified = Records.bool(v, "quoteVerified");
				result.values.put(a.aiName, f);
			}
		}
		return result;
	}
}
