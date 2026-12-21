package com.on.ebx.multimodalingestion;

import java.util.Locale;

import com.orchestranetworks.ui.ResourceType;
import com.orchestranetworks.ui.UIComponentWriter;

/**
 * HTML helpers for the module's pages (class prefix {@code didx}). The look and the behaviour live in two files of the war,
 * linked by {@link #assets(UIComponentWriter)}; pages write no inline script or style, only markup and data attributes.
 */
final class Html
{
	/** The module's stylesheet and script, served from the war (www/common/stylesheets and www/common/jscripts). */
	static final String STYLESHEET = "multimodal-ingestion.css";
	static final String SCRIPT = "multimodal-ingestion.js";

	private Html()
	{
	}

	/** Links the module's stylesheet and script, through EBX's resource locator and dependency registerer. */
	static void assets(final UIComponentWriter pWriter)
	{
		pWriter.add("<link rel='stylesheet' href='" + Html.esc(Html.versioned(pWriter.getURLForResource(ResourceType.STYLESHEET, Html.STYLESHEET))) + "'>");
		pWriter.addJavaScriptDependency(Html.versioned(pWriter.getURLForResource(ResourceType.JSCRIPT, Html.SCRIPT)));
	}

	/** The fingerprint of the script and stylesheet, written by build.sh; the module version when it is missing. */
	private static final String ASSETS = Html.assetsFingerprint();

	private static String assetsFingerprint()
	{
		try (java.io.InputStream in = Html.class.getResourceAsStream("assets.properties"))
		{
			final java.util.Properties p = new java.util.Properties();
			if (in != null)
			{
				p.load(in);
			}
			final String fp = p.getProperty("assets", "");
			return fp.matches("[0-9a-f]{6,64}") ? fp : IngestionPaths.VERSION;
		}
		catch (final java.io.IOException ex)
		{
			return IngestionPaths.VERSION;
		}
	}

	/** A resource address with the fingerprint, so a changed script or stylesheet is never taken from a browser's cache. */
	static String versioned(final String pUrl)
	{
		return pUrl + (pUrl.indexOf('?') < 0 ? "?" : "&") + "v=" + Html.ASSETS;
	}

	/**
	 * The page's settings for the script: which page it is, its ajax URL, and options (pairs of name and value, written as
	 * {@code data-<name>}).
	 */
	static String page(final String pKind, final String pAjaxUrl, final String... pOptions)
	{
		final StringBuilder b = new StringBuilder("<div id='didx_page' class='didx-hide' data-page='").append(Html.esc(pKind)).append('\'');
		if (pAjaxUrl != null)
		{
			b.append(" data-url='").append(Html.esc(pAjaxUrl)).append('\'');
		}
		for (int i = 0; i + 1 < pOptions.length; i += 2)
		{
			b.append(" data-").append(Html.esc(pOptions[i])).append("='").append(Html.esc(pOptions[i + 1])).append('\'');
		}
		return b.append("></div>").toString();
	}

	/** A button whose action the script runs: {@code data-didx-op} and {@code data-didx-<name>} attributes, no inline handler. */
	static String action(final String pClass, final String pLabel, final String pOp, final String... pParams)
	{
		final StringBuilder b = new StringBuilder("<button type='button' class='").append(Html.esc(pClass)).append("' data-didx-op='")
			.append(Html.esc(pOp)).append('\'');
		for (int i = 0; i + 1 < pParams.length; i += 2)
		{
			b.append(" data-didx-").append(Html.esc(pParams[i])).append("='").append(Html.esc(pParams[i + 1])).append('\'');
		}
		return b.append('>').append(Html.esc(pLabel)).append("</button>").toString();
	}

	static String esc(final Object pText)
	{
		if (pText == null)
		{
			return "";
		}
		final String s = String.valueOf(pText);
		final StringBuilder b = new StringBuilder(s.length() + 16);
		for (final char c : s.toCharArray())
		{
			switch (c)
			{
				case '<':
					b.append("&lt;");
					break;
				case '>':
					b.append("&gt;");
					break;
				case '&':
					b.append("&amp;");
					break;
				case '"':
					b.append("&quot;");
					break;
				case '\'':
					b.append("&#39;");
					break;
				default:
					b.append(c);
			}
		}
		return b.toString();
	}

	/** The confidence badge: High (at or above the threshold), Medium, Low, or "not found". */
	static String confidence(final Object pConfidence, final double pThreshold, final boolean pVerified)
	{
		if (!(pConfidence instanceof Number))
		{
			return "<span class='badge none'>Not found</span>";
		}
		final double c = ((Number) pConfidence).doubleValue();
		final String cls = c >= pThreshold ? "hi" : c >= 0.6 ? "mid" : "lo";
		final String word = c >= pThreshold ? "Sure" : c >= 0.6 ? "Check" : "Unsure";
		return "<span class='badge " + cls + "' title='Confidence " + Math.round(c * 100) + "%" + (pVerified ? ", words found in the document" : "")
			+ "'>" + word + " · " + Math.round(c * 100) + "%</span>";
	}

	static String status(final String pStatus)
	{
		final String s = pStatus == null ? "RECEIVED" : pStatus;
		return "<span class='st " + Html.esc(s) + "'>" + Html.esc(Html.statusWord(s)) + "</span>";
	}

	/** The status of a document in plain words. */
	static String statusWord(final String pStatus)
	{
		final String s = pStatus == null ? "RECEIVED" : pStatus;
		final String word;
		switch (s)
		{
			case "READY":
				word = "Ready for review";
				break;
			case "READING":
				word = "Reading";
				break;
			case "RECEIVED":
				word = "Waiting";
				break;
			case "APPROVED":
				word = "Approved";
				break;
			case "REJECTED":
				word = "Rejected";
				break;
			case "FAILED":
				word = "Could not be read";
				break;
			default:
				word = s.toLowerCase(Locale.ROOT);
		}
		return word;
	}

	static String language(final String pTag)
	{
		if (pTag == null || pTag.isEmpty())
		{
			return "";
		}
		final Locale l = Locale.forLanguageTag(pTag);
		return l.getDisplayLanguage(Locale.ENGLISH);
	}
}
