package com.on.ebx.multimodalingestion;

import java.util.Locale;

/** HTML helpers and the shared look of the module's pages (prefix {@code didx}). */
final class Html
{
	static final String CSS = ".didx{font:14px/1.45 system-ui,-apple-system,'Segoe UI',Roboto,sans-serif;color:#1d2433;max-width:1400px}"
		+ ".didx h2{font-size:18px;margin:4px 0 12px}.didx h3{font-size:15px;margin:18px 0 8px}"
		+ ".didx .tiles{display:flex;gap:12px;flex-wrap:wrap;margin:4px 0 14px}"
		+ ".didx .tile{flex:1 1 150px;border:1px solid #dde2ea;border-radius:10px;padding:12px 14px;background:#fff}"
		+ ".didx .tile b{display:block;font-size:26px;line-height:1.1}.didx .tile span{color:#5b6475;font-size:13px}"
		+ ".didx .tile.ready b{color:#3931EC}.didx .tile.failed b{color:#b3261e}.didx .tile.done b{color:#1b7f3b}"
		+ ".didx table.list{border-collapse:collapse;width:100%;background:#fff;border:1px solid #dde2ea;border-radius:10px;overflow:hidden}"
		+ ".didx table.list td,.didx table.list th{padding:8px 10px;border-bottom:1px solid #eef1f5;text-align:left;vertical-align:top}"
		+ ".didx table.list th{font-weight:600;color:#5b6475;font-size:12px;text-transform:uppercase;letter-spacing:.03em;background:#f7f8fb}"
		+ ".didx .btn{display:inline-block;border:1px solid #3931EC;background:#3931EC;color:#fff;border-radius:6px;padding:6px 12px;font-size:13px;"
		+ "cursor:pointer;text-decoration:none;margin:0 6px 0 0;font-weight:500}.didx .btn:hover{filter:brightness(1.1)}"
		+ ".didx .btn.sec{background:#fff;color:#3931EC}.didx .btn.warn{background:#fff;color:#b3261e;border-color:#b3261e}"
		+ ".didx .btn.small{padding:3px 9px;font-size:12px}.didx .btn[disabled]{opacity:.45;cursor:default}"
		+ ".didx .muted{color:#5b6475}.didx .msg{padding:10px 12px;border-radius:8px;margin:8px 0}"
		+ ".didx .msg.ok{background:#e7f5ec;color:#14532d}.didx .msg.ko{background:#fdecea;color:#7f1d1d}.didx .msg.info{background:#eef0fe;color:#1e1b6b}"
		+ ".didx .badge{display:inline-block;border-radius:10px;padding:1px 8px;font-size:12px;font-weight:600}"
		+ ".didx .hi{background:#e7f5ec;color:#14532d}.didx .mid{background:#fff4e0;color:#7a4b00}.didx .lo{background:#fdecea;color:#7f1d1d}"
		+ ".didx .none{background:#eef1f5;color:#5b6475}"
		+ ".didx .st{font-size:12px;font-weight:600;border-radius:10px;padding:1px 8px;background:#eef1f5}"
		+ ".didx .st.READY{background:#eef0fe;color:#3931EC}.didx .st.FAILED{background:#fdecea;color:#b3261e}.didx .st.APPROVED{background:#e7f5ec;color:#1b7f3b}"
		+ ".didx .st.READING,.didx .st.RECEIVED{background:#fff4e0;color:#7a4b00}.didx .st.REJECTED{background:#eef1f5;color:#5b6475}"
		+ ".didx .split{display:flex;gap:16px;align-items:flex-start}.didx .viewer{flex:1 1 50%;position:sticky;top:0;min-width:320px}"
		+ ".didx .viewer iframe,.didx .viewer img{width:100%;height:78vh;border:1px solid #dde2ea;border-radius:8px;background:#f7f8fb;object-fit:contain}"
		+ ".didx .fields{flex:1 1 50%;min-width:360px}"
		+ ".didx .field{border:1px solid #dde2ea;border-radius:10px;padding:10px 12px;margin:0 0 8px;background:#fff}"
		+ ".didx .field.ACCEPTED{border-left:4px solid #1b7f3b}.didx .field.CORRECTED{border-left:4px solid #3931EC}"
		+ ".didx .field.REJECTED{border-left:4px solid #b3261e;opacity:.75}.didx .field.PENDING{border-left:4px solid #e0a100}"
		+ ".didx .field .top{display:flex;justify-content:space-between;gap:8px;align-items:center}"
		+ ".didx .field label{font-weight:600}.didx .field input[type=text]{width:100%;box-sizing:border-box;padding:6px 8px;border:1px solid #c9d0db;"
		+ "border-radius:6px;margin:6px 0;font:inherit}.didx .field select{padding:6px;border:1px solid #c9d0db;border-radius:6px;margin:6px 0}"
		+ ".didx .quote{font-size:12px;color:#5b6475;margin:2px 0 6px}.didx .quote a{color:#3931EC;cursor:pointer}"
		+ ".didx .now{font-size:12px;color:#5b6475}.didx .bar{display:flex;gap:6px;flex-wrap:wrap;align-items:center;margin:0 0 12px}"
		+ ".didx .hidden{display:none}#didx_open,#didx_next{display:none}";

	/**
	 * didxAjax(url, params): calls a user service's ajax URL with POST (the parameters in the body, never in the address),
	 * falling back to GET only where the server refuses POST; answers the text inside EBX's CDATA envelope.
	 */
	static final String JS = "window.didxAjax=async function(url,params){var b=new URLSearchParams();for(var k in (params||{})){b.append(k,params[k]);}"
		+ "var r=await fetch(url,{method:'POST',credentials:'same-origin',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:b.toString()});"
		+ "if(r.status===405){r=await fetch(url+(url.indexOf('?')<0?'?':'&')+b.toString(),{credentials:'same-origin'});}"
		+ "var t=await r.text();var m=t.match(/<!\\[CDATA\\[([\\s\\S]*)\\]\\]>/);"
		+ "return m?m[1]:t;};";

	private Html()
	{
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

	/** A JavaScript string literal. */
	static String js(final String pText)
	{
		if (pText == null)
		{
			return "null";
		}
		final StringBuilder b = new StringBuilder("'");
		for (final char c : pText.toCharArray())
		{
			if (c == '\'' || c == '\\')
			{
				b.append('\\').append(c);
			}
			else if (c == '\n')
			{
				b.append("\\n");
			}
			else if (c == '\r')
			{
				continue;
			}
			else if (c == '<')
			{
				b.append("\\x3c");
			}
			else
			{
				b.append(c);
			}
		}
		return b.append('\'').toString();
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
		return "<span class='st " + Html.esc(s) + "'>" + word + "</span>";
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
