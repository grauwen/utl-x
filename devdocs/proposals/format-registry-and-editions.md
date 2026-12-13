# Formats, editions and PR #11 (xlsx)

**Written 2026-11-30**, while evaluating [PR #11](https://github.com/grauwen/utl-x/pull/11)
(xlsx). Records what was measured rather than assumed; every figure here came from the built
jars or the source, and estimates are marked as such.

**Status:** direction agreed — build the registry seam, do not fork the language. Phases 1 and 2
are unstarted. Sibling reading:
`devdocs/proposals/xlsx-import-known-and-inferred-structure.md` (form-class, GraalVM warning)
and `devdocs/proposals/utlx-language-versioning-validation.md` §2.1 (build profiles, and the
2026-10-12 reversal).

---

## Context

PR #11 (Eikel1980) adds `.xlsx` as a Tier 1 input and output format: 49 files, +2621/−233,
Apache POI based, with CLI, engine, .NET client, examples, Docker harness and native-image
config. Rebased onto `c09dfdc7` (current `development`, including the B74 parser fix), CLA
signed, `mergeable: true`.

The question it raised is bigger than xlsx: **adding formats is good for reach and bad for
weight.** UTLX Guard will bring many more. Open-M spawns the engine and pays for every format
it never uses. Is the answer a second edition — "UTLX+" — or something else?

**Decision taken: build a format registry seam.** Not a language variant. The seam makes
"UTLX+" a bundling choice rather than a fork, and it is the thing that makes Guard's formats
cheap to add.

---

## What we established

### Adding a format barely touches core

`modules/core` depends on **no format module** and would gain **no dependency**. The edits are
mechanical, ~6 sites in 2 files:

| file | what |
|---|---|
| `core/ast/ast_nodes.kt:82-91` | the `FormatType` enum (note: `CUSTOM` already exists and is never produced) |
| `core/lexer/token_types.kt:35-48, 134-135, 177-188` | `TokenType` member, keyword map, "usable as identifier" list |
| `core/parser/parser_impl.kt:584-598` | `parseFormatSpec()` match chain + the `else ->` error string |
| `core/parser/parser_impl.kt:335-337, 454-470` | two more token-type lists (header-name parsing, `isFollowedByFormat`) |
| `core/parser/parser_impl.kt:149-152` | the Tier-2 set — **untouched** for a Tier 1 data format |

So "it makes the core bigger" is not the real objection. The weight lands in the *artifacts*.

### The real cost is 10+ hardcoded dispatch sites, and there is no seam

`FormatType` never leaves `modules/core`. The bridge is stringification
(`TransformationService.kt:181`, `:213`), after which every decision is a
`when (format.lowercase())` behind **unconditional imports** of every format class
(`TransformationService.kt:16-39`, 24 imports).

| site | what's there |
|---|---|
| `cli/service/TransformationService.kt` | `parseInput:331`, `parseInputBytes:467`, `serializeOutput:585`, `serializeOutputToBytes:707` |
| `cli/service/UDMService.kt` | `SUPPORTED_FORMATS:54`, `:292`, `:368` |
| `cli/commands/TransformCommand.kt` | `detectFormat:766` (extension allow-list), help text `:1225` |
| `cli/commands/ReplCommand.kt` | `:221` |
| `daemon/rest/RestApiServer.kt` | `:1023`, `:1114` |
| `engine/transport/HttpTransport.kt` | `:112-121` format → Content-Type |
| `engine/admin/AdminEndpoint.kt` | `:1427-1432` data → schema format |

**Consequence:** removing a format from the build is a **compile error**, not a degraded
feature. Nothing can express "this distribution lacks xlsx". That absence is the seam.

**Complication:** `stdlib/build.gradle.kts:17-25` depends on **9 of the 11 formats** (corrected
2026-12-04: lines 17-25 are nine entries — all 5 Tier-1 plus avro, xsd, jsch, protobuf; `tsch`
and `osch` are absent because stdlib has no Table Schema or EDMX functions to call), so formats
are not a leaf layer. This is the part that makes the seam real work rather than an afternoon.

### No variant machinery exists; the project already decided against two binaries

Repo-wide, there is no `registerFeature`, no capabilities, no flavours, no `shadowJar`, no
optional dependencies, no conditional `include()`. `formats:plugin` is **commented out** in
`settings.gradle.kts:54`, and "Plugin API for custom formats"
(`devdocs/architecture/decisions/project-directory-structure.md:275`) is documentation only.
No `META-INF/services` anywhere. Format parsers do not even share an interface.

Two recorded decisions bear directly on this, and they point in opposite directions:

- `devdocs/proposals/utlx-language-versioning-validation.md:230-237` — *"the levers that move
  megabytes are **optional format modules**… Compose the feature set — formats × {validate} ×
  {ai} — at build time."*
- same doc `:171-177`, **revision 2026-10-12** — reversed a two-binary plan for `validate.*`,
  citing *"one native image / one reflect-config"*. A stripped build was kept "in reserve".

Read together: the project rejected a second *binary* on GraalVM grounds, while naming
**formats** as the remaining size lever. A registry satisfies both — one image per edition,
composed from one source, with no per-edition code.

### GraalVM: the seam is fine; POI is the risk, and it is already partly answered

- **Registry under native-image: works, but build-time only.** GraalVM's `ServiceLoaderFeature`
  resolves services during the build, and `cli/.../native-image/resource-config.json:11`
  already preserves `META-INF/services/.*`. Native is closed-world: you **cannot** add a format
  to a built binary by dropping a jar. The seam buys per-edition bundling and a clean runtime
  error — not runtime plug-ins. Do not market it as plug-ins.
- **Today's native config is monolithic**: one `graalvmNative` block (`cli` only,
  `modules/cli/build.gradle.kts:119-146`), one shared `reflect-config.json`, and **no format
  contributes any config**. Flags include `--no-fallback`, `--strict-image-heap`,
  `-R:MaxHeapSize=256m`.
- **PR #11 does it the right way**: per-artifact config at
  `formats/xlsx/src/main/resources/META-INF/native-image/com.glomidco.utlx/formats-xlsx/`
  (`jni-config.json` for AWT fonts/insets, `resource-config.json` for POI/XMLBeans `.xsb`).
  This is the pattern the repo should adopt generally.
- **Evidence it compiles**: the contributor reports the native CLI passing the XLSX fixtures and
  all 115 format conformance cases — but on a **pre-merge** revision.
- **Open risks**: that native run was not repeated after the merge, and `-R:MaxHeapSize=256m`
  against POI DOM-parsing 10,000 rows was only exercised on the JVM. Precedent for native-only
  silent failure: `docs/bugs-fixed/B17-*` (stripped resource bundle) and `B33-*` (missing locale
  data → wrong numbers, caught only by the full conformance suite on the native binary).

### Weight: the honest numbers

Measured from the built jars (compressed = what ships):

```
cli-1.4.4.jar    36.3 MB      utlxe-1.4.4.jar  63.1 MB      utlxd-1.4.4.jar  46.7 MB
ICU4J (com/ibm)  12.9 MB compressed / 30.7 MB uncompressed — in EVERY artifact
```

ICU4J is the **largest single dependency in the tree**.

> **Corrected 2026-12-04.** This paragraph previously attributed ICU4J to
> `stdlib/build.gradle.kts:41` (`org.apache.santuario:xmlsec:3.0.3`). That was wrong. xmlsec-3.0.3
> contains **zero** references to `com.ibm.icu`, and no UTL-X source does either. ICU4J arrives
> from **`org.antlr:antlr4:4.13.1`** via `modules/core`: Gradle's `antlr` plugin puts the
> *generator tool* on the runtime classpath, and the tool uses ICU for Unicode property escapes.
> Together with ST4, treelayout and the tool itself that is **14.43 MB compressed — 24% of the
> engine jar — none of it reachable at runtime**. `antlr4-runtime`, the part the generated UDM
> parser needs, is 0.27 MB and references ICU nowhere. The fix is one exclusion in
> `modules/core/build.gradle.kts`, not a packaging decision. Santuario itself is 0.73 MB.

**8 of 11 formats pull zero third-party code.** Only yaml (snakeyaml), avro and protobuf have
dependencies, and protobuf is free at the engine because stdio-proto already ships it. POI is
estimated at **~8–12 MB compressed — not measured**; measure it before quoting.

So the size argument against xlsx is weaker than it first appears: POI is the same order as,
and probably smaller than, a dependency already accepted and documented as free.

**There is no size or dependency budget** for Open-M or utlxe anywhere in the repo. The only
accounting is `utlxe-open-m-integration-plan.md:736-742` (stdio-proto +2 MB, grpc +15 MB).
utlxe is long-running, so startup is explicitly not on its hot path — unlike the CLI
(`<10 ms` native).

### TSCH cannot describe a spreadsheet, and the project already knows the answer

`formats/tsch` implements Frictionless **Table Schema**: ordered fields, 15 types, formats,
constraints, primary/foreign keys. Good for the **column contract**.

It has **no** `dialect`, `header` or `sheet` concept — zero matches in the module. The physical
half (worksheet name, which row holds headers, leading blanks, merged headers, column letters,
trailing totals) is out of scope by design.

`devdocs/proposals/xlsx-import-known-and-inferred-structure.md:216-228` (written 2026-11-29)
already reaches this and names the artifact: a **form-class** — "an external definition of a
non-self-describing record, the same concept already used for bit-level binary formats." That
proposal also carries the GraalVM warning quoted above.

**So: TSCH for columns + a form-class for layout.** Not an extension of tsch.

### Azure plans are resource tiers, not feature tiers

Starter/Professional differ only in CPU, memory and `jvmHeapMb`, and
`deploy/azure-marketplace/build-zips.sh:296-327` **enforces** that — it normalises only
`cpuCores`, `memoryGi`, `maxReplicas` and then requires the two `mainTemplate.json` files to be
byte-identical, failing the build on any other difference. There is no mechanism today by which
a plan could select a format set.

---

## Plan

### Phase 1 — isolate the Windows bug from PR #11 (do first, independent)

The contributor found a real defect the PR **reports but does not fix**. It makes
`:modules:engine:test` fail for every Windows contributor.

`modules/engine/src/test/kotlin/.../strategy/ConformanceStrategyParityTest.kt`:

```
:287  val rel = file.relativeTo(root).path          // java.io.File.path = platform separator
:215  "datacontract/02_servers_wildcard.yaml" to …  // key uses forward slashes
:77   KNOWN_DIVERGENCES[fx.path]                    // misses on Windows → test fails
```

Fix: `file.relativeTo(root).invariantSeparatorsPath`. File as **EB** (component is
`modules/engine`), credit the reporter, and add a guard asserting every `KNOWN_DIVERGENCES` key
matches a discovered fixture path — a key that matches nothing should fail loudly rather than
silently never apply.

### Phase 2 — the format registry seam

> **The executable plan for this phase is**
> [`devdocs/plans/format-registry-seam-plan.md`](../plans/format-registry-seam-plan.md)
> (2026-12-04) — the contract, the step order, the gates, and five facts measured since
> this document was written (notably: ten files import a format class, `modules/engine`
> imports none, and the cross-format dependencies are test-only).

**Goal:** adding a format touches no existing dispatch site; omitting one is a runtime message.

1. **Define the contract** in `modules/core` (core gains an interface, still no format
   dependency): a `FormatCodec` with `name`, parse (String and ByteArray), serialize (String
   and ByteArray), plus capability flags — at minimum `isBinary`, since xlsx is binary in both
   directions and the String paths currently fall back to `toByteArray(UTF_8)`
   (`TransformationService.kt:737`).
2. **Make each `formats/*` module provide one**, registered via `META-INF/services`. Keep the
   existing classes; the codec is a thin adapter, so this is additive and reviewable per format.
3. **Replace the dispatch sites** listed above with registry lookups, erroring as
   `format '<name>' is not available in this build`. Do `TransformationService.kt`'s four first
   — the others route through it or are cosmetic (help text, allow-lists).
4. **Untangle `stdlib`'s dependency on 10 formats** — the hard part. Establish what stdlib
   actually needs (likely `SerializationFunctions`, `SchemaSerializationFunctions`,
   `XMLCanonicalizationFunctions`) and whether those can go through the registry too.
5. **Per-artifact native-image config**, following PR #11's pattern, so each format carries its
   own reflection/resource config instead of the single shared `reflect-config.json`.
6. **Then** editions are a Gradle concern only: which `formats/*` a distribution depends on.
   No per-edition code, one native image per edition, language unchanged.

> **Vocabulary and layout, settled 2026-12-13** (details in the plan): three orthogonal axes, each
> with its own word — `kind` (`DATA`/`SCHEMA`, i.e. Tier 1/Tier 2, and the *only* thing "tier" may
> mean), `spec` (`STANDARD`/`EXTENSION`, whether the language guarantees the format), and *edition*
> (which build ships it — a Gradle dependency list, never a property of a codec). Formats stay in
> one `formats/` directory; editions become `dist/*` modules that hold a dependency list and
> nothing else. **Anchor the jar globs first** (`cli-[0-9]*.jar`, `utlxe-[0-9]*.jar`, six wrapper
> scripts): the current unanchored `utlxe-*.jar` would match `utlxe-plus-*.jar` and the wrapper
> would pick by mtime.

### Runtime drop-ins: viable for utlxd and utlxe, not for the native CLI

An earlier draft of this document ruled out runtime drop-in formats outright "because
native-image is closed-world". **That was too broad.** Only one artifact is native-compiled:

| artifact | built as | format set resolved |
|---|---|---|
| `utlx` (CLI) | **GraalVM native** — `modules/cli/build.gradle.kts:119-146`, the only `graalvmNative` block | **build time only.** Closed world; a jar dropped beside the binary can never be seen. |
| `utlxd` (daemon) | JVM | **runtime is possible.** Long-running, design-time, serves the IDE — drop in a codec and the IDE offers the format without a rebuild. |
| `utlxe` (engine) | JVM | runtime possible; build-time (container image) is the natural fit for production. |

So the same `FormatCodec` + `META-INF/services` design serves both modes without branching:
`ServiceLoader` is resolved by GraalVM during the native build, and by the JVM from the
classpath at startup. Adding a `URLClassLoader` over a plugins directory gives `utlxd` genuine
drop-ins on top of that — a strictly additive step, worth doing *after* the seam exists.

This is the better shape, and it maps onto how the three artifacts are actually used: the native
CLI wants lean and fast with a fixed set; the daemon wants breadth at design time; the engine
wants whatever the deployment chose. It also matters for **Guard**, whose formats will arrive
through the JVM artifacts.

Three conditions on it, none blocking:

1. **Refuse runtime loading in locked mode.** The engine already has
   **EF09 Production Locked Mode** (`engine/UtlxEngine.kt:34` `isLocked`, enforced across
   `admin/AdminEndpoint.kt`). Loading third-party code into a locked production engine must be
   refused by the same switch — the precedent and the mechanism both exist.
2. **Declare an ABI version on the codec interface.** A codec compiled against a different
   `modules:core` must be rejected with a clear message rather than failing at first use.
3. **Expect the asymmetry to become user-visible.** A script that works in the IDE may fail on
   the native CLI. That is the portability cost, and it is why the error must name both the
   format and the distribution: `format 'xlsx' is not available in this build`.

**Still explicitly out of scope:** any language-level variant. `%utlx` versioning stays one
axis, and the grammar does not differ between editions — only which codecs are present.

### Phase 3 — PR #11 disposition

Review the xlsx work **after 1.4.5 ships** (uat→main is waiting until Friday; 49 files and
~2,600 lines should not land in a branch mid-promotion). When reviewing, the one change worth
requesting is in the engine strategy layer: `strategy/ExecutionStrategy.kt` now imports
`formats.xlsx.XlsxSerializer` directly, special-cases `FormatType.XLSX` in `namedInputData`,
and adds an xlsx-named `acceptsWorkbookBytes`. That is the part that does not scale to more
formats, and it is exactly what the Phase 2 capability flag replaces.

Also note for the reviewer:
- `docs/bugs-fixed/xlsx-docker-internal-gateway-port.md` is a note about the contributor's own
  Docker harness, not a product defect, and carries no `B`/`EB`/`CB` prefix — it does not belong
  in the product bug record.
- `modules/cli` gains `runtimeOnly("org.apache.logging.log4j:log4j-to-slf4j:2.26.1")` because
  POI logs through log4j.
- `modules/engine` already depended on `modules/cli` ("For TransformationService") — the PR does
  not introduce that coupling.
- Nothing automated validated this PR: the JVM workflows are `workflow_dispatch`, so the only
  check is the CLA. Run the full suite **and the native binary** per B17/B33.

### Phase 4 — side findings, each its own item

1. **F11's documentation is false.** `docs/features/F11-advanced-security-functions.md:150`
   claims *"The F11 functions (RSA, JWS, XMLDSig) add zero JAR size — all JDK built-in"* and
   `:190` *"no external dependencies, no JAR size increase"*. But
   `stdlib/.../crypto/XMLDSigFunctions.kt` calls Santuario on nine lines
   (`org.apache.xml.security.Init.init()`, `signature.XMLSignature(...)`,
   `transforms.Transforms(...)`), and that dependency pulls ICU4J — 12.9 MB compressed in every
   artifact. Correct the document.
2. **ICU4J as the first real test of build-time composition.** Largest payload, narrowest
   feature. Once the seam exists, C14N/XMLDSig is the obvious candidate for an optional module —
   a bigger win than anything in the format discussion. Decide separately; it is load-bearing
   for XML signing.
3. **`docs/community/roadmap.md`** still presents `0.1.0-SNAPSHOT (Alpha)` as current and plans
   `v0.2.0` for Q2 2026. Linked from `docs/README.md:89`. Needs rewriting or dropping — content
   decision, not a code one.
4. **GitHub issues #8 and #4** are open with questions to the reporters (numeric-vs-string
   barcodes; Maven publishing blockers). #9, #6, #7, #10 were closed 2026-11-30.

---

## Verification

**Phase 1:** `./gradlew :modules:engine:test --tests "*ConformanceStrategyParityTest*"` on
macOS/Linux must stay green; the fix is proven by a unit test that feeds a backslash path and
asserts the key still resolves. Ideally ask the reporter to confirm on Windows.

**Phase 2**, in order — each must pass before the next:
1. `./gradlew build` — 4923 tests, 0 failures (current baseline)
2. `cd conformance-suite && python3 utlx/runners/cli-runner/simple-runner.py` — 593/593
3. `./gradlew :modules:engine:test` — 1072 tests including 425 parity fixtures; watch the
   "genuinely COMPILED" floor (384) for silent narrowing
4. `./gradlew :modules:cli:nativeCompile`, then run the **full conformance suite against the
   native binary** — B33 was invisible on the JVM
5. `python3 scripts/check-no-pinned-versions.py` and `python3 scripts/check-docs-boundary.py`
   (baseline 25)
6. **The seam's own proof:** build the CLI with one format module removed from
   `settings.gradle.kts` and confirm it *compiles* and gives
   `format 'x' is not available in this build` at runtime. If that fails to compile, the seam
   is not finished.

**Phase 3:** the above, plus a 10,000-row workbook round trip on **both** the JVM and the native
binary, the latter under `-R:MaxHeapSize=256m`.
