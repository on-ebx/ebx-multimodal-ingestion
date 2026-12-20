#!/usr/bin/env bash
# Puts the document-reading libraries (Apache PDFBox 3.0.5, Apache POI 5.4.0 and their Apache
# Commons dependencies; all Apache License 2.0) into src/main/webapp/WEB-INF/lib, for reading files without AI.
# Why these versions: ON EBX 6.3 ships exactly these jars in its own add-ons (Digital Asset Manager: PDFBox, POI, Commons;
# AI Assistant: Commons Codec), so the module adds nothing the product does not already run.
# Where they come from, in this order: DOCUMENT_JAR_DIR (a folder holding the jars under these names), then the FastTrack
# server next to this module (ebx-addon-dama and ebx-assistant), then Maven Central. A jar whose SHA-256 is not the pinned
# one (tools/document-jars.sha256) is refused.
set -euo pipefail
repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
pins="$repo_dir/tools/document-jars.sha256"
lib="$repo_dir/src/main/webapp/WEB-INF/lib"
webapps="$repo_dir/../ebx-ps-fasttrack-server/webapps"
mkdir -p "$lib"
sha() { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }
# Maven coordinates, for the download fallback
maven() {
	case "$1" in
		pdfbox-3.0.5.jar) echo org/apache/pdfbox/pdfbox/3.0.5 ;;
		pdfbox-io-3.0.5.jar) echo org/apache/pdfbox/pdfbox-io/3.0.5 ;;
		fontbox-3.0.5.jar) echo org/apache/pdfbox/fontbox/3.0.5 ;;
		poi-5.4.0.jar) echo org/apache/poi/poi/5.4.0 ;;
		poi-ooxml-5.4.0.jar) echo org/apache/poi/poi-ooxml/5.4.0 ;;
		poi-ooxml-lite-5.4.0.jar) echo org/apache/poi/poi-ooxml-lite/5.4.0 ;;
		xmlbeans-5.3.0.jar) echo org/apache/xmlbeans/xmlbeans/5.3.0 ;;
		commons-io-2.18.0.jar) echo commons-io/commons-io/2.18.0 ;;
		commons-compress-1.26.1.jar) echo org/apache/commons/commons-compress/1.26.1 ;;
		commons-collections4-4.4.jar) echo org/apache/commons/commons-collections4/4.4 ;;
		commons-math3-3.6.1.jar) echo org/apache/commons/commons-math3/3.6.1 ;;
		commons-logging-1.3.5.jar) echo commons-logging/commons-logging/1.3.5 ;;
		commons-codec-1.19.0.jar) echo commons-codec/commons-codec/1.19.0 ;;
		log4j-api-2.25.5.jar) echo org/apache/logging/log4j/log4j-api/2.25.5 ;;
		SparseBitSet-1.3.jar) echo com/zaxxer/SparseBitSet/1.3 ;;
		curvesapi-1.08.jar) echo com/github/virtuald/curvesapi/1.08 ;;
	esac
}
# where the FastTrack server keeps each jar (some without version in their name)
local_copy() {
	local name="$1"
	if [[ -n "${DOCUMENT_JAR_DIR:-}" && -f "$DOCUMENT_JAR_DIR/$name" ]]; then echo "$DOCUMENT_JAR_DIR/$name"; return; fi
	case "$name" in
		commons-codec-1.19.0.jar) echo "$webapps/ebx-assistant/WEB-INF/lib/commons-codec.jar" ;;
		*) echo "$webapps/ebx-addon-dama/WEB-INF/lib/$name" ;;
	esac
}
while read -r expected name; do
	[[ -z "$name" ]] && continue
	target="$lib/$name"
	if [[ ! -f "$target" ]]; then
		src="$(local_copy "$name")"
		if [[ -f "$src" ]]; then
			cp "$src" "$target"
		else
			path="$(maven "$name")"
			echo "downloading $name from Maven Central"
			curl -sfL -o "$target" "https://repo1.maven.org/maven2/$path/$name" \
				|| { echo "MMI-JARS-1: $name not found and Maven Central cannot be reached: set DOCUMENT_JAR_DIR to a folder that holds it" >&2; rm -f "$target"; exit 2; }
		fi
	fi
	got="$(sha "$target")"
	if [[ "$got" != "$expected" ]]; then
		echo "MMI-JARS-2: $name has SHA-256 $got, expected $expected: refused" >&2
		rm -f "$target"
		exit 3
	fi
done < "$pins"
echo "document libraries in place ($(wc -l < "$pins" | tr -d ' ') jars)"
