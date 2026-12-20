package com.on.ebx.multimodalingestion.local;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDNonTerminalField;
import org.apache.pdfbox.pdmodel.interactive.form.PDRadioButton;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;

/**
 * PDF without AI (Apache PDFBox): the text of each page, the fields of a fillable form, and, for a page without text (a
 * scan), text recognition when Tesseract is installed. The file is parsed with a temporary-file cache, not in memory, and
 * at most {@link Processor.Limits#maxPages} pages are read.
 */
final class PdfProcessor implements Processor
{
	@Override
	public boolean reads(final FileKind pKind)
	{
		return pKind == FileKind.PDF;
	}

	@Override
	public LocalContent read(final byte[] pContent, final String pFileName, final FileKind pKind, final Limits pLimits) throws Exception
	{
		final LocalContent c = new LocalContent(FileKind.PDF);
		try (PDDocument doc = Loader.loadPDF(pContent, "", null, null, IOUtils.createTempFileOnlyStreamCache()))
		{
			final int pages = Math.min(doc.getNumberOfPages(), pLimits.maxPages);
			if (doc.getNumberOfPages() > pLimits.maxPages)
			{
				c.note = "Only the first " + pLimits.maxPages + " pages were read.";
			}
			PdfProcessor.formFields(doc, c);
			final PDFTextStripper stripper = new PDFTextStripper();
			stripper.setSortByPosition(true);
			int chars = 0;
			boolean anyText = false;
			for (int p = 1; p <= pages; p++)
			{
				Processor.stopIfAsked();
				stripper.setStartPage(p);
				stripper.setEndPage(p);
				String text = stripper.getText(doc);
				if (text.trim().length() >= 20)
				{
					anyText = true;
				}
				else if (Ocr.available())
				{
					final BufferedImage image = new PDFRenderer(doc).renderImageWithDPI(p - 1, 200, ImageType.GRAY);
					final ByteArrayOutputStream png = new ByteArrayOutputStream();
					ImageIO.write(image, "png", png);
					text = Ocr.read(png.toByteArray(), ".png", pLimits.ocrSecondsPerPage);
					c.fromImage = true;
				}
				if (chars + text.length() > pLimits.maxChars)
				{
					text = text.substring(0, Math.max(0, pLimits.maxChars - chars));
					c.note = "The text was cut at " + pLimits.maxChars + " characters.";
				}
				chars += text.length();
				c.pages.add(text);
				LinePairs.add(c, text, p);
				if (chars >= pLimits.maxChars)
				{
					break;
				}
			}
			if (!anyText && !c.fromImage && c.formFields.isEmpty())
			{
				c.note = "This PDF has no text (a scan?) and text recognition (Tesseract) is not installed on the server: only AI can read it.";
			}
		}
		return c;
	}

	private static void formFields(final PDDocument pDoc, final LocalContent pContent)
	{
		final PDAcroForm form = pDoc.getDocumentCatalog().getAcroForm(null);
		if (form == null)
		{
			return;
		}
		for (final PDField f : form.getFieldTree())
		{
			if (f instanceof PDNonTerminalField)
			{
				continue;
			}
			String value;
			if (f instanceof PDCheckBox)
			{
				value = ((PDCheckBox) f).isChecked() ? "Yes" : "No";
			}
			else if (f instanceof PDRadioButton)
			{
				value = ((PDRadioButton) f).getValue();
			}
			else
			{
				value = f.getValueAsString();
			}
			if (value == null || value.trim().isEmpty() || "Off".equals(value))
			{
				continue;
			}
			final String name = f.getAlternateFieldName() != null && !f.getAlternateFieldName().trim().isEmpty() ? f.getAlternateFieldName()
				: f.getPartialName();
			pContent.formFields.put(name, value.trim());
			pContent.addPair(name, value.trim(), 1, LocalContent.Source.FORM);
		}
	}
}
