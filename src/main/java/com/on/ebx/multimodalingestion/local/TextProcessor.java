package com.on.ebx.multimodalingestion.local;

import java.nio.charset.StandardCharsets;

/**
 * Plain text, HTML and e-mail (.eml) without AI. HTML loses its tags (table cells become tab-separated); an e-mail keeps
 * its From, To, Subject and Date headers as pairs and its text body. Attachments of an e-mail are not read yet.
 */
final class TextProcessor implements Processor
{
	@Override
	public boolean reads(final FileKind pKind)
	{
		return pKind == FileKind.TEXT || pKind == FileKind.HTML || pKind == FileKind.EMAIL;
	}

	@Override
	public LocalContent read(final byte[] pContent, final String pFileName, final FileKind pKind, final Limits pLimits) throws Exception
	{
		final LocalContent c = new LocalContent(pKind);
		String text = new String(pContent, StandardCharsets.UTF_8);
		if (pKind == FileKind.EMAIL)
		{
			text = TextProcessor.email(text, c);
		}
		if (pKind == FileKind.HTML || text.contains("<html") || text.contains("<HTML"))
		{
			text = TextProcessor.html(text);
		}
		if (text.length() > pLimits.maxChars)
		{
			text = text.substring(0, pLimits.maxChars);
			c.note = "The text was cut at " + pLimits.maxChars + " characters.";
		}
		c.pages.add(text);
		LinePairs.add(c, text, 1);
		return c;
	}

	/** Headers as pairs; returns the body (the first text part of a simple or multipart message). */
	static String email(final String pRaw, final LocalContent pOut)
	{
		final int split = pRaw.indexOf("\n\n") >= 0 ? pRaw.indexOf("\n\n") : pRaw.indexOf("\r\n\r\n");
		final String head = split < 0 ? pRaw : pRaw.substring(0, split);
		final String body = split < 0 ? "" : pRaw.substring(split).trim();
		for (final String line : head.replaceAll("\\r?\\n[ \\t]+", " ").split("\\r?\\n"))
		{
			final int colon = line.indexOf(':');
			if (colon > 0)
			{
				final String name = line.substring(0, colon).trim();
				if (name.matches("(?i)from|to|cc|subject|date|reply-to"))
				{
					pOut.addPair(name, line.substring(colon + 1).trim(), 1, LocalContent.Source.STRUCTURE);
				}
			}
		}
		pOut.note = "E-mail read without its attachments: upload attachments as their own files.";
		final int plain = body.toLowerCase(java.util.Locale.ROOT).indexOf("content-type: text/plain");
		if (plain >= 0)
		{
			final String part = body.substring(plain);
			final int start = part.indexOf("\n\n");
			final int end = part.indexOf("\n--", Math.max(0, start));
			return start < 0 ? part : part.substring(start, end < 0 ? part.length() : end).trim();
		}
		return body;
	}

	static String html(final String pHtml)
	{
		return pHtml.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", " ").replaceAll("(?i)</t[dh]>", "\t").replaceAll("(?i)<br\\s*/?>|</p>|</tr>|</div>|</li>|</h\\d>", "\n")
			.replaceAll("<[^>]+>", "").replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
			.replaceAll("[ \\u00a0]{2,}", " ");
	}
}
