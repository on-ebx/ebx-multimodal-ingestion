package com.on.ebx.multimodalingestion.local;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * XML, JSON and CSV without AI: every leaf value with its element or key name as label (exact, no guessing), and for CSV
 * the header with the first data row. XML is parsed with DTDs and external entities refused.
 */
final class StructuredProcessor implements Processor
{
	private static final ObjectMapper JSON = new ObjectMapper();

	@Override
	public boolean reads(final FileKind pKind)
	{
		return pKind == FileKind.XML || pKind == FileKind.JSON || pKind == FileKind.CSV;
	}

	@Override
	public LocalContent read(final byte[] pContent, final String pFileName, final FileKind pKind, final Limits pLimits) throws Exception
	{
		final LocalContent c = new LocalContent(pKind);
		final String text = new String(pContent, StandardCharsets.UTF_8);
		c.pages.add(text.length() > pLimits.maxChars ? text.substring(0, pLimits.maxChars) : text);
		switch (pKind)
		{
			case XML:
				StructuredProcessor.xml(pContent, c);
				break;
			case JSON:
				StructuredProcessor.json(StructuredProcessor.JSON.readTree(pContent), "", c, 0);
				break;
			default:
				StructuredProcessor.csv(c.pages.get(0), c);
		}
		return c;
	}

	private static void xml(final byte[] pContent, final LocalContent pOut) throws Exception
	{
		final DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
		f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
		f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		f.setFeature("http://xml.org/sax/features/external-general-entities", false);
		f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
		f.setXIncludeAware(false);
		f.setExpandEntityReferences(false);
		f.setNamespaceAware(true);
		final DocumentBuilder b = f.newDocumentBuilder();
		StructuredProcessor.element(b.parse(new ByteArrayInputStream(pContent)).getDocumentElement(), pOut, 0);
	}

	private static void element(final Element pElement, final LocalContent pOut, final int pDepth)
	{
		if (pDepth > 64 || pOut.pairs.size() > 5000)
		{
			return;
		}
		final String name = pElement.getLocalName() == null ? pElement.getTagName() : pElement.getLocalName();
		final NamedNodeMap attrs = pElement.getAttributes();
		for (int i = 0; i < attrs.getLength(); i++)
		{
			final Node a = attrs.item(i);
			if (!a.getNodeName().startsWith("xmlns"))
			{
				pOut.addPair(name + " " + (a.getLocalName() == null ? a.getNodeName() : a.getLocalName()), a.getNodeValue(), 1,
					LocalContent.Source.STRUCTURE);
			}
		}
		boolean hasChild = false;
		for (Node n = pElement.getFirstChild(); n != null; n = n.getNextSibling())
		{
			if (n instanceof Element)
			{
				hasChild = true;
				StructuredProcessor.element((Element) n, pOut, pDepth + 1);
			}
		}
		if (!hasChild)
		{
			pOut.addPair(name, pElement.getTextContent(), 1, LocalContent.Source.STRUCTURE);
		}
	}

	private static void json(final JsonNode pNode, final String pName, final LocalContent pOut, final int pDepth)
	{
		if (pDepth > 64 || pOut.pairs.size() > 5000)
		{
			return;
		}
		if (pNode.isObject())
		{
			for (final Iterator<Map.Entry<String, JsonNode>> it = pNode.fields(); it.hasNext();)
			{
				final Map.Entry<String, JsonNode> e = it.next();
				StructuredProcessor.json(e.getValue(), e.getKey(), pOut, pDepth + 1);
			}
		}
		else if (pNode.isArray())
		{
			// the first element only: a document describes one record (several records per document come later)
			if (pNode.size() > 0)
			{
				StructuredProcessor.json(pNode.get(0), pName, pOut, pDepth + 1);
			}
		}
		else if (!pNode.isNull())
		{
			pOut.addPair(pName, pNode.asText(), 1, LocalContent.Source.STRUCTURE);
		}
	}

	private static void csv(final String pText, final LocalContent pOut)
	{
		final String[] lines = pText.split("\\r?\\n");
		final List<List<String>> rows = new ArrayList<>();
		final char sep = lines.length > 0 && lines[0].chars().filter(ch -> ch == ';').count() > lines[0].chars().filter(ch -> ch == ',').count()
			? ';' : lines.length > 0 && lines[0].indexOf('\t') >= 0 ? '\t' : ',';
		for (int i = 0; i < lines.length && rows.size() < 5000; i++)
		{
			if (!lines[i].trim().isEmpty())
			{
				rows.add(StructuredProcessor.split(lines[i], sep));
			}
		}
		if (rows.size() >= 2)
		{
			final List<String> h = rows.get(0);
			final List<String> first = rows.get(1);
			for (int i = 0; i < h.size() && i < first.size(); i++)
			{
				pOut.addPair(h.get(i), first.get(i), 1, LocalContent.Source.STRUCTURE);
			}
		}
		else
		{
			OfficeProcessor.table(pOut, rows, 1);
		}
	}

	/** One CSV line, with "quoted, values" and doubled quotes. */
	static List<String> split(final String pLine, final char pSep)
	{
		final List<String> out = new ArrayList<>();
		final StringBuilder cur = new StringBuilder();
		boolean quoted = false;
		for (int i = 0; i < pLine.length(); i++)
		{
			final char ch = pLine.charAt(i);
			if (ch == '"')
			{
				if (quoted && i + 1 < pLine.length() && pLine.charAt(i + 1) == '"')
				{
					cur.append('"');
					i++;
				}
				else
				{
					quoted = !quoted;
				}
			}
			else if (ch == pSep && !quoted)
			{
				out.add(cur.toString().trim());
				cur.setLength(0);
			}
			else
			{
				cur.append(ch);
			}
		}
		out.add(cur.toString().trim());
		return out;
	}
}
