# Plan: the format registry seam

**Written 2026-12-04.** The executable half of
[`devdocs/proposals/format-registry-and-editions.md`](../proposals/format-registry-and-editions.md),
which carries the *why* (editions, PR #11, weight, GraalVM, TSCH) and is not repeated here.
This document is the *how*: the contract, the order, what each step must leave green, and what
can go wrong.

> **Conceptual frame:** [`../architecture/modularity-binding-times.md`](../architecture/modularity-binding-times.md)
> — the four times a dependency can bind, why the lexer is the worst instance, and why transports
> rather than formats are the cheapest proof of the pattern.

**Not scheduled.** 1.4.5 is now on `main`, so the blocking condition has lifted — but see the
binding-times note: **transports are a one-file pilot and formats are a ten-file project.** The seam touches `modules/cli`,
`modules/daemon` and `stdlib` and must not be in flight during a promotion.

---

## What a survey changed since the proposal

Five facts were measured rather than assumed, and three of them make the job **smaller** than
the proposal feared. The proposal's cost framing ("10+ hardcoded dispatch sites and no seam")
is right about the sites and wrong about the blast radius.

**1. Ten files import a format class. That is the whole surface.**

| module | files importing `com.glomidco.utlx.formats` | note |
|---|---|---|
| `modules/cli` | **5** — `service/TransformationService.kt`, `service/UDMService.kt`, `commands/TransformCommand.kt`, `commands/ReplCommand.kt`, `capture/ConformanceGenerator.kt` | the primary dispatch |
| `modules/daemon` | **1** — `rest/RestApiServer.kt` (23 imports) | a second, independent dispatch |
| `stdlib` | **4** — `serialization/SerializationFunctions.kt`, `serialization/PrettyprintFunctions.kt`, `xml/XMLCanonicalizationFunctions.kt`, `schema/SchemaSerializationFunctions.kt` | |
| `modules/engine` | **0** | — |
| `modules/analysis` | **0** | — |

**2. `modules/engine` imports no format class at all.** Its format support is entirely
inherited through `modules/cli`'s `TransformationService`, which is why the engine depends on
the CLI. The engine therefore needs **no code change** for the seam — a surprise, and the single
biggest reduction in scope.

**3. The cross-format dependencies are test-only.** `formats/xml` ↔ `formats/json` ↔
`formats/csv` ↔ `formats/yaml` all declare each other, but as `testImplementation` (round-trip
tests). Production scope is:

```
modules:core  ←  xml, json, csv, yaml                     (core only)
              ←  odata → json
              ←  xsd → xml + schema ;  osch → xml
              ←  avro, jsch, protobuf, tsch → json + schema
```

A clean DAG with no cycles. Formats already *are* a layer; only `stdlib`'s nine
`implementation(project(":formats:*"))` lines pull them upward.

**4. `stdlib` depends on nine format modules, not ten, and uses them in four files.** The
proposal's "the hard part" is nine build lines and four files — real work, but bounded and
reviewable one file at a time.

The nine are the **five Tier-1** formats (xml, json, csv, yaml, odata) and **four of the six
Tier-2** (avro, xsd, jsch, protobuf). **`tsch` and `osch` are absent**, and the reason is a
coverage gap rather than an oversight in the build file: `schema/SchemaSerializationFunctions.kt`
exposes *per-format named* functions — `parseAvroSchema`/`renderAvroSchema`,
`parseXSDSchema`/`renderXSDSchema`, `parseJSONSchema`/`renderJSONSchema`,
`parseProtobufSchema`/`renderProtobufSchema` — and there is no Table Schema or EDMX pair, so
nothing in stdlib has anything to call. A transformation can still declare `input tsch` or
`output osch`, because the cli, daemon and engine each depend on all eleven; it is only stdlib
code that cannot reach them.

Worth noting for later, not for this plan: once all eleven codecs are registered, closing that
gap stops being a dependency question and becomes a *language-surface* one — new callable names
need catalogue entries (the 726 count), so it is an F-item to decide, not a side effect to
collect. The seam makes it cheap; it does not make it automatic.

**5. Everything already converges on `UDM`.** Every Tier-1 parser returns `UDM` and every
serializer takes `UDM`; every Tier-2 parser returns `UDM` too, holding USDL. So **one** codec
contract covers both tiers. No second interface, no generic parameter.

### The one thing that is harder than it looks

**The dispatch branches are not thin.** Each one interprets format-specific options before
constructing anything:

```kotlin
// TransformationService.kt:587-620, abridged
"xml"  -> XMLSerializer(prettyPrint = pretty,
                        outputEncoding = formatSpec.options["encoding"] as? String).serialize(udm)
"json" -> JSONSerializer(prettyPrint = pretty,
                         writeAttributes = formatSpec.options["writeAttributes"] as? Boolean ?: false)
"csv"  -> { val delimiter = (formatSpec.options["delimiter"] as? String)?.firstOrNull() ?: ','
            val headers   = formatSpec.options["headers"] as? Boolean ?: true
            val bom       = formatSpec.options["bom"] as? Boolean ?: false
            val regional  = when ((formatSpec.options["regionalFormat"] as? String)?.lowercase()) { … } }
```

So the registry is **not** a lookup swap. Each option's meaning has to move out of the caller
and into its codec — which is where it belonged (what `regionalFormat` means is CSV's business),
but it means the refactor carries behaviour, and behaviour needs locking down first. Hence
Step 0.

---

## A format is not only a codec — and that limits what an edition can be

Asked while reviewing this plan: *is it realistic that a new format adds no format-specific
stdlib functions, and no USDL entries when the format has its own metadata standard?*

**No, and the repository already shows it both ways.** This is the one place where the
proposal's "editions are a Gradle concern only... the language unchanged" is too strong, so it
is worth stating precisely before the seam is built around it.

### Adding a format has historically added callable names

**43 of the 726 catalogue entries are format-named** (`./utlx functions --format json`, counted
2026-12-04):

| format | count | names |
|---|---|---|
| xml | 15 | `parseXml`, `renderXml`, `prettyPrintXML`, `compactXML`, `udmToXML`, `escapeXML`, `unescapeXML`, `detectXMLEncoding`, `convertXMLEncoding`, `normalizeXMLEncoding`, `updateXMLEncoding`, `signXML`, `verifyXMLSignature`, `verifyXMLSignatureWithCert`, `getXMLSignatureInfo` |
| json | 12 | `parseJson`, `renderJson`, `prettyPrintJSON`, `compactJSON`, `udmToJSON`, `canonicalizeJSON`, `canonicalJSONHash`, `canonicalJSONSize`, `isCanonicalJSON`, `validateJsonPatch`, `parseJSONSchema`, `renderJSONSchema` |
| yaml | 4 | `parseYaml`, `renderYaml`, `prettyPrintYAML`, `udmToYAML` |
| csv | 4 | `parseCsv`, `renderCsv`, `prettyPrintCSV`, `compactCSV` |
| odata | 3 | `parseOdata`, `renderOdata`, `odataJson` |
| avro / xsd / protobuf | 2 each | `parse…Schema` / `render…Schema` |
| **tsch, osch** | **0** | — |

So the honest baseline for a new format is **two to four new callable names** (a parse/render
pair, usually a prettyprint/compact pair), not zero. xml and json are outliers for a good
reason — canonicalization and XML signatures (F11) are real format-specific capabilities, not
boilerplate — and that is itself the pattern to expect: a format with its own ecosystem brings
its own verbs.

The two formats that added **no** functions are `tsch` and `osch`, which is exactly why they are
the two with no stdlib dependency. "A format with no stdlib functions" is therefore possible,
but it is a reduced-capability format: usable in an `input`/`output` header, unreachable from
script code.

**Also found here: an eleventh dispatch site, inside stdlib.** `SerializationFunctions.kt:563`
and `:610` are generic `parse(data, format)` / `render(value, format)` functions whose bodies are
hardcoded `when (format.lowercase())` chains over `"json"`, `"xml"`, `"yaml"/"yml"`, `"csv"`,
`"odata"` with an `"auto"` sniffing branch. Add it to Step 6's list; it is the same defect as
`TransformationService`'s, one layer up, and the `"auto"` branch has the same
fall-through-to-JSON problem as Step 4 describes.

### USDL was designed for this, and is already ahead of the codecs

The second half of the question has a better answer. USDL does not need extending per format —
it already models the axis:

- **`Tier.FORMAT_SPECIFIC`** is one of USDL's directive tiers, and it exists for precisely this
  case. Of the **135 `Directive(...)` entries** in `schema/.../usdl/USDL10.kt`, `%fieldNumber`
  (`:635`, protobuf) and `%logicalType` (`:693`, commented "Big Data (Avro, Parquet)") are
  already there, along with `%precision`, `%scale` and `%aliases`.
- **`FormatCompatibility.FORMATS`** (`schema/.../usdl/FormatCompatibility.kt:28`) carries, per
  format, a name, abbreviation, tier-1/2/3 support percentages, a domain and notes — and it
  already lists **17 formats**: `xsd jsch proto avro avsc openapi raml apiblueprint asyncapi
  grpc sql odata graphql thrift parquet capnp flatbuf`. Eleven of those have **no module in this
  repository at all**.

So USDL's vocabulary axis is already decoupled from the codec axis and running ahead of it.
Adding a format there is two table entries plus any `FORMAT_SPECIFIC` directives — additive, and
the mechanism exists. (The notes field is candid about the gaps: proto reads "Needs
%fieldNumber", avro "Needs %logicalType, %precision, %scale".)

### The consequence for editions, which is a requirement on Step 6

Two axes, and only one of them is selectable per distribution:

| axis | per-edition? | why |
|---|---|---|
| **codec** — can this build read/write the bytes | **yes** | ServiceLoader + a Gradle dependency. Absence is a runtime message. |
| **language surface** — do `parseCsv` and `%logicalType` exist | **no** | A callable name is a catalogue entry and a `%utlx` version commitment. A script is portable only if the name exists everywhere. |

Therefore **Step 6 carries a requirement, not just a refactor**: the 43 format-named stdlib
functions must end up depending on `FormatRegistry` and **not** on their format module, so that

- the catalogue is **726 in every edition** — `./utlx functions` must not differ per build;
- a missing format fails as `format 'csv' is not available in this build` from inside
  `parseCsv`, with a location, **never** as "unknown function `parseCsv`".

Getting that backwards is the one way this work could make things worse than the status quo: an
edition whose *language* is a subset is a fork wearing a build flag, and it is the thing the
proposal rejected when it rejected "UTLX+" as a language variant. **The language is the union;
the distribution is a subset of the codecs.**

Which also gives the checklist for adding a format, with only the first line edition-selectable:

1. a `FormatCodec` + `META-INF/services` entry *(selectable)*
2. optionally 2-4 stdlib wrappers → catalogue entries, a `%utlx` gate decision, and a help-text
   and docs change *(permanent, every edition)*
3. optionally a `FormatMetadata` entry and `FORMAT_SPECIFIC` directives in USDL *(permanent)*
4. per-format native-image metadata *(selectable, Step 8)*

## The precondition nobody had written down: format names must stop being keywords

*Added 2026-12-13, from the question "how does the parser or tokenizer know all the format
types?"* The answer today is **because every format name is a lexer keyword**, and that is the
single thing standing between this plan and a format the core has never heard of.

```kotlin
token_types.kt:38-48    a TokenType member per format: XML, JSON, CSV, … TSCH
token_types.kt:178-188  the keyword map:  "xml" to TokenType.XML, …
token_types.kt:135      an isKeyword() list whose ONLY purpose is to let those words
                        still be used as ordinary identifiers elsewhere
parser_impl.kt:584-598  match(TokenType.XML) -> FormatType.XML,  × 11, plus a hardcoded
                        "Expected format type (auto, xml, json, …)" error string
parser_impl.kt:335-337  header-name parsing: another token-type list
parser_impl.kt:454-470  isFollowedByFormat(): another token-type list
ast_nodes.kt:82-91      the FormatType enum itself
parser_impl.kt:149-152  a Tier-2 FormatType set, for B74's one-output gate
```

A plugin format cannot work against that: the lexer would not tokenise its name.

### The change

**A format name becomes an ordinary identifier.** `parseFormatSpec` accepts any identifier and
keeps the **string**. The grammar says "a format name goes here"; *which* names exist is data.

This **deletes** code rather than adding it — eleven `TokenType` members, eleven keyword-map
entries, eleven `match` arms, and the `isKeyword()` special case that exists only because format
names are keywords. The error message improves too: instead of a hardcoded list baked into the
parser, it can name the formats **this build actually has**.

### The rule that falls out, and it is not negotiable

> **The lexer and the parser must never consult the registry.**

If they did, the same script would tokenise differently in different distributions — the grammar
would vary per edition, which is exactly what *"the language is the union; the distribution is a
subset of the codecs"* forbids. So the phases split cleanly:

| phase | knows about formats? | behaviour on `input xlsx` in a build without xlsx |
|---|---|---|
| lex | **no** | `xlsx` is an identifier |
| parse | **no** | parses fine, AST carries the string `"xlsx"` |
| semantic / runtime | **yes, via the registry** | `format 'xlsx' is not available in this build` |

### The one real wrinkle: B74's Tier-2 gate — branch on the BODY, not the format

**Corrected 2026-12-13.** An earlier revision of this section said the gate should *move into
semantic analysis*. That is wrong, and the reason it is wrong also exposes a live defect.

The parser has **two** format-conditional behaviours, not one, and both key on the same Tier-2
set:

1. **whether a bare `%directive:` sequence parses at all.** A USDL body is a sequence of
   top-level `%name: value` pairs with no enclosing braces (see
   `examples/usdl/jsch/04-array-validations.utlx`). With a Tier-1 output the same body gives
   `Expected expression`.
2. **whether B74's one-output check applies** (`parser_impl.kt:149-152`).

(1) decides *how to parse the body*, so it cannot move to a later phase — there is no AST yet to
analyse. Semantic analysis is not an option.

**And the Tier-2 test is a proxy for the wrong thing.** In execution mode a Tier-2 format is just
a format: `input xsd, output json` is an ordinary transformation that happens to read a schema.
Measured on 1.4.5:

| body | output | result |
|---|---|---|
| `%namespace: "x"` `%version: "1.0"` | `json` | `Expected expression` — directives need Tier-2 |
| `1 2` | `xsd` | **not caught**; fails later as *"UDM must be Object type for XSD serialization. Got: Scalar"* |
| `1 2` | `json` | caught, with B74's message |

So **B74's fix is incomplete**: the silent-acceptance defect is still reachable whenever the
output is a schema format, which is precisely where the exemption was granted. Worth amending the
B74 report, or filing the remainder separately.

**The fix for both, and it needs no format knowledge at all:** decide USDL-ness from the body. A
top-level expression beginning `%identifier:` is a directive; a body whose top-level expressions
are all directives is USDL. `%` is otherwise the modulo operator and cannot begin an expression,
so the test is unambiguous.

That is strictly better than what ships today:

- no Tier-2 set, no registry, no new phase — the parser stays self-contained
- a format the core has never heard of gets the right behaviour automatically, which is the
  plugin case this plan exists for
- `1 2` with `output xsd` becomes an error again, closing the hole above

The codec's `kind = DATA | SCHEMA` stays useful for tooling and for editions, but the **parser
must not consult it**.

Doing this is a precondition for Step 2, not a follow-up — a codec registered for a format the
lexer cannot tokenise is unreachable.

**Also delete `FormatType.CUSTOM`.** It is never produced anywhere (confirmed), a vestige of
exactly this idea. Replacing it with a real mechanism is the point; keeping it as a catch-all
would re-create the problem one level down.

## Where new formats live: one directory, tier in metadata

*Asked 2026-12-13: a new `/eformats` beside `/formats`, or one directory with an identifier?*

**One `/formats`.** Once format names are strings and the registry keys on a codec's declared
name, **the directory has no runtime meaning at all** — it is a Gradle module path and nothing
else. A second directory would encode policy in the filesystem, and the policy is the part that
moves:

- **Editions are a dependency list, not a directory.** Any subset composes from one directory;
  that is the whole point of the seam.
- **Tier membership changes.** Promote xlsx to base, or drop a format from a lean edition, and a
  split turns a one-line change into a module move with history churn and a dozen build edits.
- **The genuinely extended formats are not in this repository.** Guard civil and mil live in a
  separate private repo, so an in-repo split captures only the middle case while implying
  completeness.
- **Every new format would pose an unanswerable question** — "base or extended?" — with no
  technical criterion, only a commercial one that changes.

### Three axes, three words — and "tier" is not one of them

An earlier revision of this section said the codec should declare a `tier` / `edition`. Both were
wrong. **Tier already means Tier 1 vs Tier 2** — data format vs schema format — which is what the
codec's `kind` encodes; reusing the word on the same interface is the worst possible collision.
And *edition* is not a property of a format at all: editions **contain** formats, many-to-many, so
the first time xlsx belongs to both an office set and a Guard set a single label on the codec is
simply false.

| axis | word | lives on | values |
|---|---|---|---|
| what the format **is** | `kind` | the codec | `DATA` \| `SCHEMA` — i.e. Tier 1 / Tier 2 |
| whether the **language** includes it | `spec` | the codec | `STANDARD` \| `EXTENSION` |
| which **build** ships it | *edition* | the distribution's Gradle dependency list | base · plus · guard-civil … |

`spec` is the one that answers "is this part of the standard?", and it is testable in a way
packaging is not: a `STANDARD` format must be covered by the conformance suite and present in
every distribution; an `EXTENSION` need not be. `XlsxCodec.spec = EXTENSION` stays true however
many distributions later ship it.

Checked for collisions before choosing: `profile` is taken (`ParseProfile`, `UTLX_PARSE_PROFILE`,
280 hits), `variant` is taken (47 hits, and the proposal explicitly rejects a language *variant*),
`bundle` is taken (`modules/bundle`). `edition` and `distribution` are effectively free. **`pack`
is reserved** for a *group* of formats shipped together — "the office pack", "the Guard civil
pack" — which is how Guard will actually deliver them; its only cost is visually echoing Kotlin's
`package` keyword.

Make the base set visible and **enforced** instead of conventional:

```
codec declares     kind  (DATA | SCHEMA)   and   spec (STANDARD | EXTENSION)
edition            = a distribution module's dependency list in Gradle
a test asserts     the base distribution's registry holds exactly the STANDARD names
```

That makes "what is in base" executable. A directory never can be: nothing fails when a file is
put in the wrong one.

**The one argument that would change this:** licensing. If extended formats are commercial-only
while the base is AGPL, a tree boundary is how license headers, NOTICE entries and public-mirror
exclusion stay mechanical rather than vigilant. If that is the driver, split — but split on
*license*, and name the directory for that. A path called `/eformats` tells a future contributor
nothing about which licence applies.

## Distributions: one module per edition, and the glob trap

*Added 2026-12-13, from "for testing there must be a normal CLI and a normal utlxe and an
extended one — can the names be the same?"*

**No, and not for the obvious reason.** Two artifacts cannot share a name in one `build/libs`,
but the sharper problem is that the wrappers resolve by **unanchored glob**:

```bash
CLI_JAR="$(ls -t "$LIB_DIR"/cli-*.jar   | head -n 1)"    # utlx, utlx.bat, utlx.ps1
ENGINE_JAR="$(ls -t "$LIB_DIR"/utlxe-*.jar | head -n 1)" # utlxe, utlxe.bat, utlxe.ps1
```

Six scripts, bash/bat/ps1. So `utlxe-plus-1.4.6.jar` **matches `utlxe-*.jar`**, and the wrapper
picks whichever is newer by mtime. Silent, intermittent, and impossible to see from the output:
"which edition am I running?" — the CB14 / IB09 defect class this project has already fixed twice.

Two fixes, both wanted:

1. **Anchor the globs** — `cli-[0-9]*.jar`, `utlxe-[0-9]*.jar`, in all six wrappers and in
   `check-no-pinned-versions.py`, which enforces glob resolution.
2. **Put each edition in its own module**, so the artifacts land in different directories and
   cannot collide at all.

### Layout

```
modules/cli, modules/engine     code only — after the seam, zero format dependencies
dist/utlx         base          -> cli-X.Y.Z.jar          -> native  utlx
dist/utlx-plus    extended      -> utlx-plus-X.Y.Z.jar    -> native  utlx-plus
dist/utlxe        base          -> utlxe-X.Y.Z.jar
dist/utlxe-plus   extended      -> utlxe-plus-X.Y.Z.jar   (needs fix 1; without it this
                                                           collides with utlxe-*.jar)
```

A distribution module is **nothing but a dependency list plus a jar/native task** — no code of
its own. That is what makes an edition a packaging decision rather than a fork.

**Not classifiers.** `cli-X.Y.Z-plus.jar` as a Maven classifier would put both jars in the *same*
directory and reintroduce the collision. Separate modules, separate `build/libs`.

**Keep `imageName` distinct** (`utlx` vs `utlx-plus`) and keep the **base native build pristine**:
POI brings AWT/JNI and XMLBeans reflection config, and the standing rule is that the base must
always compile under GraalVM. Let the extended native be the one allowed to break.

Avoid the word **fat** for this axis: `utlxe-X.Y.Z.jar` is *already* a fat jar — shaded, all
dependencies inside, published since 1.4.5. Packaging (thin · fat · native) and edition
(base · plus) are independent, and the name must encode the second.

### What this means for PR #11 as it stands

The xlsx PR does not only add `formats/xlsx`: it hardwires `"xlsx" ->` branches into the CLI
dispatch, adds an `xlsxOptions(options)` helper, and extends the parser's hardcoded error string
to `"(auto, xml, json, csv, xlsx, yaml, …)"`. Those are compile-time references, so **dropping the
`formats:xlsx` dependency would not compile** — which means two editions are not achievable with
the PR as written, whatever the module layout. Editions are downstream of Steps 1-4.

Until then, the comparison is available for free: **base = the released 1.4.5 artifacts** (which
contain no xlsx by construction), **extended = a build of the PR branch**. That gives both sides
today without standing up a distribution structure before the seam makes it meaningful.

## The contract

In `modules/core`. Core gains an interface and still depends on no format module; `ParseOptions`
and `FormatSpec` already live there, so the signature needs nothing new.

```kotlin
package com.glomidco.utlx.core.format

interface FormatCodec {
    /** Canonical name as written in a header: "xml", "jsch". Lower-case, unique. */
    val name: String
    /** Accepted spellings that are not the canonical one, e.g. "yml", "json-schema". */
    val aliases: Set<String> get() = emptySet()
    /** What the format IS. DATA = a Tier-1 data format; SCHEMA = Tier-2, the UDM carries
     *  USDL. This is the axis the word "tier" is reserved for -- do not reuse it elsewhere. */
    val kind: Kind
    /** Whether the LANGUAGE includes it. STANDARD = part of the specification: covered by the
     *  conformance suite and present in every distribution. EXTENSION = available but not
     *  guaranteed. Says what the label obliges, which packaging cannot. */
    val spec: Spec get() = Spec.STANDARD
    /** The shape of data the codec works with. Pairing a SCHEMA codec to the DATA codecs it
     *  can describe is **computed** from this, never declared: `jsch` (TREE_JSONLIKE, SCHEMA)
     *  describes `json` and `yaml` (TREE_JSONLIKE, DATA) without either side naming the other.
     *  A new JSON-shaped data format declares TREE_JSONLIKE and pairs automatically. */
    val model: Model
    /** ENCODING, not shape: true when the format is bytes in both directions (xlsx). Text
     *  codecs ignore the ByteArray entry points and get the UTF-8 default. Orthogonal to
     *  `model` -- xlsx is binary AND tabular, Avro data is binary AND a record. */
    val binary: Boolean get() = false
    /** False when the bytes cannot be split into fields at all without an external
     *  definition -- a BINF form-class, a COBOL copybook. NOT merely "a schema would add
     *  names": headerless CSV still has delimiters and parses to positional arrays, so it
     *  stays `true`. Orthogonal to `binary`. */
    val selfDescribing: Boolean get() = true
    /** Rejects a codec built against an incompatible core. Checked on registration. */
    val abi: Int get() = ABI_CURRENT

    fun parse(text: String, options: Map<String, Any>, parseOptions: ParseOptions): UDM
    fun parse(bytes: ByteArray, options: Map<String, Any>, parseOptions: ParseOptions): UDM =
        parse(bytes.toString(Charsets.UTF_8), options, parseOptions)

    fun serialize(udm: UDM, options: Map<String, Any>, pretty: Boolean): String
    fun serializeToBytes(udm: UDM, options: Map<String, Any>, pretty: Boolean): ByteArray =
        serialize(udm, options, pretty).toByteArray(Charsets.UTF_8)

    enum class Kind { DATA, SCHEMA }
    enum class Spec { STANDARD, EXTENSION }
    enum class Model { TREE_JSONLIKE, TREE_XML, TABULAR, RECORD }
}
```

```kotlin
object FormatRegistry {
    fun codec(name: String): FormatCodec?          // null = not in this build
    fun require(name: String): FormatCodec         // throws the message below
    fun names(): Set<String>                       // for help text and allow-lists
    fun of(kind: FormatCodec.Kind): Set<String>
    /** SCHEMA codecs whose model matches this DATA format. Drives the IDE's Message
     *  Contract dropdown; computed, never a hand-maintained map. */
    fun schemasFor(dataFormat: String): Set<String>
}
```

### Binary is an encoding; RECORD is a model

Asked 2026-12-14: *is a binary format a model type?* No — and the architecture notes already
answer it. From the ReverseXSL study: *"UTL-X must additionally show that the UDM is the **same
model** whether reached via XML, JSON, YAML or a binary form-class."* Binary is a route to the
model, not a model.

| format | `binary` | `model` | `selfDescribing` |
|---|---|---|---|
| `json`, `yaml` | no | TREE_JSONLIKE | yes |
| `xml` | no | TREE_XML | yes |
| `csv` with headers | no | TABULAR | yes |
| `csv` headerless | no | TABULAR | yes — delimiters still give the field boundaries; a Table Schema adds *names*, not structure (verified: it parses to positional arrays with no schema) |
| `xlsx` | **yes** | TABULAR | yes |
| Avro / Protobuf data | yes | RECORD | no — needs its schema |
| **BINF form-class record** | **yes** | **RECORD** | **no** |

A BINF form-class is, in the hardware note's own words, *"a static description of bit fields --
offsets, widths, scaling, discriminators, CRC"*. That is a **SCHEMA** codec with
`model = RECORD`, describing a **DATA** codec with `model = RECORD`; the pairing computes itself
exactly as `jsch` → `json` does.

### `selfDescribing = false` has four consequences, and they belong in the design now

1. **Auto-detection must never guess it** — there is nothing to sniff.
2. **The CLI must refuse** `input binf` with no schema reference, with a message saying why,
   rather than emitting garbage.
3. **Message Contract mode must *require* a contract** for such a format, not merely offer one —
   different dropdown behaviour from the `jsch` → `json` case.
4. **The definition is configuration, not traffic — so the options map already covers it.**
   *Corrected 2026-12-15.* An earlier revision warned that this might force a second,
   schema-directed entry point on the contract. It does not. The architecture notes already
   settle it: form-classes are *"provisioned, like form-classes and `validate.*` rules; **not
   runtime traffic**"*. So `input binf { formClass: "orders-v3" }` is an ordinary option, and the
   **host resolves the reference to bytes before calling `parse`** — the same rule as files:
   the edge resolves, the codec receives bytes and never does I/O. No signature change.

Left open deliberately: whether **fixed-length** (copybook) and **positional/delimited** layouts
are one `RECORD` model with options or two models. That is a question for whoever writes the
first BINF codec, not one to settle from the outside.

### Why the pairing is computed and not declared

The IDE needs to know that a JSON Schema can describe JSON and YAML. That relation is
**many-to-many**, so declaring it on either side recreates the coupling the seam removes:
put `describes = {json, yaml}` on `jsch` and adding NDJSON later means editing `jsch`; put
`describedBy = {jsch}` on `json` and adding a new schema language means editing every data
codec. Deriving it from a shared `model` leaves both sides independent.

Today that map is hardcoded in TypeScript, in the extension:

```ts
// theia-extension/.../browser/bundle/transformation-io.ts:163
json: 'jsch', yaml: 'jsch', xsd: 'xsd', csv: 'tsch', avsc: 'avro', proto: 'proto'
```

### Mode is a query, not metadata

Execution mode and Message Contract mode do not change what a codec *is* — they change which
question is asked of the same registry:

| mode | query |
|---|---|
| Execution | "what can I parse or serialise?" → every codec |
| Message Contract | "what can describe my chosen input?" → `schemasFor(input)` |

So `jsch` being "metadata for JSON" in one mode and "just a format" in the other needs **no
per-mode declaration**. One registry, two filters.

Four decisions worth stating once:

- **Options stay an untyped `Map<String, Any>`.** That is what `FormatSpec.options` already is,
  and typing it per format would put format knowledge back in core. The codec validates its
  own keys — and an **unknown option key should warn**, which nothing does today.
- **`ServiceLoader` + `META-INF/services`.** Resolved at build time by GraalVM
  (`ServiceLoaderFeature`; `cli/.../resource-config.json:11` already preserves
  `META-INF/services/.*`) and at startup by the JVM. One mechanism, both worlds.
- **The absence message is part of the contract:**
  `format 'xlsx' is not available in this build` — never a `ClassNotFoundException`, never a
  silent fallback to JSON. It must name the format and say *build*, because under editions the
  same script will work in the IDE and fail on a lean native CLI.
- **`FormatType` (the enum in `core/ast/ast_nodes.kt`) is not removed.** The parser keeps
  producing it; the registry is keyed by the string it stringifies to
  (`TransformationService.kt:181`, `:213`). Decoupling the *grammar* from the registry is a
  separate question and is not in this plan.

---

## Alternatives for the seam, and why the recommendation is a hybrid

Six mechanisms were considered. The constraint that decides between them is not elegance: **the
base must keep compiling to a native image with `--no-fallback --strict-image-heap`**, and the
format count is expected to grow sharply (Guard civil, then its defence sibling), mostly from
outside this repository.

### A — `ServiceLoader` + `META-INF/services`

Each `formats/*` jar carries a service file; the registry enumerates implementations.

**For:** JDK-native, no dependency. GraalVM's `ServiceLoaderFeature` resolves it *during the
image build*, and `cli/.../resource-config.json:11` already preserves `META-INF/services/.*`, so
one design serves both worlds — build-time in native, startup in the JVM. It is also the only
option on this list that a third party can satisfy without our build.

**Against:** no deregistration. Discovery order is unspecified, so two codecs claiming `"xml"`
need an explicit conflict policy. The mechanism is unexercised here — the repository contains
**no** `META-INF/services` file today, which makes Step 2's native gate a genuine unknown rather
than a formality.

### B — a generated registry (build-time codegen)

A Gradle task enumerates the included `formats/*` and emits `GeneratedCodecs.kt` containing
explicit `register(JsonCodec())` calls.

**For:** provably closed-world — no reflection, no resource lookup, nothing for native-image to
be clever about, and the fastest startup of any option. **The precedent already exists in this
repository**: `stdlib/.../buildtools/FunctionRegistryGenerator.kt` generates the function
catalogue exactly this way. An edition is then a Gradle dependency set and the generated file
follows automatically.

**Against:** no runtime addition at all, so no `utlxd` drop-ins, and third parties cannot ship a
codec without our build. It is the conservative option, and the one most aligned with "the base
is always GraalVM-compilable".

### C — a hand-written wiring file per artifact

One `Codecs.kt` per host listing what that artifact ships.

**For:** no magic, no codegen, no reflection; the shipped set is readable in one file, which is
worth something for an audited product.

**Against:** three files to keep in step, and an edition means editing source or juggling source
sets — the thing editions are supposed to avoid. Fine as a stepping stone in Step 2, not as the
destination.

### D — annotation processing (KSP)

Same outcome as B with a build-time dependency and a slower build. No advantage here. Rejected.

### E — OSGi, or JPMS modules

OSGi is the only option on this list *designed* for install/uninstall/refresh with versioned
bundles and a dynamic service registry — it answers the deregistration question properly. But it
restructures the build, is actively hostile to native-image, and would impose its conceptual
weight on every contributor for the benefit of one artifact. JPMS gives static modularity, not
dynamism, and does not survive shaded fat jars. Both rejected — recorded so the question is not
reopened without new information.

### F — the recommendation: B as the floor, A as an overlay, G only in `utlxd`

| artifact | mechanism | why |
|---|---|---|
| `utlx` (native CLI) | **B** — generated registry only | closed world by construction; no reflection, no service scan, nothing to go wrong at image build |
| `utlxe` (engine) | **B**, plus **A** when a deployment adds a jar | containers resolve at build time; the overlay covers the Guard case without a rebuild of the base |
| `utlxd` (daemon) | **B** + **A** + **G** (plugin directory) | design-time, long-running, serves the IDE — the only artifact where drop-ins pay |

The interface is identical in all three; only *who populates the registry* differs. That keeps
the native base provably closed while leaving the JVM artifacts open, which is exactly the
asymmetry the deployment model already has.

**One policy decision belongs with this choice, not after it:** when two codecs claim the same
name, **refuse and name both**, unless an explicit override flag is set. Silent last-wins is a
supply-chain hazard — a dropped jar quietly shadowing `json` is a content-integrity failure, and
for Guard it is the first thing an auditor will ask about.

## Dynamic registration and deregistration

Asked directly, because it would be useful for `utlxd`. The honest answer is that **registration
is easy, and "deregistration" means three different things with very different costs.**

Registration at runtime is a mutable map behind the registry, and the precedent is already in
the tree: `StandardLibrary.registerFunction(name, fn)` is public today, and the comment beside
it reasons explicitly about a host adding names to the running singleton — `builtInNames` is
snapshotted after startup registration so that B68's catalogue invariant still means something.
A codec registry can work the same way.

Deregistration splits:

**1. Make the name unavailable — easy, and works everywhere.** Remove the entry; new work gets
`format 'x' is not available in this build`. No class unloading, no memory reclaimed, no
classloader games. It works on the JVM *and in a native image*, because it is just a map
mutation.

This is the version worth building, and it is more valuable than it first sounds: it is a
**kill switch**. A CVE lands in a parser dependency — POI, snakeyaml, an XML stack — and the
fleet disables that format from the admin surface without a redeploy, while transformations that
do not use it keep running. For Guard, "disable this format now, everywhere" is a stronger
operational feature than hot-adding one.

**2. Drain work already in flight — moderate.** A running transformation may hold a codec
reference, and the compiled strategy's caches may hold more: cached ASTs, bundles, and whatever
`ASTCompiler` captured. So deregistration must mean *no new work*, plus cache invalidation, not
immediate deletion. For `utlxd` (short design-time requests) draining is nearly free; for
`utlxe` with a long streaming job it is a real wait, and the admin response has to say
"deregistered, N in flight" rather than claiming completion.

**3. Actually unload the code and reclaim the memory — hard, and a trap.** A class is unloaded
only when its *defining classloader* becomes unreachable. That requires one child classloader per
plugin and the dropping of **every** reference out of it: the codec instance, any registry or
cache entry keyed by it, its loggers (logback holds logger instances in its context), any
`ThreadLocal`, any `ServiceLoader` cache, any Kotlin reflection cache. One surviving reference
pins the whole loader, and the leak is silent — you discover it as a slow heap climb after the
fifth reload. This is the failure mode application servers spent a decade on.

If it is attempted, the test is not "does the format stop working": it is a `PhantomReference`
on the plugin classloader plus a forced GC, asserting the loader is actually collected. Without
that test the feature is unverifiable, and an unverifiable memory feature is worse than none.

And in a native image, (3) is not merely hard, it is **impossible** — no dynamic class loading,
no unloading. So the ladder has a hard ceiling that depends on the artifact.

### Recommendation

Build (1) now as part of the registry — a `disable(name)`/`enable(name)` pair on the admin
surface, audited, refused while **EF09 production locked mode** is on, and *not* described as
unloading. Build (2) with Step 11 if `utlxd` drop-ins are actually wanted. Treat (3) as out of
scope unless someone proves a need: the saving is a few megabytes of metaspace in a
long-running daemon, against a class of bug that is expensive to find and easy to reintroduce.

The vocabulary matters in the docs and the API: **disable** is what we support, **unload** is
what we do not.

## What to put behind the seam first — measured, and it is not formats

The seam's motivation is partly weight, and the engine jar was measured before assuming where
the weight is. `utlxe-1.4.4.jar`: 63.1 MB on disk, **59.8 MB compressed payload**, 153 MB
unpacked, 33,850 entries.

| what | compressed | share |
|---|---|---|
| ICU4J (`com/ibm`) | **12.9 MB** | 21.5% |
| `com/google` (protobuf, Guava) | 6.2 MB | 10.4% |
| `META-INF/native` — gRPC's shaded netty-tcnative, **five platforms** | 5.2 MB | 8.7% |
| `io/grpc` (incl. its shaded Netty) | 4.3 MB | 7.3% |
| **`com/glomidco` — our own code** | **3.5 MB** | **5.9%** |
| `io/netty` — Ktor's copy, a *second* Netty | 3.1 MB | 5.2% |
| `io/ktor` | 2.8 MB | 4.7% |
| `kotlin/reflect` | 2.7 MB | 4.4% |

Three findings worth acting on:

1. **ICU4J is 21.5% of the payload and we use none of it.** Corrected 2026-12-04: an earlier
   draft of this plan blamed `org.apache.santuario:xmlsec` for it. That was wrong —
   **xmlsec-3.0.3 contains zero references to `com.ibm.icu`** (verified by scanning every byte
   of the jar), and no UTL-X source file references ICU either.

   `./gradlew :modules:engine:dependencyInsight --dependency icu4j --configuration runtimeClasspath`
   gives the real path: `com.ibm.icu:icu4j:72.1 ← org.antlr:antlr4:4.13.1 ← project :modules:core`.
   It is the **ANTLR generator tool**, which uses ICU for Unicode property escapes
   (`UCharacter`, `UProperty`, `UnicodeSet`) while *generating* a parser. Gradle's `antlr`
   plugin puts that tool on the runtime classpath, so the whole generator and its transitive set
   ship in every artifact. `antlr4-runtime` — the part the generated UDM parser actually needs —
   references ICU **nowhere** and is 0.27 MB.

   | shipped | compressed | needed at runtime? |
   |---|---|---|
   | `com.ibm.icu:icu4j` | 12.85 MB | no |
   | `org.antlr:antlr4` (tool) + `antlr-runtime:3.5.3` | 1.35 MB | no |
   | `org.antlr:ST4` | 0.21 MB | no |
   | `org.abego.treelayout` | 0.02 MB | no |
   | **total leaked** | **14.43 MB — 24% of the payload** | |
   | `org.antlr:antlr4-runtime` | 0.27 MB | **yes** |

   So the question "can ICU4J be subsetted?" does not arise: 10.24 MB of it is locale data
   (CJK/Khmer/Thai break-iterator dictionaries, collation tables, transliteration, Unicode
   names) and 2.61 MB is code, and **none of it is reachable from our code**. This is a
   build-configuration defect, not a repackaging project, and the fix is one exclusion in
   `modules/core/build.gradle.kts` — worth filing as its own report before any seam work.

   `modules/core` also applies `maven-publish`, so its POM currently declares the ANTLR
   *generator* as a runtime dependency — anyone depending on `utlx-core` inherits ICU4J. That
   makes this a precondition for the module-publishing discussion, not just a size win.

   **And the corollary correction:** making C14N/XMLDSig optional saves only **0.73 MB**
   (Santuario's own weight), not 12.9 MB. `docs/features/F11-advanced-security-functions.md:150`
   is still wrong to claim "zero JAR size — all JDK built-in", but it is wrong by 0.73 MB, not
   by thirteen.
2. **The gRPC transport costs ~9.5 MB** (`io/grpc` + its native TLS libs), and the TLS
   bindings ship for linux-x86_64, linux-aarch64, osx-x86_64, osx-aarch64 and windows-x86_64 —
   of which a Linux container uses one and a mesh-terminated deployment uses none. Netty ships
   **twice** (2,583 shaded entries under gRPC, 2,486 under `io/netty` for Ktor).
3. **UTL-X's own code is 5.9% of its own jar.** "Make UTL-X smaller" is a question about
   dependencies, not about our modules — and **eight of the eleven format modules pull zero
   third-party code**. Only yaml (snakeyaml), avro and protobuf bring one.

So for Open-M, where the jar lands in most pods and multiplies, the two subtractions that matter
are:

| candidate | saving | needs |
|---|---|---|
| the leaked ANTLR generator (ICU4J, ST4, treelayout, tool) | **14.4 MB** | *one Gradle exclusion — no seam, no flag, no behaviour change* |
| the gRPC transport as an optional module | ~9.5 MB | a module boundary and a transport decision |

Together ~24 MB of 59.8 MB, about **40%**. Selecting formats is close to noise beside either:
eight of the eleven format modules pull no third-party code at all.

This does not change the plan; it changes the *priority*, and it demotes the seam for the weight
argument specifically. **The largest single win in the jar needs no architecture at all** — it is
a build-configuration fix available today, independent of everything in this document. The seam
remains the right mechanism for formats and editions; it is simply not the first thing to reach
for when the goal is size.

## Steps

Each step is independently committable and must leave the gates in *Verification* green. No step
depends on a later one.

### Step 0a — ServiceLoader under native-image: **ANSWERED 2026-12-15, it works**

The design rested on an untested assumption: no `META-INF/services` file had ever existed in this
repository, so nobody knew whether `ServiceLoader` resolves during a GraalVM image build under
`--no-fallback --strict-image-heap`. A throwaway spike settled it in one sitting — an interface,
two implementations, one service file, and an env-gated print in `Main`:

```
JVM     SPIKE ServiceLoader found 2: [alpha, beta]   exit=0
NATIVE  SPIKE ServiceLoader found 2: [alpha, beta]   exit=0   (image built in 2m 56s)
```

**No extra configuration was needed.** `modules/cli/.../resource-config.json` already carries
`"pattern": "META-INF/services/.*"`, so the service files are preserved into the image and
resolved at build time. The spike was deleted after the measurement; what survives is the fact.

Two consequences:

- the mechanism in *Alternatives* option **A** is viable for the native CLI, not only for the JVM
  artifacts — so the hybrid recommendation stands on evidence rather than on the GraalVM docs
- **Step 2's gate is now a permanent one**: every later step must re-assert that the registry
  resolves *in the native binary*, not only on the JVM. That is the property that can regress
  silently when native config changes.

### Step 0b — lock the behaviour before moving it (do not skip)

The refactor relocates option interpretation. The conformance corpus covers what fixtures exist,
and the first thing to establish is **which option keys are covered at all**.

1. Enumerate every option key read in the six dispatch sites (`TransformationService` ×4,
   `UDMService` ×2) plus `RestApiServer`.
2. For each key, find a conformance fixture that exercises it. Expect holes — `bom`,
   `regionalFormat`, `writeAttributes` and `encoding` are the likely ones.
3. Fill the holes with fixtures **before** touching code. Per AGENTS.md this buys three-strategy
   parity coverage for free, and per EB24 a fixture that walks a path nothing else walks is worth
   more than one that asserts a known answer.

Deliverable: a table of option keys × covering fixture, and new fixtures for the blanks. This is
the step that makes the rest safe, and the one most likely to be skipped under time pressure.

### Step 1 — the contract, with no consumers

`FormatCodec`, `FormatRegistry`, ABI constant, and a test that an empty registry answers `null`
and that `require` produces the exact message. Nothing else changes; nothing uses it yet.

**Step 1b, same commit or the next one: de-keyword the format names** (see *The precondition
nobody had written down* above). Format names become identifiers, `parseFormatSpec` keeps the
string, B74's Tier-2 gate moves to semantic analysis, `FormatType.CUSTOM` goes. This is a
precondition for Step 2 — a codec for a format the lexer cannot tokenise is unreachable — and it
is the one part of this plan that touches the grammar, so it wants the full gate on its own:
4,923 tests, 593 fixtures, and the parity suite, before any codec is written.

### Step 2 — two formats, chosen deliberately

- **`json` first** — the simplest (`prettyPrint`, `writeAttributes`) and the proof that
  `ServiceLoader` resolves on JVM *and* native.
- **`csv` second** — the richest options (`delimiter`, `headers`, `bom`, `regionalFormat`,
  dialect) and therefore the honest test of whether `Map<String, Any>` carries enough.

Each format keeps its existing classes; the codec is a thin adapter next to them
(`formats/json/.../JsonCodec.kt`) plus one `META-INF/services` line. **Additive** — the old
constructors stay, so nothing breaks while the dispatch sites still call them.

Gate: a test asserting `FormatRegistry.codec("json")` is found *through `ServiceLoader`*, not by
direct construction — otherwise the step proves nothing about the mechanism.

### Step 3 — the remaining nine codecs

`xml`, `yaml`, `odata` (Tier 1), then `xsd`, `jsch`, `avro`, `protobuf`, `osch`, `tsch`
(Tier 2, `Kind.SCHEMA`). One commit per format, each with its adapter test. Still additive.

### Step 4 — convert `TransformationService`'s four sites

`parseInput:331`, `parseInputBytes:469`, `serializeOutput:587`, `serializeOutputToBytes:708`
become registry lookups, and the 24 format imports at `:16-39` go. The option-extraction code
moves into the codecs written in Steps 2-3.

**Auto-detection stays in the caller.** `parseInput`'s `"auto"` branch sniffs `<`, `{`/`[`,
`---`, comma-counting — that is a heuristic over *candidates*, not a property of one codec. It
becomes "detect a name, then ask the registry", and must degrade to a clear error when the
detected format is absent rather than falling through to JSON as it does today.

This is the step with real regression risk. It is also where Step 0 pays.

### Step 5 — `modules/daemon`

`rest/RestApiServer.kt` (`:1023`, `:1114`, 23 imports) is a second dispatch that duplicates the
CLI's. Convert it to the registry. Watch for drift found in passing: wherever the daemon and the
CLI disagree about an option default, the registry forces one answer — and **that is a finding to
record, not to smooth over silently.**

### Step 5b — publish the registry, and stop the IDE keeping its own copy

**The seam does not end at the Kotlin boundary.** A JVM `ServiceLoader` is invisible to
TypeScript, and the Theia extension carries **four** independent copies of the format set:

```
theia-extension/.../browser/bundle/transformation-io.ts:163   the data -> schema pairing map
theia-extension/.../browser/language/utlx-language.ts:62,83   the syntax-highlighting list
theia-extension/.../browser/parser/utlx-header-parser.ts:58,63  two regexes with formats inlined
theia-extension/.../common/protocol.ts:31-34   DataFormat / SchemaFormat / Tier1 / Tier2 unions
```

Leave those and a `utlx-plus` build shows **the same dropdown as a lean one** — the IDE offers
xlsx on a daemon that cannot do it, and the failure appears only when the user runs the
transformation.

The daemon already publishes its other registries — `/api/functions`, `/api/operators`,
`/api/usdl/directives` — so the pattern exists and formats are the gap:

```
GET /api/formats
  [ { name, kind, spec, model, binary, aliases }, … ]
```

The extension then fetches once at startup and derives all four lists:

- the Message Contract dropdown from `schemasFor(input)` rather than its own map
- the syntax highlighting and the two header regexes from `names()`
- `DataFormat` / `SchemaFormat` stop being hand-written union types

**Constraint on this step:** the extension cannot be built or verified here — only typechecked
(`npx tsc --noEmit`). So the Kotlin side ships first and the TypeScript change is handed over
with the endpoint already live, rather than developed against a moving target.

Worth doing even if the format set never varies: four hardcoded lists in two languages is how
`xlsx` ended up needing an edit in the header-parser regex in PR #11.

### Step 6 — `stdlib`, and formats become leaves

The four files, in increasing difficulty:

1. `xml/XMLCanonicalizationFunctions.kt` — one call site (`:821`).
2. `serialization/PrettyprintFunctions.kt` — one (`:786`, `CSVParser.parseRows()`).
3. `schema/SchemaSerializationFunctions.kt` — six Tier-2 parser/serializer constructions
   (`:79`, `:147`, `:203`, `:283`, `:338`, `:405`, `:482`, `:560`).
4. `serialization/SerializationFunctions.kt` — the broadest; note `:137` deliberately shares
   `JSONSerializer` with `output json` (B47), so whatever it does must keep going through the
   same codec.

Then delete the nine `implementation(project(":formats:*"))` lines from
`stdlib/build.gradle.kts`. **Gate: `./gradlew :stdlib:compileKotlin` must pass with them gone** —
that is the proof formats are now a leaf layer, and it cannot be argued, only run.

Expect one genuine problem here: stdlib functions that *name* a format as an argument
(`write(value, "xml")`) now fail at runtime in an edition without it. That is correct behaviour
and needs the same message, raised as a `RuntimeError` with a location so the author sees which
call.

### Step 7 — the remaining three CLI files

- `commands/TransformCommand.kt` — `detectFormat:766` (extension allow-list) and the help text
  at `:1225` become `FormatRegistry.names()`, so help stops lying in a lean build.
- `commands/ReplCommand.kt:221`.
- `capture/ConformanceGenerator.kt`.

Also in scope and easy to miss: `engine/transport/HttpTransport.kt:112-121` (format →
Content-Type) and `engine/admin/AdminEndpoint.kt:1427-1432` (data → schema format). Both are
*mappings keyed by format name*, not parser dispatch — the natural home is two more codec
properties (`contentType`, `schemaCounterpart`) rather than a lookup table, but either is
acceptable and neither blocks.

Out of scope, despite matching a grep for `when (format`: `FunctionsCommand`, `LintCommand`,
`ValidateCommand`'s output switches and `analysis/SchemaGenerator` — those select *presentation*
(table/json/text), not a data format.

### Step 8 — per-format native-image metadata

Move each format's reflection/resource needs out of the single shared
`modules/cli/.../reflect-config.json` into `formats/<name>/src/main/resources/META-INF/native-image/…`,
the pattern PR #11 already uses correctly for POI's `.xsb` resources and AWT JNI. Required for
editions: a format that is not in the build must not leave its reflection config behind.

### Step 9 — prove the seam

The step that distinguishes a seam from a refactor:

```bash
# comment out include("formats:csv") in settings.gradle.kts and the cli/daemon dep lines
./gradlew :modules:cli:jar          # must COMPILE
./utlx transform t.utlx in.csv      # must say: format 'csv' is not available in this build
```

If that fails to compile, the seam is not finished. Restore afterwards; this is a probe, not a
configuration to keep. Note it must be proven on the **native** binary too — `ServiceLoader`
resolution is a build-time decision there, so a JVM pass says nothing about it.

### Step 10 — editions, which is then only Gradle

A distribution is a dependency list. No per-edition source, no flavours, no conditional
`include()`. The lean native CLI and a broad `utlxd` differ in `build.gradle.kts` and nothing
else. Layout, artifact names and the unanchored-glob trap: see *Distributions: one module per
edition* above — **anchor the globs first**, or `utlxe-plus-*.jar` silently shadows the base jar. **Record the format set in `./utlx --version` output** so a user can tell which
distribution they have before a script fails.

### Step 11 — optional, later: runtime drop-ins for `utlxd`

A `URLClassLoader` over a plugins directory, strictly additive on top of Steps 1-3, and only for
the JVM artifacts. Three conditions from the proposal, all still standing: refuse while
**EF09 locked mode** is on (`engine/UtlxEngine.kt:34`), check `abi`, and treat the
IDE-vs-native-CLI asymmetry as user-visible. Do not market this as plug-ins for the CLI; the
native image cannot have them.

---

## Risks, and what catches each

| risk | why it is real here | what catches it |
|---|---|---|
| An option's meaning changes while moving | the branches carry the semantics, not the codecs | Step 0's fixtures — nothing else will |
| Native-only breakage | B17 (stripped bundle), B33 (missing locale data → *wrong numbers*, invisible on the JVM) | full conformance suite **against the native binary** |
| `ServiceLoader` not resolved under `--strict-image-heap` / `--no-fallback` | never exercised in this repo; no `META-INF/services` exists today | Step 2's gate, on native |
| Strategy divergence | the compiled path is a second implementation (B48, B63, EB24) | `:modules:engine:test`, 425 parity fixtures; watch the "genuinely COMPILED" floor for silent narrowing |
| Daemon/CLI default drift surfacing as a behaviour change | two dispatches exist today and may already disagree | Step 5; record each as a bug report, do not quietly pick one |
| Help text and allow-lists outliving the formats | `detectFormat`'s extension list and `--help` are hardcoded | Step 7, then Step 9's probe |
| Auto-detect silently choosing an absent format | today it falls through to `"json"` | Step 4 — explicit error, with a test |

---

## Verification

Per step, in this order; a step is not done until all pass.

1. `./gradlew test` — **5123** tests, 0 failures, 0 skipped across 19 modules (measured
   2026-12-04; AGENTS.md's 4923 is older. Largest: stdlib 2382, engine 1072, core 468, cli 212,
   daemon 200 — the daemon figure *includes* IB11's 5 tests). Prefer `test` over `build` while a
   daemon is running: `build` rebuilds `utlxd-*.jar` under the live JVM.
2. `cd conformance-suite && python3 utlx/runners/cli-runner/simple-runner.py` — **593/593**
3. `./gradlew :modules:engine:test` — **1072** including **425** parity fixtures
4. `./gradlew :modules:cli:nativeCompile`, then the **full conformance suite against the native
   binary** — the only thing that would have caught B33
5. `python3 scripts/check-no-pinned-versions.py` and `python3 scripts/check-docs-boundary.py`
   (baseline 25)
6. Steps 6 and 9 additionally: `:stdlib:compileKotlin` with the format deps removed, and the
   one-format-removed probe on **both** JVM and native

Verify the counts before quoting them (AGENTS.md); the figures above are from 2026-11-29/12-04.

## Non-goals

No language-level variant: `%utlx` versioning stays one axis and the grammar does not differ
between editions, only the codec set. No removal of `FormatType`. No new format in this work —
**PR #11 is reviewed on its own terms afterwards**, and the one change to request there
(`strategy/ExecutionStrategy.kt` importing `XlsxSerializer` and special-casing
`FormatType.XLSX`) is exactly what `FormatCodec.binary` replaces.

## Sequencing

1. 1.4.5 to `main`.
2. **Step 0 alone** — fixtures for uncovered options. Useful on its own even if the seam never
   starts, and it is the step whose absence would make the refactor dangerous.
3. Steps 1-3 (additive, low risk, reviewable per format).
4. PR #11 review can proceed in parallel from here; it merges before or after without conflict,
   since Steps 1-3 add files rather than change them.
5. Steps 4-7 (the behaviour-carrying half) in one focused run, not spread across releases — two
   dispatch mechanisms living side by side is worse than either.
6. Steps 8-10 to make editions real; Step 11 only if `utlxd` drop-ins are actually wanted.
