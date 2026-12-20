package com.on.ebx.multimodalingestion.local;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.on.ebx.multimodalingestion.Extraction;

/**
 * Ingestion without AI: finds the kind of the file from its content, hands it to the processor for that kind, and puts
 * what was found on the fields of the document type. Used when no AI is set up, when the AI connection fails, or when the
 * document type says so. Runs with a time limit in its own thread, so a hostile file cannot hold a reader forever.
 */
public final class LocalReader
{
	/** One processor per kind of file. A new kind (audio, video...) is one more class here. */
	static final List<Processor> PROCESSORS = Arrays.asList(new PdfProcessor(), new ImageProcessor(), new OfficeProcessor(),
		new StructuredProcessor(), new TextProcessor());

	/** Readings at most at once: a file that does not stop when asked holds one place, never the whole server. */
	static final int MAX_AT_ONCE = Integer.getInteger("ebx.multimodalingestion.local.maxAtOnce", 4).intValue();

	private static final ExecutorService POOL = new ThreadPoolExecutor(0, LocalReader.MAX_AT_ONCE, 60L, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
		final Thread t = new Thread(r, "ebx-multimodal-ingestion-local");
		t.setDaemon(true);
		return t;
	});

	/** A file this reader cannot read, with a message for the steward. */
	public static final class Refused extends Exception
	{
		private static final long serialVersionUID = 1L;

		public Refused(final String pMessage, final Throwable pCause)
		{
			super(pMessage, pCause);
		}
	}

	private LocalReader()
	{
	}

	/** What the processor of this file found, not yet put on fields. */
	public static LocalContent content(final byte[] pContent, final String pFileName, final int pSeconds) throws Refused
	{
		final FileKind kind = FileKind.detect(pContent, pFileName);
		final Processor processor = PROCESSORS.stream().filter(p -> p.reads(kind)).findFirst().orElse(null);
		if (processor == null)
		{
			throw new Refused("This kind of file cannot be read without AI" + (kind == FileKind.DOC ? " (old Word .doc: save it as .docx)" : "") + ".",
				null);
		}
		final Processor.Limits limits = Processor.Limits.defaults();
		final Future<LocalContent> job;
		try
		{
			job = LocalReader.POOL.submit(() -> processor.read(pContent, pFileName, kind, limits));
		}
		catch (final RejectedExecutionException ex)
		{
			throw new Refused("The module is already reading " + LocalReader.MAX_AT_ONCE + " files without AI: read this one again in a moment.", ex);
		}
		try
		{
			return job.get(pSeconds, TimeUnit.SECONDS);
		}
		catch (final TimeoutException ex)
		{
			job.cancel(true);
			throw new Refused("Reading without AI took more than " + pSeconds + " seconds and was stopped.", ex);
		}
		catch (final InterruptedException ex)
		{
			Thread.currentThread().interrupt();
			throw new Refused("Reading without AI was interrupted.", ex);
		}
		catch (final Exception ex)
		{
			final Throwable cause = ex.getCause() == null ? ex : ex.getCause();
			throw new Refused("The file could not be read without AI: " + (cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage()),
				cause);
		}
	}

	/** Reads the file and puts what it found on the asked fields. */
	public static Extraction.Result read(final byte[] pContent, final String pFileName, final List<Extraction.Asked> pAsked, final int pSeconds)
		throws Refused
	{
		return FieldMatcher.match(LocalReader.content(pContent, pFileName, pSeconds), pAsked);
	}
}
