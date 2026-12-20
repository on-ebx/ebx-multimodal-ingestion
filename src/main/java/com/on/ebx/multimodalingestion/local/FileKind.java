package com.on.ebx.multimodalingestion.local;

import java.io.ByteArrayInputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The kind of a file, found from its content (its first bytes, the entries of an Office zip, the start of a text), helped
 * by the file name only where the content cannot tell (CSV, old Office). A renamed file is still recognised.
 */
public enum FileKind
{
	PDF, IMAGE, DOCX, XLSX, DOC, XLS, CSV, XML, JSON, TEXT, HTML, EMAIL, UNKNOWN;

	/** The kind of a file; UNKNOWN when it cannot be told. */
	public static FileKind detect(final byte[] pContent, final String pFileName)
	{
		final byte[] b = pContent == null ? new byte[0] : pContent;
		final String name = pFileName == null ? "" : pFileName.toLowerCase(Locale.ROOT);
		if (FileKind.starts(b, "%PDF"))
		{
			return PDF;
		}
		if (FileKind.starts(b, 0x89, 'P', 'N', 'G') || FileKind.starts(b, 0xFF, 0xD8, 0xFF) || FileKind.starts(b, "GIF8") || FileKind.starts(b, "BM")
			|| FileKind.starts(b, 'I', 'I', 42, 0) || FileKind.starts(b, 'M', 'M', 0, 42)
			|| FileKind.starts(b, "RIFF") && b.length > 12 && new String(b, 8, 4, StandardCharsets.US_ASCII).equals("WEBP"))
		{
			return IMAGE;
		}
		if (FileKind.starts(b, 'P', 'K', 3, 4))
		{
			return FileKind.office(b);
		}
		if (FileKind.starts(b, 0xD0, 0xCF, 0x11, 0xE0))
		{
			return name.endsWith(".doc") ? DOC : XLS;
		}
		final String text = FileKind.text(b);
		if (text == null)
		{
			return UNKNOWN;
		}
		final String head = text.stripLeading();
		final String lower = head.length() > 2000 ? head.substring(0, 2000).toLowerCase(Locale.ROOT) : head.toLowerCase(Locale.ROOT);
		if (lower.startsWith("<!doctype html") || lower.startsWith("<html") || lower.contains("<html"))
		{
			return HTML;
		}
		if (lower.startsWith("<"))
		{
			return XML;
		}
		if (lower.startsWith("{") || lower.startsWith("["))
		{
			return JSON;
		}
		if (name.endsWith(".eml") || lower.matches("(?s)^(received|return-path|from|mime-version|message-id|delivered-to|date|to|subject):.*")
			&& lower.contains("\nsubject:"))
		{
			return EMAIL;
		}
		if (name.endsWith(".csv") || name.endsWith(".tsv"))
		{
			return CSV;
		}
		return TEXT;
	}

	private static FileKind office(final byte[] pZip)
	{
		try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(pZip)))
		{
			int n = 0;
			for (ZipEntry e; (e = z.getNextEntry()) != null && n < 200; n++)
			{
				final String entry = e.getName();
				if (entry.startsWith("word/"))
				{
					return DOCX;
				}
				if (entry.startsWith("xl/"))
				{
					return XLSX;
				}
			}
		}
		catch (final Exception ex)
		{
			// not a readable zip
		}
		return UNKNOWN;
	}

	/** The content as UTF-8 text, or null when it is not text (binary). */
	private static String text(final byte[] pContent)
	{
		final int n = Math.min(pContent.length, 64 * 1024);
		for (int i = 0; i < n; i++)
		{
			if (pContent[i] == 0)
			{
				return null;
			}
		}
		try
		{
			return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
				.decode(java.nio.ByteBuffer.wrap(pContent, 0, n)).toString();
		}
		catch (final CharacterCodingException ex)
		{
			// Latin-1 text: every byte is a character
			return new String(pContent, 0, n, StandardCharsets.ISO_8859_1);
		}
	}

	private static boolean starts(final byte[] pB, final String pAscii)
	{
		return FileKind.starts(pB, pAscii.chars().toArray());
	}

	private static boolean starts(final byte[] pB, final int... pBytes)
	{
		if (pB.length < pBytes.length)
		{
			return false;
		}
		for (int i = 0; i < pBytes.length; i++)
		{
			if ((pB[i] & 0xFF) != (pBytes[i] & 0xFF))
			{
				return false;
			}
		}
		return true;
	}
}
