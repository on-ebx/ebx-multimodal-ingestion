package com.on.ebx.multimodalingestion.local;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds label and value pairs in plain text: "Label: value" lines, "Label&lt;tab or wide gap&gt;value" lines, and a short
 * label line followed by its value line (how PDF tables usually come out as text).
 */
final class LinePairs
{
	private static final Pattern COLON = Pattern.compile("^\\s*([^:\\n]{2,60}?)\\s*[:：]\\s+(.+?)\\s*$");
	private static final Pattern GAP = Pattern.compile("^\\s*(\\S(?:.{0,58}\\S)?)(?:\\t+|\\s{3,})(\\S.*?)\\s*$");

	private LinePairs()
	{
	}

	static void add(final LocalContent pContent, final String pText, final int pPage)
	{
		final String[] lines = pText.split("\\r?\\n");
		for (int i = 0; i < lines.length; i++)
		{
			final String line = lines[i].trim();
			if (line.isEmpty())
			{
				continue;
			}
			final Matcher colon = LinePairs.COLON.matcher(line);
			if (colon.matches() && LinePairs.looksLikeLabel(colon.group(1)))
			{
				pContent.addPair(colon.group(1), colon.group(2), pPage, LocalContent.Source.TEXT);
				continue;
			}
			final Matcher gap = LinePairs.GAP.matcher(lines[i]);
			if (gap.matches() && LinePairs.looksLikeLabel(gap.group(1)))
			{
				pContent.addPair(gap.group(1), gap.group(2), pPage, LocalContent.Source.TABLE);
				continue;
			}
			if (i + 1 < lines.length && LinePairs.looksLikeLabel(line) && !lines[i + 1].trim().isEmpty())
			{
				pContent.addPair(line, lines[i + 1].trim(), pPage, LocalContent.Source.NEXT_LINE);
			}
		}
	}

	/** Short, has letters, at most 8 words, not a sentence. */
	static boolean looksLikeLabel(final String pText)
	{
		final String t = pText == null ? "" : pText.trim();
		if (t.length() < 2 || t.length() > 60 || !t.matches(".*\\p{L}.*"))
		{
			return false;
		}
		if (t.endsWith(".") && t.split("\\s+").length > 3)
		{
			return false;
		}
		return t.split("\\s+").length <= 8;
	}
}
