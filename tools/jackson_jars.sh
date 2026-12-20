#!/usr/bin/env bash
# Puts the three pinned Jackson 2.18.12 jars (FasterXML, Apache License 2.0) into ebx-multimodal-ingestion/src/main/webapp/WEB-INF/lib.
# Why: a standard ON EBX 6.3 server has no Jackson in its lib folder (ebx.jar carries a relocated copy only), and the module uses Jackson,
# so the war carries its own copy; Tomcat loads WEB-INF/lib first, so a server that has an older Jackson does not change what the module runs.
# Same version and same SHA-256 pins as the other on-ebx accelerators (tools/embedded-jars.sha256, copied from ebx-ai-functions).
# Where the jars come from, in this order: JACKSON_JAR_DIR, the on-ebx jar store (~/.local/share/on-ebx-jars/maven), then Maven Central.
# A jar whose SHA-256 is not the pinned one is refused.
set -euo pipefail
repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
pins="$repo_dir/tools/embedded-jars.sha256"
lib="$repo_dir/src/main/webapp/WEB-INF/lib"
store="${JACKSON_JAR_DIR:-$HOME/.local/share/on-ebx-jars/maven}"
# in a FastTrack workspace, ebx-connectors already carries the same pinned jars
if [[ -z "${JACKSON_JAR_DIR:-}" && -f "$repo_dir/../ebx-connectors/runtime-libs/jackson-core-2.18.12.jar" ]]; then store="$repo_dir/../ebx-connectors/runtime-libs"; fi
mkdir -p "$lib"
sha() { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }
while read -r expected name; do
	[[ -z "$name" ]] && continue
	target="$lib/$name"
	if [[ ! -f "$target" ]]; then
		if [[ -f "$store/$name" ]]; then
			cp "$store/$name" "$target"
		else
			artifact="${name%-2.18.12.jar}"
			echo "downloading $name from Maven Central"
			curl -sfL -o "$target" "https://repo1.maven.org/maven2/com/fasterxml/jackson/core/$artifact/2.18.12/$name" \
				|| { echo "DID-JARS-1: $name not found in $store and Maven Central cannot be reached: set JACKSON_JAR_DIR to a folder that holds it" >&2; rm -f "$target"; exit 2; }
		fi
	fi
	got="$(sha "$target")"
	if [[ "$got" != "$expected" ]]; then
		echo "DID-JARS-2: $name has SHA-256 $got, not the pinned $expected: refused" >&2
		rm -f "$target"
		exit 3
	fi
	echo "ok $name"
done < "$pins"
