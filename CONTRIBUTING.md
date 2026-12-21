# Contributing

## How changes reach main

- Work on a branch of your own (`feature/<short-name>` or `fix/<short-name>`), never on `main`.
- Open a pull request to `main` and fill in its checklist. The maintainer (`.github/CODEOWNERS`) reviews and approves every pull request; a push after the approval asks for a new one. `main` refuses direct pushes, force pushes and deletion for everyone else (`tools/protect-main.sh` sets this up).
- One subject per pull request; squash-merge.
- Never commit a document that is not synthetic, a key, a password or an EBX license.

## Build and test

```bash
EBX_LIB_DIR=<folder with ebx.jar> ./build.sh   # compiles, runs the offline tests (including the layout check), builds the war
java -cp "src/main/webapp/WEB-INF/lib/*" tools/DepsCheck.java   # bundled jars and their OSV advisories (needs network; --offline for the list only)
```

To score reading without AI on the samples, after a build:

```bash
L=src/main/webapp/WEB-INF/lib
javac --release 17 -encoding UTF-8 -proc:none -cp "target/classes:$L/*" -d target/test-classes $(find src/test/java -name '*.java')
cp src/test/resources/local-fields.json target/test-classes/
java -cp "target/test-classes:target/classes:$L/*" com.on.ebx.multimodalingestion.LocalCheck samples samples/batch2
```

A change to the field matcher should not lower that score. Put the before and after scores in the pull request.

## Coding standards

The module follows the conventions of the other on-ebx accelerators (ebx-connectors, ebx-data-catalog):

- **Java 17**, the only language of the module and its tools; EBX Script where a step belongs in EBX. No Python.
- **No new runtime dependency** without a reason in the pull request, an entry in `THIRD-PARTY-NOTICES.md`, a SHA-256 pin, and a clean `DepsCheck`. Prefer the JDK and the libraries already bundled.
- **Style:**
  - tabs;
  - braces on their own line;
  - `final` parameters with a `p` prefix (`pDocument`);
  - fields read through `this.`;
  - static calls through the class name.
- **Small classes with one job.** A new kind of file is one more `Processor` in `local/`. A new page is one more user service.
- **Public ON EBX API only.** No internal class, no reflection. Where the public API cannot do something (dataset permission rules, for example), the module says what an administrator should do, as `AccessCheck` does.
- **Every user-facing text** is plain and short, says what happened and what to do next, and is HTML-escaped on output.
- **Every action checks the role on the server**, not only by hiding a button.

## Security rules

Read `SECURITY.md`. In short:
- treat every file as hostile, with limits on time, size, pages and parallel readings;
- no XML parser without the secure features;
- no shell; programs are started with an argument list;
- no secret in code, settings or logs;
- no document content in logs;
- nothing written to a target before a steward's approval.

## Data

Samples and tests use **synthetic documents only**, with invented names, and every sample says so. Never add customer documents, real people's data, or keys.

## Changes outside the module

The module writes only inside its own dataspace and folder. Anything a contributor does to a shared server (start options, connections in ebx-connectors, rows in Layout Designer tables) is described in the pull request, with before, after and how to undo it.

## Pull requests

Each pull request should have:
- one subject;
- tests for what changed (`OfflineTests`, `LocalTests`);
- a green `./build.sh`;
- a `CHANGELOG.md` line;
- screenshots for any page change.
