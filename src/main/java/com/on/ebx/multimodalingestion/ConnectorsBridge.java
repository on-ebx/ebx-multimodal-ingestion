package com.on.ebx.multimodalingestion;

import java.lang.management.ManagementFactory;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.management.MBeanServer;
import javax.management.ObjectName;

import com.orchestranetworks.service.Session;

/**
 * The way to ebx-connectors inside the same EBX: its in-JVM bridge, the MBean {@code com.on.ebx.connectors:type=InJvmMcp}
 * registered by ebx-connectors at startup (the same bridge the MDM Factory uses). Its one operation takes an EBX session
 * and a JSON-RPC message, and runs the MCP tool with that session; no HTTP, no account, no class shared between the two
 * modules (JDK types only, through the platform MBean server).
 *
 * <p>The session given is the module's system-user session (decision of 2026-12-17: {@code connectors_call} needs the
 * Connectors MANAGE right, which stewards should not need; this module checks the person's own rights first). Each call
 * runs on a daemon thread under a time limit, so a Connectors that never answers cannot hold a reading forever.
 */
final class ConnectorsBridge implements ConnectorsClient.Transport
{
	static final String OBJECT_NAME = "com.on.ebx.connectors:type=InJvmMcp";
	private static final String[] SIGNATURE = { Object.class.getName(), String.class.getName() };

	private static ExecutorService pool;

	private final Session session;
	private final int timeoutSeconds;

	ConnectorsBridge(final Session pSession, final int pTimeoutSeconds)
	{
		this.session = pSession;
		this.timeoutSeconds = Math.max(30, Math.min(1800, pTimeoutSeconds));
	}

	/** Whether ebx-connectors is deployed and its bridge registered in this EBX. */
	static boolean available()
	{
		try
		{
			return ManagementFactory.getPlatformMBeanServer().isRegistered(new ObjectName(ConnectorsBridge.OBJECT_NAME));
		}
		catch (final Exception ex)
		{
			return false;
		}
	}

	@Override
	public String exchange(final String pMessage) throws ConnectorsClient.Failure
	{
		if (!ConnectorsBridge.available())
		{
			throw new ConnectorsClient.Failure(ConnectorsClient.Failure.Kind.NOT_INSTALLED,
				"ebx-connectors is not installed on this server, or not started: Multimodal Ingestion reads documents through it.");
		}
		final Future<String> answer = ConnectorsBridge.pool().submit(() -> {
			final MBeanServer server = ManagementFactory.getPlatformMBeanServer();
			final Object result = server.invoke(new ObjectName(ConnectorsBridge.OBJECT_NAME), "handle", new Object[] { this.session, pMessage },
				ConnectorsBridge.SIGNATURE);
			return result == null ? "" : result.toString();
		});
		try
		{
			return answer.get(this.timeoutSeconds, TimeUnit.SECONDS);
		}
		catch (final TimeoutException ex)
		{
			answer.cancel(true);
			throw new ConnectorsClient.Failure(ConnectorsClient.Failure.Kind.DOCUMENT, "No answer within " + this.timeoutSeconds
				+ " seconds (setting Time limit per document).");
		}
		catch (final InterruptedException ex)
		{
			Thread.currentThread().interrupt();
			throw new ConnectorsClient.Failure(ConnectorsClient.Failure.Kind.DOCUMENT, "Reading stopped.");
		}
		catch (final ExecutionException ex)
		{
			final Throwable cause = ex.getCause() == null ? ex : ex.getCause();
			throw new ConnectorsClient.Failure(ConnectorsClient.Failure.Kind.DOCUMENT, "ebx-connectors could not be called: " + cause);
		}
	}

	private static synchronized ExecutorService pool()
	{
		if (ConnectorsBridge.pool == null)
		{
			ConnectorsBridge.pool = Executors.newCachedThreadPool(r -> {
				final Thread t = new Thread(r, "ebx-multimodal-ingestion-connectors");
				t.setDaemon(true);
				return t;
			});
		}
		return ConnectorsBridge.pool;
	}

	/** Module stop: no thread of this module may outlive its class loader. */
	static synchronized void stop()
	{
		if (ConnectorsBridge.pool != null)
		{
			ConnectorsBridge.pool.shutdownNow();
			ConnectorsBridge.pool = null;
		}
	}
}
