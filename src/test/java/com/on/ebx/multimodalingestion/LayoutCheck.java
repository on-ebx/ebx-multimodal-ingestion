package com.on.ebx.multimodalingestion;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Checks that every field and association a Layout Designer layout of the module names exists in its table, by reading the
 * module's data models (WEB-INF/ebx/schemas) and the layouts (resources/.../layouts). Run with the offline tests.
 */
final class LayoutCheck
{
	private static final String XS = XMLConstants.W3C_XML_SCHEMA_NS_URI;
	private static final String OSD = "urn:ebx-schemas:common_1.0";
	private static final File SCHEMAS = new File("src/main/webapp/WEB-INF/ebx/schemas");
	private static final File LAYOUTS = new File("src/main/resources/com/on/ebx/multimodalingestion/layouts");

	private LayoutCheck()
	{
	}

	static void run(final BiConsumer<String, Boolean> pCheck) throws Exception
	{
		final Map<String, Set<String>> tables = new HashMap<>();
		for (final String model : new String[] { "MultimodalIngestion", "MultimodalIngestionDemo" })
		{
			LayoutCheck.tables(new File(LayoutCheck.SCHEMAS, model + ".xsd"), model, tables);
		}
		final File[] files = LayoutCheck.LAYOUTS.listFiles((d, n) -> n.endsWith(".json"));
		pCheck.accept("layouts found", files != null && files.length > 0);
		if (files == null)
		{
			return;
		}
		for (final File f : files)
		{
			final String[] parts = f.getName().split("\\.");
			final Set<String> fields = tables.get(parts[0] + "." + parts[1]);
			pCheck.accept("layout " + f.getName() + ": its table exists", fields != null);
			if (fields == null)
			{
				continue;
			}
			final Set<String> missing = new HashSet<>();
			LayoutCheck.walk(Extraction.MAPPER.readTree(f), fields, missing);
			pCheck.accept("layout " + f.getName() + ": every field exists" + (missing.isEmpty() ? "" : " (missing " + missing + ")"), missing.isEmpty());
		}
	}

	/** The field names of each table of a model: the elements declared directly under each table's sequence. */
	private static void tables(final File pXsd, final String pModel, final Map<String, Set<String>> pOut) throws Exception
	{
		final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setNamespaceAware(true);
		factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		factory.setExpandEntityReferences(false);
		final DocumentBuilder builder = factory.newDocumentBuilder();
		final NodeList elements = builder.parse(pXsd).getElementsByTagNameNS(LayoutCheck.XS, "element");
		for (int i = 0; i < elements.getLength(); i++)
		{
			final Element e = (Element) elements.item(i);
			if (e.getElementsByTagNameNS(LayoutCheck.OSD, "table").getLength() == 0 || !LayoutCheck.isTable(e))
			{
				continue;
			}
			final Set<String> fields = new HashSet<>();
			final Element sequence = LayoutCheck.child(LayoutCheck.child(e, "complexType"), "sequence");
			for (Node n = sequence == null ? null : sequence.getFirstChild(); n != null; n = n.getNextSibling())
			{
				if (n instanceof Element && "element".equals(n.getLocalName()))
				{
					fields.add(((Element) n).getAttribute("name"));
				}
			}
			pOut.put(pModel + "." + e.getAttribute("name"), fields);
		}
	}

	/** True when the element's own annotation declares osd:table (not a nested element's). */
	private static boolean isTable(final Element pElement)
	{
		final Element appinfo = LayoutCheck.child(LayoutCheck.child(pElement, "annotation"), "appinfo");
		return appinfo != null && appinfo.getElementsByTagNameNS(LayoutCheck.OSD, "table").getLength() > 0;
	}

	private static Element child(final Element pParent, final String pLocalName)
	{
		for (Node n = pParent == null ? null : pParent.getFirstChild(); n != null; n = n.getNextSibling())
		{
			if (n instanceof Element && pLocalName.equals(n.getLocalName()))
			{
				return (Element) n;
			}
		}
		return null;
	}

	/** Every "/field" path a layout names (keys p, a, title, field; lists sub, chips, count, fields), outside /root/ paths. */
	private static void walk(final JsonNode pNode, final Set<String> pFields, final Set<String> pMissing)
	{
		if (pNode.isObject())
		{
			pNode.fields().forEachRemaining(entry -> {
				final String key = entry.getKey();
				final JsonNode v = entry.getValue();
				if (v.isTextual() && ("p".equals(key) || "a".equals(key) || "title".equals(key) || "field".equals(key)))
				{
					LayoutCheck.name(v.asText(), pFields, pMissing);
				}
				else if (v.isArray() && ("sub".equals(key) || "chips".equals(key) || "count".equals(key) || "fields".equals(key)))
				{
					v.forEach(x -> {
						if (x.isTextual())
						{
							LayoutCheck.name(x.asText(), pFields, pMissing);
						}
					});
					LayoutCheck.walk(v, pFields, pMissing);
				}
				else
				{
					LayoutCheck.walk(v, pFields, pMissing);
				}
			});
		}
		else if (pNode.isArray())
		{
			for (final JsonNode x : pNode)
			{
				LayoutCheck.walk(x, pFields, pMissing);
			}
		}
	}

	private static void name(final String pPath, final Set<String> pFields, final Set<String> pMissing)
	{
		if (pPath.startsWith("/") && !pPath.startsWith("/root/") && !pFields.contains(pPath.substring(1)))
		{
			pMissing.add(pPath);
		}
	}
}
