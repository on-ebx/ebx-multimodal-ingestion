package com.on.ebx.multimodalingestion.local;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a file processor found in a file, without AI: its text page by page, the fields of a fillable form, and pairs of a
 * label and a value (from "Label: value" lines, two-cell table rows, header and data rows, XML and JSON paths).
 */
public final class LocalContent
{
	/** Where a pair was read from: its weight in the confidence. */
	public enum Source
	{
		/** A field of a fillable PDF form: the value is exactly what was typed. */
		FORM(0.85),
		/** An element of XML or JSON: exact. */
		STRUCTURE(0.85),
		/** A table row or a spreadsheet cell next to its label. */
		TABLE(0.8),
		/** A "Label: value" line of the text. */
		TEXT(0.75),
		/** A label line followed by its value line. */
		NEXT_LINE(0.7),
		/** Text recognised in an image (OCR): letters can be wrong. */
		OCR(0.6);

		public final double weight;

		Source(final double pWeight)
		{
			this.weight = pWeight;
		}
	}

	/** A label and the value written next to it. */
	public static final class Pair
	{
		public final String label;
		public final String value;
		public final int page;
		public final Source source;

		public Pair(final String pLabel, final String pValue, final int pPage, final Source pSource)
		{
			this.label = pLabel == null ? "" : pLabel.trim();
			this.value = pValue == null ? "" : pValue.trim();
			this.page = pPage;
			this.source = pSource;
		}

		@Override
		public String toString()
		{
			return this.label + " = " + this.value + " (p" + this.page + ", " + this.source + ")";
		}
	}

	public final FileKind kind;
	/** Text of each page (one page for formats without pages). */
	public final List<String> pages = new ArrayList<>();
	/** Fields of a fillable form, name to value. */
	public final Map<String, String> formFields = new LinkedHashMap<>();
	public final List<Pair> pairs = new ArrayList<>();
	/** True when the text came from OCR. */
	public boolean fromImage;
	/** A remark for the steward (no text found, OCR not available, text cut at the page limit...), or null. */
	public String note;

	public LocalContent(final FileKind pKind)
	{
		this.kind = pKind;
	}

	public void addPair(final String pLabel, final String pValue, final int pPage, final Source pSource)
	{
		if (pLabel != null && pValue != null && !pLabel.trim().isEmpty() && !pValue.trim().isEmpty())
		{
			this.pairs.add(new Pair(pLabel, pValue, pPage, this.fromImage ? Source.OCR : pSource));
		}
	}

	public String allText()
	{
		return String.join("\n", this.pages);
	}
}
