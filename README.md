# bom

Maps **classes to the dependencies that provide them**.

Two questions, two tools:

1. *"Which dependency provides class X in my project?"* → `resolver` (phase 1, works today)
2. *"Which artifacts on Maven Central could provide class X?"* → global Symbol Ownership index (phase 2, see Roadmap)

## Modules

| Module         | Purpose                                                              |
|----------------|----------------------------------------------------------------------|
| `scanner-core` | Bytecode scanning lib: jar/aar → symbols + type references (ASM)     |
| `resolver`     | CLI: resolves a project's classpath, scans it, produces the mapping  |
| `indexer`      | Phase 2 POC: indexes one project's dependency set into Postgres      |

## Quickstart

```bash
just db-up          # optional: Postgres on localhost:5434 (docker compose)
just scan ../time-tracker-backend
```

The resolver:

1. Injects a Gradle init script into the target project and exports its fully
   resolved classpath (`<project>/build/bom-classpath.txt`)
2. Scans every jar with ASM — no method bodies, just names/hierarchies/descriptors
3. Scans the target project's own compiled classes (`**/build/classes/*/main/**`)
4. Classifies every referenced type:
   - `resolved` → owning GAV(s)
   - `jdk` → provided by the JDK
   - `unresolved` → not on the classpath (generated code, reflection, shading)
5. Writes `<project>/build/bom-report.json` + prints a summary

### Output example

```
=== bom summary ===
jars: 142 | user classes: 87
refs: 3210 resolved | 890 jdk | 12 unresolved
conflicting classes (same fqn in multiple artifacts): 34

conflicts (first 10):
  com.google.common.collect.ImmutableMap -> com.google.guava:guava:33.4.8-jre, org.example:shaded-copy:1.0
```

### Flags

```bash
./gradlew :resolver:run --args="--project <dir> [options]"

--classpath-file <f>    skip gradle, use a pre-exported BOM|... dump
--export-only           only write build/bom-classpath.txt
--out <file.json>       report path (default <project>/build/bom-report.json)
--db                    persist jars + classes into Postgres (schema: db/init.sql)
--db-url/--db-user/--db-password   override env BOM_DB_URL / BOM_DB_USER / BOM_DB_PASSWORD
```

## Database

```bash
just db-up      # postgres:17-alpine, port 5434, schema auto-applied
just db-reset   # drop volume + recreate
```

Schema (`db/init.sql`): `artifacts(g,a,v,classifier)` ← `classes(fqn, package, kind, ...)`,
indexed by `fqn` for fast "who owns this class" lookups. The indexer (below) feeds the
same schema.

## Indexer (phase 2 POC)

Builds the symbol-ownership index for **one project's dependency set** instead of all of
Maven Central. Input is the resolver's classpath dump or report; artifacts already in the
local Gradle cache are reused as-is, everything else is downloaded from Maven Central into
a local mirror cache before scanning. Results land in the same Postgres schema.

```bash
just index ../time-tracker-backend          # index + persist
just owners com.google.common.collect.ImmutableMap
```

```
=== bom indexer ===
input lines: 10411 | unique artifacts: 775 | skipped (non-jar ext): 4

--- summary ---
resolved: reused-from-disk=775 downloaded=0 failed=0
scanned: 775 jars | 218160 classes persisted
```

Useful flags beyond the resolver-style `--db*` ones:

```bash
--repo-url <url>     Maven repository base (default https://repo1.maven.org/maven2)
--cache-dir <dir>    local mirror cache (default build/indexer-cache)
--limit <n>          only index the first n unique artifacts (smoke tests)
--no-local           ignore gradle-cache files; fetch everything over HTTP
--dry-run            resolve sources only (copy/download), no scan/persist
--query <fqn>        print indexed owners of a class FQN and exit
```

### Web UI

Browse what got indexed: class search with owner GAVs, conflict highlighting,
artifact list by class count. Zero dependencies (JDK HttpServer + one HTML page).

```bash
just ui          # → http://localhost:8090
```

Endpoints: `/` (explorer), `/api/search?q=`, `/api/stats`, `/api/artifacts`.

## Development

```bash
just test    # ./gradlew test
```

## Limitations (phase 1)

- Gradle projects only (Maven support = swap the exporter)
- References come from signatures/descriptors/annotations — types used *only*
  inside method bodies are not collected
- User classes are read from compiled output; run a build first

## Roadmap

- [x] Phase 2 (POC): `indexer` — indexes a project's resolved dependency set
      (local cache reuse + Maven Central downloads) into the `classes` table;
      ownership query via `--query` / `just owners`. Full Central-wide crawl still open.
- [ ] Query API over the global index (`GET /v1/classes/{fqn}/owners`)
- [ ] Maven + Bazel exporters
- [ ] Method-level symbol granularity
