# Plan: a book on adding formats (and functions)

**Written 2026-12-04.** Proposal and outline for a new title in the series:
*UTL-X — Adding Formats and Functions*, directory `books/extending/`.

Companion to [`format-registry-seam-plan.md`](format-registry-seam-plan.md), which is the
engineering half. **This book is downstream of that work**, and the first section explains
exactly how far downstream — because half the book can be written today and half cannot.

---

## Yes, with one condition stated up front

The book is worth writing, and the hardest part of it is already answered by the two surveys
done for the seam. But **a book cannot document a seam that does not exist.** Today:

- There is **no format seam**. Removing `formats:csv` from the build is a *compile error*, not a
  degraded feature; there is no `FormatCodec`, no `META-INF/services`, no registry.
- There are **eleven hardcoded dispatch sites** (`TransformationService` ×4, `UDMService` ×2,
  `RestApiServer` ×2, `TransformCommand`, `ReplCommand`, and `SerializationFunctions.kt:563/610`
  inside stdlib).
- **Nothing is published to Maven.** A reader outside this repository cannot compile against
  `modules:core` at all, which is the precondition for every "write your own format" instruction.

So the book splits in two, and the split is not cosmetic:

| | writable today | blocked on |
|---|---|---|
| **Part I — a format inside the repository** | **yes, fully accurate** | — |
| **Part II — a format outside the repository** | no | the codec seam (Steps 1-4) **and** published artifacts |

Writing Part II first would either document a design that does not exist, or teach readers to
fork `TransformationService` — which is the thing the seam exists to prevent. Part I, by
contrast, is the contributor guide the repository has never had, and PR #11 is the evidence that
it is needed: a competent external contributor produced 49 files and still had to touch ten
dispatch sites because nothing told him where the boundary was.

---

## The boundary map — the thing that is hard to see

This belongs in Chapter 2 and is the answer to "where are the boundaries". There are **four**,
and they differ in how permanent they are. Confusing them is why the question feels slippery.

### 1. UDM — the only contract a format must satisfy

`modules/core/.../udm/udm_core.kt`. Every parser returns `UDM`; every serializer consumes `UDM`.
This holds for **both tiers**: Tier-2 schema parsers also return `UDM`, holding USDL. Nothing
else in the system is negotiable, and nothing about it changes when a format is added.

A format is therefore, exactly: *a pair of total functions between bytes and UDM.* If a reader
takes one sentence from the book, that is the sentence.

### 2. The codec seam — selectable per distribution

`FormatCodec` + `ServiceLoader` (seam plan, Steps 1-3). This is the only boundary that an
*edition* can move. Present → the format works; absent → `format 'x' is not available in this
build`. Nothing else in the product may vary per edition.

### 3. The language surface — the union, never a subset

Three registries, none of them per-edition:

- **726 callable names** (`./utlx functions --format json`), of which **43 are format-named** —
  `parseCsv`, `renderXml`, `prettyPrintYAML`, `parseAvroSchema`, down to `signXML`. Registration
  is `@UTLXFunction` plus a `register(...)` line in `StandardLibrary` (`stdlib/.../Functions.kt`).
- **135 USDL directives** (`schema/.../usdl/USDL10.kt`), including a `Tier.FORMAT_SPECIFIC`
  tier that exists for exactly this case — `%fieldNumber` (protobuf), `%logicalType`,
  `%precision`, `%scale` (Avro/Parquet).
- **`FormatCompatibility.FORMATS`** (`schema/.../usdl/FormatCompatibility.kt`) — per-format tier
  support percentages, domain, notes. It already lists **17** formats, **eleven of which have no
  module in this repository**: `avsc openapi raml apiblueprint asyncapi grpc sql graphql thrift
  parquet capnp flatbuf`.

That last fact is the most reassuring thing in the whole investigation and should be said plainly
in the book: **USDL's vocabulary axis was designed to run ahead of the codec axis.** A format
with its own metadata standard does not strain the model; it fills in a table that is already
shaped for it.

### 4. The host dispatch — a boundary that should not exist

The eleven sites. Today they are where a new format's work actually lands; after the seam they
are zero. The book should name them only in a historical note, so that a reader of the 1.x
sources recognises what they are looking at.

### What this makes a "new format" cost

Only the first line is edition-selectable; the rest is permanent language surface:

1. a `FormatCodec` + `META-INF/services` entry — *selectable*
2. optionally **2-4 stdlib functions** (a `parse`/`render` pair, usually `prettyPrint`/`compact`)
   → catalogue entries, a `%utlx` gate decision, help text, docs — *every edition, forever*
3. optionally a `FormatMetadata` row and `FORMAT_SPECIFIC` directives in USDL — *permanent*
4. per-format native-image metadata — *selectable*

Measured baseline for step 2, from the eleven existing formats: `yaml` and `csv` have 4 names
each, `odata` 3, the four Tier-2 formats 2 each, and `tsch`/`osch` **zero** — which is precisely
why those two are unreachable from script code. `xml` (15) and `json` (12) are outliers because
canonicalization and XML signatures are genuine format-specific capabilities, not boilerplate.

---

## How dynamic can this be? A ladder, not a yes/no

Chapter 7. Three rungs, and the repository already determines which artifact can reach which.

| rung | mechanism | works in | notes |
|---|---|---|---|
| **1. In-tree, compile-time** | a module under `formats/`, a Gradle line | everything, native included | what PR #11 does; the only rung available today |
| **2. Classpath at startup** | third-party jar on the launcher's classpath, found by `ServiceLoader` | `utlxe`, `utlxd` (JVM) | needs the seam; **not** the native CLI — closed world, resolved during the image build |
| **3. Hot drop-in directory** | `URLClassLoader` over `plugins/` | `utlxd`, optionally `utlxe` | strictly additive on rung 2; seam plan Step 11 |

Three conditions carried from the proposal, all still standing: refuse loading while **EF09
production locked mode** is on (`engine/UtlxEngine.kt:34`), declare and check an **ABI version**
on the codec interface, and treat the IDE-vs-native-CLI asymmetry as **user-visible** — a script
that works in the IDE may fail on a lean CLI, which is why the error names the *build*.

**Do not market rungs 2-3 as "plug-ins" without naming the artifact.** The native CLI will never
have them. That sentence belongs in the book, not in a footnote.

## And functions? The extension point already exists

Chapter 8, and the surprise of the survey: `StandardLibrary.registerFunction(name, function)` is
**public today** (`stdlib/.../Functions.kt:78`), and the code comment next to it already
reasons about hosts using it at runtime — `builtInNames` is snapshotted after registration
precisely so that B68's catalogue invariant compares against built-ins only. So a host *can*
add callable names to a running engine now.

What is missing is not mechanism but **policy**, and the book must not invent it:

- **Namespace.** AGENTS.md reserves lower-case/camelCase for the stdlib and requires
  user-defined functions to be PascalCase. A third-party `parseXlsx` therefore squats the
  reserved namespace, and a future UTL-X release could collide with it. A prefix or
  namespacing scheme is an open language decision — flag it, do not pre-empt it.
- **Discoverability.** `./utlx functions` reports built-ins only, by design. A host-registered
  function is invisible to the catalogue, the IDE completion list and the docs.
- **Versioning.** `%utlx 1.1` gates language features. A host-registered function is outside
  that gate entirely, so a script using one is not portable and cannot be made portable by a
  version header.

The honest chapter therefore describes the mechanism, demonstrates it, and says clearly that
**adding a function is a language change** whereas **adding a codec is a packaging change**.
That distinction is the spine of the whole book.

---

## Packaging: modules *and* a fat jar — the reader was right

Reader comment on the draft idea: *"Would prefer one aggregate jar or separate modules. Modules
is preferable (because then user can keep the dependencies and size low). Best would be provide
both (modules jar and fat jar)."*

Agreed, and that is the industry-standard answer: per-module artifacts, a **BOM** for version
alignment, plus one aggregate. Gradle gives all three — `maven-publish` per module, a
`java-platform` project for the BOM, and the existing fat jar as `utlx-all`.

Three things must be true first, and the book should not promise modules before they are:

1. **The seam.** Without it "separate modules" is a fiction: `modules:cli`, `:daemon` and
   `:engine` each declare all eleven formats, so a consumer gets all eleven whatever they
   depend on. Module granularity without the seam buys nothing.
2. **Library hygiene in `modules/core`.** Core declares `logback-classic` (1.4.11, while cli,
   engine and daemon pin 1.4.14) **and ships its own `logback.xml`**. Any application embedding
   it inherits our logging binding and our configuration. A library must bring `slf4j-api`
   only and ship no configuration. Same for `modules/analysis`.
3. **A decision on publishing.** Issue #4 ("Add UTLX as Maven dependency") was declined. Part II
   of this book cannot exist while that stands — not as a criticism of the decision, but as a
   dependency to make visible. Part I is unaffected.

**And one honest number the book owes this reader:** formats are *not* where the weight is. Eight
of the eleven format modules pull **zero** third-party code; only yaml (snakeyaml), avro and
protobuf have dependencies. The largest single payload in the tree is **ICU4J at 12.9 MB
compressed, in every artifact**, arriving from one line —
`stdlib/build.gradle.kts:41 implementation("org.apache.santuario:xmlsec:3.0.3")` — to serve two
function families (`XMLDSigFunctions`, `XMLCanonicalizationFunctions`). A reader who wants a
small deployment gains far more from an optional C14N/XMLDSig module than from choosing formats.
Saying so costs nothing and buys the book credibility. (It also makes
`docs/features/F11-advanced-security-functions.md:150` — "add zero JAR size — all JDK built-in" —
a documentation defect to fix first.)

---

## Outline

Typst, `books/extending/` with `main.typ`, `chapters/`, `build.sh`, per `books/README.md`.
Target ~90-110 pages; the series' short on-ramp shape (cf. `mapper/`), not the 400-page
`language/`.

**Part I — inside the repository** *(writable today)*

1. **Why formats are not special** — UDM as the only contract; the parse/serialize pair; why
   transformation logic never sees a format. Diagram: eleven formats, one hub.
2. **The four boundaries** — the map above. The chapter the reader asked for.
3. **Anatomy of an existing format** — read `formats/csv` end to end: parser, serializer,
   options (`delimiter`, `headers`, `bom`, `regionalFormat`), dialects. Chosen over json
   because its option surface is the richest and therefore the most instructive.
4. **Tier 1 vs Tier 2** — data formats vs schema formats; USDL as UDM; why a Tier-2 `input`
   means the body is USDL, not a transformation.
5. **Writing a format, step by step** — a worked example built in the repo. Candidate: **INI or
   TOML** — small, no dependencies, real demand, and it exercises options without needing POI.
6. **Testing a format** — the five gates and *why each exists*: module tests, the 593-fixture
   corpus, `:modules:engine:test`'s 425 parity fixtures across TEMPLATE/COPY/COMPILED, the
   native binary, the linters. Tell B48, B63 and **EB24** as stories: EB24 hid behind 423 passing
   parity tests because every one of the corpus's eight attribute accesses used the one depth
   that works. This is the chapter that saves a contributor a week.

**Part II — outside the repository** *(after the seam)*

7. **The codec seam** — `FormatCodec`, `ServiceLoader`, the dynamism ladder, ABI, locked mode.
8. **Adding functions** — `@UTLXFunction`, `registerFunction`, and the three policy gaps.
   Codec = packaging; function = language.
9. **Editions and packaging** — modules, BOM, fat jar; what varies per distribution and what
   must not; the ICU4J lesson.
10. **Case study: xlsx** — PR #11 as a real contribution, including what the seam changes about
    it (`FormatCodec.binary` replacing the `ExecutionStrategy` special-case) and the Windows
    path bug it surfaced (EB26). With the contributor's permission and credit.

**Appendices** — the eleven formats at a glance; option keys per format; the option-key ×
fixture table from seam Step 0; where every boundary lives in the source tree.

## Sequencing

1. **Part I now**, if the demo and 1.4.5 leave room. Fully accurate against today's tree, useful
   standalone, and it unblocks external contributors immediately — the clearest short-term win.
2. Seam Steps 0-4.
3. **Part II**, written *as the seam lands*, chapter by chapter — a book written against a design
   in flight is how the "10 of 11 formats" error in the proposal happened. Verify every count
   against the tree at the time of writing (AGENTS.md).
4. Revisit the publishing decision before promising modules to anyone; chapter 9 is the one
   chapter that cannot be honest without it.

## Risks

- **Documenting an unbuilt design** — mitigated by the Part I / Part II split; nothing in Part I
  depends on the seam.
- **Count rot** — 726 names, 135 directives, 593 fixtures, 43 format-named functions, 17 USDL
  formats: every one of these will move. Quote them with the command that produces them, as
  AGENTS.md requires, and prefer a reproducible command in the text over a number in prose.
- **Teaching the wrong namespace** — if Part II ships before the function-namespace policy
  exists, readers will standardise on squatting the reserved lower-case space. Chapter 8 must
  present it as open, or wait.
- **Inviting formats faster than they can be reviewed** — a good extension book increases PR
  volume. PR #11 took a week of analysis; the seam plus Part I's testing chapter is what makes
  the next one cheaper.
