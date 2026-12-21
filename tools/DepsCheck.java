/*
 * ON EBX Multimodal Data Ingestion: inventory of the third-party jars bundled in the war, and the advisories published
 * against them on OSV (https://osv.dev, the public vulnerability database).
 * Copyright 2026 ON EBX. Licensed under the Apache License, Version 2.0 (see LICENSE).
 *
 * Run from the module folder with the JDK alone (single-file source launch, Java 17), Jackson taken from the war's libraries:
 *
 *   java -cp "src/main/webapp/WEB-INF/lib/*" tools/DepsCheck.java                 inventory + OSV; exit 1 on an advisory not accepted
 *   java -cp "src/main/webapp/WEB-INF/lib/*" tools/DepsCheck.java --offline       inventory only (no network)
 *   java -cp "src/main/webapp/WEB-INF/lib/*" tools/DepsCheck.java --require-osv   fail when OSV cannot be reached (use for a release)
 *   ... tools/DepsCheck.java --lib <folder>                                       check the jars of another folder (for example an unpacked war)
 *
 * Only Maven coordinates and versions are sent to OSV. tools/DEPS-KNOWN.txt lists advisories reviewed and accepted, one per
 * line: "<advisory id> <groupId:artifactId> <reason>"; an accepted advisory is still printed.
 */

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

public final class DepsCheck
{
	private static final URI OSV = URI.create("https://api.osv.dev/v1/querybatch");
	private static final ObjectMapper JSON = new ObjectMapper();
	/** Jars without pom.properties: their Maven group. */
	private static final Map<String, String> GROUPS = Map.of("SparseBitSet", "com.zaxxer", "curvesapi", "com.github.virtuald", "poi", "org.apache.poi",
		"poi-ooxml", "org.apache.poi", "poi-ooxml-lite", "org.apache.poi", "xmlbeans", "org.apache.xmlbeans");
	private static final Pattern NAME = Pattern.compile("^(.*?)-(\\d[\\w.\\-]*)$");

	private DepsCheck()
	{
	}

	/** A bundled jar and its Maven coordinates (group may be null when unknown). */
	private record Jar(String file, String group, String artifact, String version)
	{
	}

	public static void main(final String[] pArgs) throws Exception
	{
		final List<String> args = Arrays.asList(pArgs);
		final int libIndex = args.indexOf("--lib");
		final Path lib = Path.of(libIndex >= 0 && libIndex + 1 < pArgs.length ? pArgs[libIndex + 1] : "src/main/webapp/WEB-INF/lib");
		final List<Jar> jars = new ArrayList<>();
		if (Files.isDirectory(lib))
		{
			try (Stream<Path> files = Files.list(lib))
			{
				for (final Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".jar")).sorted()::iterator)
				{
					jars.add(DepsCheck.coordinates(p));
				}
			}
		}
		if (jars.isEmpty())
		{
			System.out.println("no jar in " + lib + ": run ./build.sh first, or name a folder with --lib");
			System.exit(1);
		}
		System.out.println(jars.size() + " bundled jar(s):");
		for (final Jar j : jars)
		{
			System.out.printf("  %-40s %s:%s %s%n", j.file(), j.group() == null ? "?" : j.group(), j.artifact(), j.version());
		}
		if (args.contains("--offline"))
		{
			return;
		}
		final List<Jar> known = jars.stream().filter(j -> j.group() != null).toList();
		final JsonNode results;
		try
		{
			results = DepsCheck.osv(known);
		}
		catch (final IOException ex)
		{
			System.out.println(System.lineSeparator() + "OSV could not be reached (" + ex.getMessage() + "): advisories not checked.");
			System.exit(args.contains("--require-osv") ? 1 : 0);
			return;
		}
		final Map<String, String> accepted = DepsCheck.accepted(Path.of("tools/DEPS-KNOWN.txt"));
		int open = 0;
		boolean any = false;
		System.out.println(System.lineSeparator() + "Advisories (OSV):");
		for (int i = 0; i < known.size() && i < results.size(); i++)
		{
			final Jar j = known.get(i);
			for (final JsonNode vuln : results.get(i).path("vulns"))
			{
				any = true;
				final String id = vuln.path("id").asText();
				final String note = accepted.get(id + " " + j.group() + ":" + j.artifact());
				if (note == null)
				{
					open++;
				}
				System.out.printf("  %s %-24s %s:%s %s%s%n", note == null ? "OPEN    " : "accepted", id, j.group(), j.artifact(), j.version(),
					note == null || note.isEmpty() ? "" : "  (" + note + ")");
			}
		}
		if (!any)
		{
			System.out.println("  none");
		}
		System.exit(open == 0 ? 0 : 1);
	}

	/** Coordinates from META-INF/maven/**&#47;pom.properties, else from the file name. */
	private static Jar coordinates(final Path pJar) throws IOException
	{
		final String file = pJar.getFileName().toString();
		try (ZipFile zip = new ZipFile(pJar.toFile()))
		{
			for (final Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements();)
			{
				final ZipEntry entry = e.nextElement();
				if (entry.getName().startsWith("META-INF/maven/") && entry.getName().endsWith("/pom.properties"))
				{
					final Properties p = new Properties();
					try (InputStream in = zip.getInputStream(entry))
					{
						p.load(in);
					}
					if (p.getProperty("groupId") != null && p.getProperty("artifactId") != null && p.getProperty("version") != null)
					{
						return new Jar(file, p.getProperty("groupId"), p.getProperty("artifactId"), p.getProperty("version"));
					}
				}
			}
		}
		final String stem = file.substring(0, file.length() - ".jar".length());
		final Matcher m = DepsCheck.NAME.matcher(stem);
		final String artifact = m.matches() ? m.group(1) : stem;
		return new Jar(file, DepsCheck.GROUPS.get(artifact), artifact, m.matches() ? m.group(2) : "?");
	}

	private static Map<String, String> accepted(final Path pFile) throws IOException
	{
		final Map<String, String> out = new HashMap<>();
		if (!Files.exists(pFile))
		{
			return out;
		}
		for (final String raw : Files.readAllLines(pFile, StandardCharsets.UTF_8))
		{
			final String line = raw.strip();
			if (line.isEmpty() || line.startsWith("#"))
			{
				continue;
			}
			final String[] parts = line.split("\\s+", 3);
			if (parts.length >= 2)
			{
				out.put(parts[0] + " " + parts[1], parts.length > 2 ? parts[2] : "");
			}
		}
		return out;
	}

	private static JsonNode osv(final List<Jar> pJars) throws IOException
	{
		final ObjectNode body = DepsCheck.JSON.createObjectNode();
		final ArrayNode queries = body.putArray("queries");
		for (final Jar j : pJars)
		{
			final ObjectNode q = queries.addObject();
			q.putObject("package").put("name", j.group() + ":" + j.artifact()).put("ecosystem", "Maven");
			q.put("version", j.version());
		}
		final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
		final HttpRequest request = HttpRequest.newBuilder(DepsCheck.OSV).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(DepsCheck.JSON.writeValueAsString(body))).build();
		try
		{
			final HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
			if (response.statusCode() != 200)
			{
				throw new IOException("HTTP " + response.statusCode());
			}
			return DepsCheck.JSON.readTree(response.body()).path("results");
		}
		catch (final InterruptedException ex)
		{
			Thread.currentThread().interrupt();
			throw new IOException("interrupted", ex);
		}
	}
}
