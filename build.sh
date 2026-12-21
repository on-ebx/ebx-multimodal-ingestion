#!/usr/bin/env bash
# Compiles ebx-multimodal-ingestion, runs its offline tests, and builds dist/ebx-multimodal-ingestion.war (classes, resources, web content, and the
# Jackson jars of src/main/webapp/WEB-INF/lib, filled by tools/jackson_jars.sh).
# EBX_LIB_DIR (required): the folder of an ON EBX 6.3 (or later) installation that holds ebx.jar.
# Tomcat's servlet API is taken from there or from TOMCAT_LIB_DIR.
# Building changes nothing on the server: deploying is copying the war into webapps (see README.md).
set -euo pipefail
cd "$(dirname "$0")"
[[ -n "${EBX_LIB_DIR:-}" && -d "$EBX_LIB_DIR" ]] || { echo "set EBX_LIB_DIR to the folder of your ON EBX installation that holds ebx.jar" >&2; exit 2; }
lib="src/main/webapp/WEB-INF/lib"
[[ -f "$lib/jackson-databind-2.18.12.jar" ]] || tools/jackson_jars.sh
[[ -f "$lib/pdfbox-3.0.5.jar" && -f "$lib/poi-5.4.0.jar" ]] || tools/document_jars.sh
cp_entries="$lib/*:$EBX_LIB_DIR/*"
if [[ -n "${TOMCAT_LIB_DIR:-}" ]]; then cp_entries="$cp_entries:$TOMCAT_LIB_DIR/*"; fi
rm -rf target && mkdir -p target/classes target/test-classes target/war dist
javac --release 17 -encoding UTF-8 -nowarn -proc:none -cp "$cp_entries" -d target/classes $(find src/main/java -name '*.java')
cp -R src/main/resources/. target/classes/
# a fingerprint of the page script and stylesheet, added to their addresses so a browser never keeps an old copy after an upgrade
assets="src/main/webapp/www/common/jscripts/multimodal-ingestion.js src/main/webapp/www/common/stylesheets/multimodal-ingestion.css"
if command -v sha256sum >/dev/null; then fp=$(cat $assets | sha256sum | cut -c1-12); else fp=$(cat $assets | shasum -a 256 | cut -c1-12); fi
printf 'assets=%s\n' "$fp" > target/classes/com/on/ebx/multimodalingestion/assets.properties
# offline tests: plain Java, Jackson only
javac --release 17 -encoding UTF-8 -nowarn -proc:none -cp "target/classes:$lib/*" -d target/test-classes $(find src/test/java -name '*.java')
java -cp "target/test-classes:target/classes:$lib/*" com.on.ebx.multimodalingestion.OfflineTests
cp -R src/main/webapp/. target/war/
mkdir -p target/war/WEB-INF/classes && cp -R target/classes/. target/war/WEB-INF/classes/
rm -f dist/ebx-multimodal-ingestion.war
(cd target/war && jar --create --file ../../dist/ebx-multimodal-ingestion.war .)
echo "built dist/ebx-multimodal-ingestion.war"
