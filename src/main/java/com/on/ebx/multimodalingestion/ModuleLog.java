package com.on.ebx.multimodalingestion;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.Date;

import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.service.LoggingCategory;

/**
 * The module's log: each line goes to EBX's kernel log and to {@code <EBX home>/multimodal-ingestion/multimodal-ingestion.log}. The file
 * is there because EBX does not always pass a module's lines on (a module's own category is often filtered out, and a
 * module deployed into a running EBX may have its kernel lines dropped); it is kept under 1 MB (one previous file, .1).
 */
final class ModuleLog extends LoggingCategory
{
	private static final ModuleLog INSTANCE = new ModuleLog();
	private static final long MAX = 1024L * 1024L;

	private ModuleLog()
	{
	}

	static LoggingCategory get()
	{
		return ModuleLog.INSTANCE;
	}

	static File file()
	{
		return new File(IngestionPaths.homeFolder(), "multimodal-ingestion.log");
	}

	private static synchronized void write(final String pLevel, final String pText, final Throwable pError)
	{
		try
		{
			final File f = ModuleLog.file();
			f.getParentFile().mkdirs();
			if (f.length() > ModuleLog.MAX)
			{
				final File old = new File(f.getPath() + ".1");
				Files.deleteIfExists(old.toPath());
				f.renameTo(old);
			}
			final StringBuilder b = new StringBuilder(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())).append(' ').append(pLevel).append(' ')
				.append(pText).append('\n');
			if (pError != null)
			{
				final StringWriter s = new StringWriter();
				pError.printStackTrace(new PrintWriter(s));
				b.append(s).append('\n');
			}
			Files.write(f.toPath(), b.toString().getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (final IOException | RuntimeException ex)
		{
			// the kernel log still has the line
		}
	}

	private static LoggingCategory kernel()
	{
		return LoggingCategory.getKernel();
	}

	@Override
	public boolean isDebug()
	{
		return false;
	}

	@Override
	public void debug(final String pText)
	{
		ModuleLog.kernel().debug(pText);
	}

	@Override
	public void debug(final UserMessage pText)
	{
		ModuleLog.kernel().debug(pText);
	}

	@Override
	public boolean isInfo()
	{
		return true;
	}

	@Override
	public void info(final String pText)
	{
		ModuleLog.kernel().info(pText);
		ModuleLog.write("INFO ", pText, null);
	}

	@Override
	public void info(final UserMessage pText)
	{
		this.info(pText.formatMessage(java.util.Locale.ENGLISH));
	}

	@Override
	public boolean isWarn()
	{
		return true;
	}

	@Override
	public void warn(final String pText)
	{
		ModuleLog.kernel().warn(pText);
		ModuleLog.write("WARN ", pText, null);
	}

	@Override
	public void warn(final UserMessage pText)
	{
		this.warn(pText.formatMessage(java.util.Locale.ENGLISH));
	}

	@Override
	public void error(final String pText)
	{
		ModuleLog.kernel().error(pText);
		ModuleLog.write("ERROR", pText, null);
	}

	@Override
	public void error(final UserMessage pText)
	{
		this.error(pText.formatMessage(java.util.Locale.ENGLISH));
	}

	@Override
	public void error(final String pText, final Throwable pError)
	{
		ModuleLog.kernel().error(pText, pError);
		ModuleLog.write("ERROR", pText, pError);
	}

	@Override
	public void error(final UserMessage pText, final Throwable pError)
	{
		this.error(pText.formatMessage(java.util.Locale.ENGLISH), pError);
	}
}
