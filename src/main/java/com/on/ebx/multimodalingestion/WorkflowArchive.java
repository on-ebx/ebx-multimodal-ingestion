package com.on.ebx.multimodalingestion;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Reads the workflow model out of the archive EBX Staging exported (pure Java, tested offline). */
final class WorkflowArchive
{
	static final String MODEL_FOLDER = "model/";
	/** Limits when reading the module's own archive: it is small (under 50 KB unzipped). */
	static final int MAX_ENTRIES = 50;
	static final int MAX_BYTES = 2 * 1024 * 1024;

	private WorkflowArchive()
	{
	}

	/** The EBX archive held in the Staging archive's {@code model/} folder, as an archive of its own. */
	static byte[] model(final InputStream pStagingArchive) throws IOException
	{
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		int entries = 0;
		long total = 0;
		try (ZipInputStream in = new ZipInputStream(pStagingArchive); ZipOutputStream zip = new ZipOutputStream(out))
		{
			for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry())
			{
				final String name = e.getName();
				if (e.isDirectory() || !name.startsWith(WorkflowArchive.MODEL_FOLDER))
				{
					continue;
				}
				final String inner = name.substring(WorkflowArchive.MODEL_FOLDER.length());
				if (inner.isEmpty() || inner.startsWith("/") || inner.contains("..") || inner.contains("\\") || ++entries > WorkflowArchive.MAX_ENTRIES)
				{
					throw new IOException("unexpected entry in the workflow archive: " + name);
				}
				final byte[] bytes = in.readNBytes(WorkflowArchive.MAX_BYTES + 1);
				total += bytes.length;
				if (bytes.length > WorkflowArchive.MAX_BYTES || total > WorkflowArchive.MAX_BYTES)
				{
					throw new IOException("the workflow archive is larger than expected");
				}
				zip.putNextEntry(new ZipEntry(inner));
				zip.write(bytes);
				zip.closeEntry();
			}
		}
		if (entries == 0)
		{
			throw new IOException("no model in the workflow archive");
		}
		return out.toByteArray();
	}
}
