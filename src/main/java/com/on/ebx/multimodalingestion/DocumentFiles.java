package com.on.ebx.multimodalingestion;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

import com.on.ebx.multimodalingestion.local.FileKind;

/**
 * Keeps the uploaded files in the module's folder under the EBX home ({@code <EBX home>/multimodal-ingestion/documents/<id>/<file>}),
 * one folder per document, and recognises their format. Plain Java: tested offline.
 *
 * <p>A stored path is always relative to the documents folder and is checked to stay inside it when read back, so a value
 * changed in the Document table cannot make the module read another file of the server.
 */
public final class DocumentFiles
{
	/**
	 * Formats a document can have. {@code aiReads}: the ebx-connectors document engine reads it (images and PDFs without
	 * text through its vision option); the others are read by the module itself. {@code binary}: a file whose name claims
	 * this format must also have its bytes.
	 */
	public enum Format
	{
		PDF("application/pdf", true, true),
		DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document", true, true),
		XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", false, true),
		XLS("application/vnd.ms-excel", false, true),
		TXT("text/plain", true, false),
		MD("text/markdown", true, false),
		CSV("text/csv", true, false),
		HTML("text/html", true, false),
		XML("application/xml", false, false),
		JSON("application/json", false, false),
		EML("message/rfc822", false, false),
		PNG("image/png", true, true),
		JPEG("image/jpeg", true, true),
		GIF("image/gif", true, true),
		WEBP("image/webp", true, true),
		TIFF("image/tiff", false, true),
		BMP("image/bmp", false, true);

		public final String mimeType;
		public final boolean aiReads;
		final boolean binary;

		Format(final String pMime, final boolean pAiReads, final boolean pBinary)
		{
			this.mimeType = pMime;
			this.aiReads = pAiReads;
			this.binary = pBinary;
		}

		public boolean isImage()
		{
			return this == PNG || this == JPEG || this == GIF || this == WEBP || this == TIFF || this == BMP;
		}

		public String code()
		{
			return this.name().toLowerCase(Locale.ROOT);
		}

		/** The format of a stored code, or null. */
		public static Format ofCode(final String pCode)
		{
			for (final Format f : Format.values())
			{
				if (f.code().equals(pCode))
				{
					return f;
				}
			}
			return null;
		}
	}

	/** What the upload page says the module accepts, in plain words. */
	public static final String ACCEPTED = "PDF, Word (.docx), Excel (.xlsx, .xls), XML, JSON, CSV, text, HTML, e-mail (.eml), "
		+ "or an image (PNG, JPEG, GIF, WebP, TIFF, BMP) such as a photo or a scan";

	private final File root;

	public DocumentFiles(final File pRoot)
	{
		this.root = pRoot;
	}

	public File root()
	{
		return this.root;
	}

	/**
	 * The format of a file from its content ({@link FileKind}), the name helping only where content cannot tell (CSV,
	 * Markdown). Null when the module cannot read it, or when the name claims a binary format the bytes do not have (a
	 * renamed file).
	 */
	public static Format detect(final String pFileName, final byte[] pContent)
	{
		final byte[] b = pContent == null ? new byte[0] : pContent;
		final Format byName = DocumentFiles.extension(pFileName);
		switch (FileKind.detect(b, pFileName))
		{
			case PDF:
				return Format.PDF;
			case IMAGE:
				return DocumentFiles.image(b);
			case DOCX:
				return Format.DOCX;
			case XLSX:
				return Format.XLSX;
			case XLS:
				return Format.XLS;
			case DOC:
			case UNKNOWN:
				return null;
			default:
				break;
		}
		if (byName != null && byName.binary)
		{
			return null; // "spec.pdf" holding text
		}
		switch (FileKind.detect(b, pFileName))
		{
			case CSV:
				return Format.CSV;
			case XML:
				return Format.XML;
			case JSON:
				return Format.JSON;
			case HTML:
				return Format.HTML;
			case EMAIL:
				return Format.EML;
			default:
				return byName == Format.MD || byName == Format.CSV ? byName : Format.TXT;
		}
	}

	/** True for an old Word file (.doc), which is refused with its own message. */
	public static boolean isOldWord(final String pFileName, final byte[] pContent)
	{
		return FileKind.detect(pContent == null ? new byte[0] : pContent, pFileName) == FileKind.DOC;
	}

	private static Format image(final byte[] pB)
	{
		if ((pB[0] & 0xff) == 0x89)
		{
			return Format.PNG;
		}
		if ((pB[0] & 0xff) == 0xFF)
		{
			return Format.JPEG;
		}
		if (pB[0] == 'G')
		{
			return Format.GIF;
		}
		if (pB[0] == 'B')
		{
			return Format.BMP;
		}
		if (pB[0] == 'R')
		{
			return Format.WEBP;
		}
		return Format.TIFF;
	}

	static Format extension(final String pFileName)
	{
		final String n = pFileName == null ? "" : pFileName.toLowerCase(Locale.ROOT);
		final int dot = n.lastIndexOf('.');
		final String ext = dot < 0 ? "" : n.substring(dot + 1);
		switch (ext)
		{
			case "pdf":
				return Format.PDF;
			case "docx":
				return Format.DOCX;
			case "xlsx":
				return Format.XLSX;
			case "xls":
				return Format.XLS;
			case "xml":
				return Format.XML;
			case "json":
				return Format.JSON;
			case "eml":
				return Format.EML;
			case "tif":
			case "tiff":
				return Format.TIFF;
			case "bmp":
				return Format.BMP;
			case "txt":
				return Format.TXT;
			case "md":
				return Format.MD;
			case "csv":
				return Format.CSV;
			case "htm":
			case "html":
				return Format.HTML;
			case "png":
				return Format.PNG;
			case "jpg":
			case "jpeg":
				return Format.JPEG;
			case "gif":
				return Format.GIF;
			case "webp":
				return Format.WEBP;
			default:
				return null;
		}
	}

	/** A file name safe on any disk: the last path part, without control or reserved characters, at most 120 characters. */
	public static String safeFileName(final String pName)
	{
		String n = pName == null ? "" : pName.replace('\\', '/');
		n = n.substring(n.lastIndexOf('/') + 1);
		n = n.replaceAll("[\\x00-\\x1f<>:\"|?*]", "_").replaceAll("^\\.+", "").trim();
		if (n.isEmpty())
		{
			n = "document";
		}
		if (n.length() > 120)
		{
			final int dot = n.lastIndexOf('.');
			final String ext = dot > 0 && n.length() - dot <= 8 ? n.substring(dot) : "";
			n = n.substring(0, 120 - ext.length()) + ext;
		}
		return n;
	}

	/** Stores the content of a document and returns its path relative to the documents folder ({@code 12/spec.pdf}). */
	public String store(final int pDocumentId, final String pFileName, final byte[] pContent) throws IOException
	{
		final String relative = pDocumentId + "/" + DocumentFiles.safeFileName(pFileName);
		final File file = this.resolve(relative);
		Files.createDirectories(file.getParentFile().toPath());
		Files.write(file.toPath(), pContent, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
		return relative;
	}

	/** Reads a stored document back. */
	public byte[] read(final String pRelative) throws IOException
	{
		return Files.readAllBytes(this.resolve(pRelative).toPath());
	}

	/** Deletes a stored document and its folder (when empty). */
	public void delete(final String pRelative) throws IOException
	{
		final File file = this.resolve(pRelative);
		Files.deleteIfExists(file.toPath());
		final File folder = file.getParentFile();
		final String[] left = folder.list();
		if (left != null && left.length == 0)
		{
			Files.deleteIfExists(folder.toPath());
		}
	}

	/** The file of a stored path, refused when the path leaves the documents folder. */
	File resolve(final String pRelative) throws IOException
	{
		if (pRelative == null || pRelative.isEmpty())
		{
			throw new IOException("No stored file");
		}
		final File base = this.root.getCanonicalFile();
		final File file = new File(base, pRelative).getCanonicalFile();
		if (!file.toPath().startsWith(base.toPath()) || file.equals(base))
		{
			throw new IOException("Refused: " + pRelative + " is outside the documents folder");
		}
		return file;
	}
}
