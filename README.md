# bom

Maps **classes to the dependencies that provide them** — and tells you whether a
duplicate class is a *real* runtime conflict or a *phantom* (build-time-only jar).

![bom pipeline](graph.png)

## Modules

| Module | Purpose |
|---|---|
| `scanner-core` | ASM scanner: jar/aar → class symbols (fqn, kind, hierarchy) |
| `resolver` | exports a Gradle project's resolved classpath, scans it, writes `bom-report.json` |
| `indexer` | scans one project's dependency set into Postgres; ownership queries; web UI |

## How it works

1. **Export** the target's resolved classpath (`BOM|g|a|v|classifier|ext|path` lines;
   `BOMRT|…` marks artifacts known to ship at runtime).
2. **Scan** every jar with ASM — names/hierarchies only, no method bodies.
3. **Persist** `artifacts ← classes` into Postgres (`db/init.sql`), each artifact
   tagged `runtime` true/false.
4. **Classify**: a conflicting FQN is *real* only if ≥2 of its providers are
   runtime artifacts; otherwise it is a *phantom* (build/test-time noise).
5. **Query** via CLI (`--query <fqn>`) or the web UI (search, conflict badges,
   artifact list).

```bash
just db-up                                # postgres :5434 (docker compose)
just scan <project>                       # phase 1: classpath → report json
just index <project>                      # phase 2: scan jars → DB
just owners com.google.common.collect.ImmutableMap
just ui                                   # explorer → http://localhost:8090
```

## Key ideas

- **Conflict counts are meaningless without a runtime/build-time split.** A large
  share of "duplicate classes" on a resolved configuration classpath come from
  build-time-only artifacts (compilers, tooling jars, stale versions pulled by dev
  or test configurations) and never ship. Only providers present at runtime can
  collide in a running JVM.
- **Presence beats order** for modern loaders (e.g. Quarkus fast-jar has no linear
  classpath); plain `-cp`/manifest apps resolve first-on-classpath wins.
- **GAV is an address**: no local cache needed — any artifact can be fetched from
  Maven Central by deterministic URL, scanned, and checksum-verified against
  `gradle/verification-metadata.xml`.

## Scanning safely

**Gradle's classpath is computed *by* its build logic** — `build.gradle.kts` is a
program, so any faithful resolution (even `gradle dependencies`) executes
configuration-phase plugin/build-script code. Maven is the opposite: `pom.xml` is
data, safe to parse.

| Trust level | Gradle | Maven |
|---|---|---|
| own projects | current exporter (runs build config) | `dependency:build-classpath` (1 plugin, no lifecycle) |
| untrusted repos | run exporter in hardened container (below) | embed maven-resolver/Aether — zero project code runs |
| CI bulk, approximate | parse `gradle/dependency-locks/*.lockfile` (data-only; opt-in, may drift) | parse POMs directly |

Sandbox recipe (source read-only, no network, no host creds):

```bash
docker run --rm --network=none \
  -v "$PROJECT:/src-ro:ro" -v bom-scan-cache:/cache \
  -e GRADLE_USER_HOME=/cache/gradle \
  --memory=2g --cpus=2 --cap-drop=ALL --security-opt=no-new-privileges \
  scanner-image sh -c 'cp -r /src-ro /work && /opt/bom/bin/resolver --project /work'
```

Lockfile mode needs no jar paths: GAV → deterministic Maven Central URL → download →
scan. Per-config filenames give the runtime/build split for free.
