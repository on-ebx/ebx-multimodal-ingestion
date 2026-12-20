package com.on.ebx.multimodalingestion.local;

/** Photo or scanned image without AI: text recognition with Tesseract when it is installed, otherwise a clear note. */
final class ImageProcessor implements Processor
{
	@Override
	public boolean reads(final FileKind pKind)
	{
		return pKind == FileKind.IMAGE;
	}

	@Override
	public LocalContent read(final byte[] pContent, final String pFileName, final FileKind pKind, final Limits pLimits) throws Exception
	{
		final LocalContent c = new LocalContent(FileKind.IMAGE);
		c.fromImage = true;
		if (!Ocr.available())
		{
			c.note = "This is an image and text recognition (Tesseract) is not installed on the server: only AI can read it.";
			return c;
		}
		final String name = pFileName == null ? "" : pFileName.toLowerCase(java.util.Locale.ROOT);
		final String suffix = name.contains(".") ? name.substring(name.lastIndexOf('.')) : ".png";
		final String text = Ocr.read(pContent, suffix, pLimits.ocrSecondsPerPage);
		c.pages.add(text.length() > pLimits.maxChars ? text.substring(0, pLimits.maxChars) : text);
		LinePairs.add(c, c.pages.get(0), 1);
		return c;
	}
}
