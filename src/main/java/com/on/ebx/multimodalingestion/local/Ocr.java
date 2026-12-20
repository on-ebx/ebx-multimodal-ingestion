package com.on.ebx.multimodalingestion.local;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Text recognition (OCR) with the Tesseract program installed on the server. Optional: when Tesseract is not installed,
 * scans and photos can only be read by AI, and the module says so. Set {@code -Debx.multimodalingestion.tesseract=<path>}
 * when the program is not on a usual path, and {@code -Debx.multimodalingestion.ocr.languages=eng+fra} for the languages
 * (installed Tesseract language data).
 */
public final class Ocr
{
	private static final String[] USUAL = { "/opt/homebrew/bin/tesseract", "/usr/local/bin/tesseract", "/usr/bin/tesseract",
		"C:\\Program Files\\Tesseract-OCR\\tesseract.exe" };

	private Ocr()
	{
	}

	/** The Tesseract program, or null when it is not installed. */
	public static String program()
	{
		final String set = System.getProperty("ebx.multimodalingestion.tesseract");
		if (set != null && !set.trim().isEmpty())
		{
			return new File(set.trim()).canExecute() ? set.trim() : null;
		}
		for (final String p : Ocr.USUAL)
		{
			if (new File(p).canExecute())
			{
				return p;
			}
		}
		final String path = System.getenv("PATH");
		if (path != null)
		{
			for (final String dir : path.split(File.pathSeparator))
			{
				final File f = new File(dir, "tesseract");
				if (f.canExecute())
				{
					return f.getPath();
				}
			}
		}
		return null;
	}

	public static boolean available()
	{
		return Ocr.program() != null;
	}

	/**
	 * The text of one image file (PNG, JPEG, TIFF...): automatic page layout first; when that finds little text (boxed
	 * forms can defeat it), one column of text, and the longer result wins. Throws when Tesseract is missing, fails or takes
	 * too long.
	 */
	public static String read(final byte[] pImage, final String pSuffix, final int pSeconds) throws IOException, InterruptedException
	{
		final String auto = Ocr.read(pImage, pSuffix, pSeconds, "3");
		if (auto.trim().length() >= 300)
		{
			return auto;
		}
		final String column = Ocr.read(pImage, pSuffix, pSeconds, "4");
		return column.trim().length() > auto.trim().length() ? column : auto;
	}

	private static String read(final byte[] pImage, final String pSuffix, final int pSeconds, final String pLayout)
		throws IOException, InterruptedException
	{
		final String program = Ocr.program();
		if (program == null)
		{
			throw new IOException("Text recognition (Tesseract) is not installed on the server.");
		}
		final String languages = System.getProperty("ebx.multimodalingestion.ocr.languages", "eng");
		if (!languages.matches("[A-Za-z_]{2,20}(\\+[A-Za-z_]{2,20}){0,5}"))
		{
			throw new IOException("The OCR languages setting “" + languages + "” is not a Tesseract language list such as eng+fra.");
		}
		final Path in = Files.createTempFile("mmi-ocr-", pSuffix == null || !pSuffix.matches("\\.[a-z]{2,5}") ? ".png" : pSuffix);
		final Path out = Files.createTempFile("mmi-ocr-", ".txt");
		final Path err = Files.createTempFile("mmi-ocr-", ".err");
		Process p = null;
		try
		{
			Files.write(in, pImage);
			final List<String> cmd = new ArrayList<>();
			cmd.add(program);
			cmd.add(in.toString());
			cmd.add("stdout");
			cmd.add("-l");
			cmd.add(languages);
			cmd.add("--psm");
			cmd.add(pLayout);
			// output to files, never to pipes: a long text cannot fill a pipe and stall the process
			p = new ProcessBuilder(cmd).redirectOutput(out.toFile()).redirectError(err.toFile()).start();
			if (!p.waitFor(pSeconds, TimeUnit.SECONDS))
			{
				throw new IOException("Text recognition took more than " + pSeconds + " seconds.");
			}
			if (p.exitValue() != 0)
			{
				final String e = new String(Files.readAllBytes(err), StandardCharsets.UTF_8).trim();
				throw new IOException("Text recognition failed" + (e.isEmpty() ? "." : ": " + e.split("\\n")[0]));
			}
			return new String(Files.readAllBytes(out), StandardCharsets.UTF_8);
		}
		finally
		{
			if (p != null && p.isAlive())
			{
				p.destroyForcibly(); // time limit, or the reading was stopped (interrupt)
			}
			Files.deleteIfExists(in);
			Files.deleteIfExists(out);
			Files.deleteIfExists(err);
		}
	}

}
