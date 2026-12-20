package com.on.ebx.multimodalingestion.local;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

/**
 * Word (.docx) and Excel (.xlsx, .xls) without AI (Apache POI). Word: paragraphs as text, and table rows of two cells as
 * label and value. Excel: each sheet as a page; two filled cells side by side as label and value, and a header row with
 * the first row under it as labels and values. Old Word (.doc) files are not read: save them as .docx.
 */
final class OfficeProcessor implements Processor
{
	static
	{
		// zip bombs: refuse an entry that inflates more than 100 times, or one over 100 MB once inflated (POI keeps the
		// duplicate-entry check of CVE-2025-31672 on its own)
		org.apache.poi.openxml4j.util.ZipSecureFile.setMinInflateRatio(0.01);
		org.apache.poi.openxml4j.util.ZipSecureFile.setMaxEntrySize(100L * 1024 * 1024);
	}

	@Override
	public boolean reads(final FileKind pKind)
	{
		return pKind == FileKind.DOCX || pKind == FileKind.XLSX || pKind == FileKind.XLS;
	}

	@Override
	public LocalContent read(final byte[] pContent, final String pFileName, final FileKind pKind, final Limits pLimits) throws Exception
	{
		return pKind == FileKind.DOCX ? OfficeProcessor.word(pContent, pLimits) : OfficeProcessor.excel(pContent, pKind, pLimits);
	}

	private static LocalContent word(final byte[] pContent, final Limits pLimits) throws Exception
	{
		final LocalContent c = new LocalContent(FileKind.DOCX);
		final StringBuilder text = new StringBuilder();
		try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(pContent)))
		{
			for (final IBodyElement e : doc.getBodyElements())
			{
				if (text.length() > pLimits.maxChars)
				{
					c.note = "The text was cut at " + pLimits.maxChars + " characters.";
					break;
				}
				if (e instanceof XWPFParagraph)
				{
					text.append(((XWPFParagraph) e).getText()).append('\n');
				}
				else if (e instanceof XWPFTable)
				{
					final List<XWPFTableRow> rows = ((XWPFTable) e).getRows();
					OfficeProcessor.table(c, OfficeProcessor.cells(rows), 1);
					for (final XWPFTableRow r : rows)
					{
						final List<String> cells = new ArrayList<>();
						r.getTableCells().forEach(cell -> cells.add(cell.getText().trim()));
						text.append(String.join("\t", cells)).append('\n');
					}
				}
			}
		}
		c.pages.add(text.toString());
		LinePairs.add(c, text.toString(), 1);
		return c;
	}

	private static List<List<String>> cells(final List<XWPFTableRow> pRows)
	{
		final List<List<String>> out = new ArrayList<>();
		for (final XWPFTableRow r : pRows)
		{
			final List<String> row = new ArrayList<>();
			r.getTableCells().forEach(cell -> row.add(cell.getText().trim()));
			out.add(row);
		}
		return out;
	}

	private static LocalContent excel(final byte[] pContent, final FileKind pKind, final Limits pLimits) throws Exception
	{
		final LocalContent c = new LocalContent(pKind);
		final DataFormatter format = new DataFormatter();
		try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(pContent)))
		{
			final int sheets = Math.min(wb.getNumberOfSheets(), pLimits.maxPages);
			for (int s = 0; s < sheets; s++)
			{
				Processor.stopIfAsked();
				final Sheet sheet = wb.getSheetAt(s);
				final List<List<String>> rows = new ArrayList<>();
				final StringBuilder text = new StringBuilder();
				for (final Row r : sheet)
				{
					if (rows.size() >= 5000)
					{
						c.note = "Only the first 5,000 rows of each sheet were read.";
						break;
					}
					final List<String> row = new ArrayList<>();
					for (int i = 0; i < Math.max(0, r.getLastCellNum()); i++)
					{
						final Cell cell = r.getCell(i);
						row.add(cell == null ? "" : format.formatCellValue(cell).trim());
					}
					rows.add(row);
					text.append(String.join("\t", row)).append('\n');
				}
				c.pages.add(text.toString());
				OfficeProcessor.table(c, rows, s + 1);
			}
		}
		return c;
	}

	/** Two-cell rows as label/value; a header row and the first row under it as labels/values. */
	static void table(final LocalContent pContent, final List<List<String>> pRows, final int pPage)
	{
		for (final List<String> row : pRows)
		{
			final List<String> filled = new ArrayList<>();
			row.forEach(v -> {
				if (!v.isEmpty())
				{
					filled.add(v);
				}
			});
			if (filled.size() == 2 && LinePairs.looksLikeLabel(filled.get(0)))
			{
				pContent.addPair(filled.get(0), filled.get(1), pPage, LocalContent.Source.TABLE);
			}
		}
		if (pRows.size() >= 2)
		{
			final List<String> header = pRows.get(0);
			final List<String> first = pRows.get(1);
			if (header.size() >= 3 && header.stream().allMatch(h -> h.isEmpty() || LinePairs.looksLikeLabel(h)))
			{
				for (int i = 0; i < header.size() && i < first.size(); i++)
				{
					pContent.addPair(header.get(i), first.get(i), pPage, LocalContent.Source.TABLE);
				}
			}
		}
	}
}
