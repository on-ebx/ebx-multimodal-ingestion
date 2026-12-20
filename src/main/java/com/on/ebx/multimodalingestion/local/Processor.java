package com.on.ebx.multimodalingestion.local;

/**
 * Reads one kind of file without AI. One implementation per kind (see {@link Processors}); each one is independent, so a
 * new kind (audio, video...) is a new class registered there.
 */
public interface Processor
{
	/** Limits every processor respects, so a hostile or huge file cannot take the server down. */
	final class Limits
	{
		/** Pages (or sheets) read at most. */
		public final int maxPages;
		/** Characters of text kept at most. */
		public final int maxChars;
		/** Seconds an OCR run may take for one page. */
		public final int ocrSecondsPerPage;

		public Limits(final int pMaxPages, final int pMaxChars, final int pOcrSecondsPerPage)
		{
			this.maxPages = pMaxPages;
			this.maxChars = pMaxChars;
			this.ocrSecondsPerPage = pOcrSecondsPerPage;
		}

		public static Limits defaults()
		{
			return new Limits(Integer.getInteger("ebx.multimodalingestion.local.maxPages", 50).intValue(),
				Integer.getInteger("ebx.multimodalingestion.local.maxChars", 400_000).intValue(),
				Integer.getInteger("ebx.multimodalingestion.ocr.secondsPerPage", 60).intValue());
		}
	}

	/** The kinds this processor reads. */
	boolean reads(FileKind pKind);

	/** Reads the file; never returns null. Throws only for a damaged or refused file, with a message for the steward. */
	LocalContent read(byte[] pContent, String pFileName, FileKind pKind, Limits pLimits) throws Exception;

	/** Stops a reading whose time is up (the reader interrupts it): called between pages, sheets and OCR runs. */
	static void stopIfAsked() throws InterruptedException
	{
		if (Thread.currentThread().isInterrupted())
		{
			throw new InterruptedException("reading stopped: time limit reached");
		}
	}
}
