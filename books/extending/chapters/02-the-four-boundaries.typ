#import "_helpers.typ": verify, keypoint, planned

= The Four Boundaries

Ask where the boundary is for adding a format and the question slides around, because there is
no single boundary. There are four, they are crossed by different work, and — the part that
makes the question feel slippery — they differ in *how permanent the crossing is*. One of them
can be moved per distribution. Two of them are forever. One of them should not exist at all.

#table(
  columns: (auto, 1fr, auto),
  align: (left, left, center),
  [*Boundary*], [*What it governs*], [*Per-distribution?*],
  [1. UDM], [the only contract a format must satisfy], [no — universal],
  [2. the codec seam], [whether this build can read the bytes], [*yes*],
  [3. the language surface], [whether `parseCsv` and `%logicalType` exist], [no — the union],
  [4. the host dispatch], [which code knows format names], [should not exist],
)

== Boundary 1 — UDM, and nothing else

Chapter 1 made the claim; here is the consequence for cost. Crossing this boundary means
writing a parser that returns UDM and a serializer that consumes it. That is the irreducible
work of a format, it is bounded by the format's own complexity rather than by UTL-X, and it is
the only part of the job that a format author can estimate from the specification they are
implementing.

It is also the only boundary with no policy attached. Nobody has to approve a parser's
existence; it either produces correct UDM or it does not, and the test suites say which.

== Boundary 2 — the codec seam

#planned[
  *Planned, not built.* This section describes a design that has been specified and not yet
  implemented. Read it as the intended shape, and check the release notes before depending on
  any of it.
]

Today there is no seam. A format is wired into the hosts by name, in `when` blocks behind
unconditional imports, which means removing one from the build is a *compile error* rather than
a missing feature. Nothing in the system can express the sentence "this distribution does not
have xlsx". That absence is precisely what the seam is for.

The intended mechanism is a `FormatCodec` interface in `modules/core`, implementations
registered through `META-INF/services`, and a registry that answers by name. The mechanism is
chosen so that the same code works in both worlds that matter: GraalVM resolves service files
during the image build, and the JVM resolves them from the classpath at startup. One design,
two deployment models, no branching.

The part of the seam that readers will actually meet is the failure message, and it is specified
rather than incidental:

```
format 'xlsx' is not available in this build
```

Not a `ClassNotFoundException`, and never a silent fall-back to JSON. It names the format and it
names the *build*, because under a seam the same script can work in an IDE and fail on a lean
command-line binary, and the error has to tell the author which half of that they are looking
at.

== Boundary 3 — the language surface

This is the boundary that surprises people, and the one worth reading twice. A format can arrive
without touching the language. Historically, almost none have.

=== Functions

Of the callable names UTL-X ships, forty-three are format-named:

#table(
  columns: (auto, auto, 1fr),
  align: (left, center, left),
  [*Format*], [*Names*], [*Examples*],
  [`xml`], [15], [`parseXml`, `renderXml`, `prettyPrintXML`, `escapeXML`, `signXML`, `verifyXMLSignature`],
  [`json`], [12], [`parseJson`, `renderJson`, `canonicalizeJSON`, `canonicalJSONHash`, `validateJsonPatch`],
  [`yaml`], [4], [`parseYaml`, `renderYaml`, `prettyPrintYAML`, `udmToYAML`],
  [`csv`], [4], [`parseCsv`, `renderCsv`, `prettyPrintCSV`, `compactCSV`],
  [`odata`], [3], [`parseOdata`, `renderOdata`, `odataJson`],
  [`avro` `xsd` `proto`], [2 each], [`parseAvroSchema` / `renderAvroSchema`, and the same pair for the others],
  [`tsch` `osch`], [*0*], [— nothing],
)

So the honest baseline for a new format is *two to four new callable names*: a parse/render pair,
usually a prettyprint/compact pair. `xml` and `json` are outliers for a good reason —
canonicalization and XML signatures are real capabilities of those formats, not boilerplate —
and that is itself the pattern to expect. A format with its own ecosystem brings its own verbs.

The two formats with zero functions, `tsch` and `osch`, are the proof that zero is *possible*:
both are usable in an `input` or `output` header and unreachable from script code. That is a
coherent choice, but it is a reduced format, and a reader should make it deliberately rather
than discover it later.

A function is registered with a `@UTLXFunction` annotation carrying its description, arity,
category and examples, plus a `register("name", Impl::fn)` line in `StandardLibrary`. The
annotation is what the build-time catalogue and the IDE read; the registration is what the
interpreter resolves against. Both halves are required, and a function with only one of them is
a bug that a catalogue test will find.

#verify("./utlx functions --format json")[
  Prints the catalogue as JSON, one entry per callable name. Count the entries for the current
  total; filter for format names to reproduce the table above. The catalogue is generated from
  the annotations, so it is the authority — not this page.
]

=== Schema vocabulary

The reassuring half. A format with its own metadata standard — Avro's logical types, protobuf's
field numbers, a spreadsheet's sheet geometry — does not strain USDL, because USDL was built
with this axis in mind. Its directive set includes a dedicated *format-specific* tier, and
`%fieldNumber`, `%logicalType`, `%precision` and `%scale` are already in it, grouped in the
source by the formats that need them.

Further: USDL's format-compatibility table already carries entries for formats that have no
implementation in the tree at all — OpenAPI, GraphQL, SQL, Parquet, Thrift, Cap'n Proto,
FlatBuffers among them, each with tier-support percentages and notes. The vocabulary axis is
deliberately ahead of the codec axis. Adding a format there is a table entry and, if the format
needs them, a few directives: additive work on a mechanism that exists.

=== Why this boundary cannot be per-distribution

A callable name is a promise. It appears in the catalogue, in IDE completion, in the function
reference, and in a `%utlx` version commitment. If a lean distribution dropped `parseCsv`, then a
script that uses it would fail with *unknown function* — a language error, in a build where the
language was supposed to be the same.

#keypoint[
  *The language is the union; the distribution is a subset of the codecs.*
]

Which settles a question that comes up whenever editions are discussed: a build whose *language*
is a subset is not an edition, it is a fork wearing a build flag. The format-named functions must
therefore depend on the registry rather than on their format module, so that the catalogue is
identical in every build and a missing format fails as a missing *format*, inside `parseCsv`,
with a location — never as a missing function.

== Boundary 4 — the host dispatch, which should not exist

Format names are hardcoded in eleven places today: four in the CLI's transformation service, two
in its UDM service, two in the daemon's REST layer, one each in the transform command and the
REPL, and — easy to miss — one inside the standard library itself, where the generic
`parse(data, format)` and `render(value, format)` functions carry their own `when` chain over
format names.

Each of those sites does more than look up a class: it interprets that format's options before
constructing anything, deciding what `delimiter`, `headers`, `bom`, `regionalFormat`,
`writeAttributes` and `encoding` mean. That is why the seam is a refactor rather than a lookup
swap, and why the knowledge has to move into the codecs, where it belonged.

For a contributor today, this is the boundary that will consume your afternoon, and knowing it
exists in advance is most of the benefit of this chapter. For a contributor after the seam, it
is a historical note.

== What a format costs, in four lines

#table(
  columns: (auto, 1fr, auto),
  align: (left, left, center),
  [*Step*], [*Work*], [*Scope*],
  [1], [a codec: parse and serialize against UDM, plus a service entry], [selectable per build],
  [2], [optionally 2–4 stdlib functions: catalogue entries, a `%utlx` gate decision, docs],
    [*permanent, every build*],
  [3], [optionally a format-compatibility row and format-specific USDL directives],
    [*permanent*],
  [4], [per-format native-image metadata, so the base still compiles ahead of time],
    [selectable per build],
)

Only steps 1 and 4 are a packaging decision. Steps 2 and 3 are language commitments, and they
outlive the distribution that motivated them.

== Aside: the boundary that is not about formats at all

Readers arrive at this book wanting a smaller deployment and assume formats are the lever. They
are not, and the measurement is worth printing because it redirects the effort.

The engine jar is 63.1 MB on disk: 33,850 entries, 59.8 MB of compressed payload, 153 MB
unpacked. Grouped by what ships it:

#table(
  columns: (1fr, auto, auto),
  align: (left, right, right),
  [*What*], [*Compressed*], [*Share*],
  [ICU4J (`com/ibm`)], [12.9 MB], [21.5%],
  [Google libraries (protobuf, Guava)], [6.2 MB], [10.4%],
  [gRPC's bundled native TLS libraries], [5.2 MB], [8.7%],
  [gRPC itself, with its shaded Netty], [4.3 MB], [7.3%],
  [*UTL-X's own code*], [*3.5 MB*], [*5.9%*],
  [Netty again, this time Ktor's copy], [3.1 MB], [5.2%],
  [Ktor], [2.8 MB], [4.7%],
  [Kotlin reflection], [2.7 MB], [4.4%],
)

Three things in that table deserve a sentence each.

*UTL-X is six per cent of its own jar.* Anything framed as "make UTL-X smaller" is a question
about dependencies, not about our modules.

*The largest single payload is used by nothing at runtime.* ICU4J is a fifth of the jar, and no
UTL-X source file references it. It is pulled in by the *ANTLR generator tool*, which uses ICU
for Unicode property escapes while *generating* a parser — and Gradle's `antlr` plugin places
that generator on the runtime classpath, so the tool, its template engine, its tree-layout
library and ICU all ship in every artifact. The part that is genuinely needed, `antlr4-runtime`,
is 0.27 MB and references ICU nowhere. Fourteen and a half megabytes, twenty-four per cent of the
payload, removable by one line of build configuration with no behavioural change at all.

This is the book's own cautionary tale, and it is left in deliberately. An earlier draft of this
chapter attributed ICU4J to the XML-signature functions, because a dependency on Apache Santuario
sat one line away in the standard library's build file and the story was plausible. It was wrong:
Santuario contains no reference to ICU — zero, verified by scanning every byte of the jar — and
is itself 0.73 MB. The real answer came from one command, and the lesson is the one this book
tries to practise everywhere: *measure the artifact, do not reason about the build file.*

#verify("./gradlew :modules:engine:dependencyInsight --dependency icu4j --configuration runtimeClasspath")[
  Prints the resolution path. Anything else — reading build files, grepping imports, asking a
  model — is a hypothesis.
]

*Netty ships twice and TLS ships five times.* The gRPC transport brings its own shaded Netty
alongside Ktor's, and its native TLS bindings are packaged for Linux x86-64, Linux ARM64,
macOS x86-64, macOS ARM64 and Windows — of which a Linux container uses exactly one, and a
deployment that terminates TLS at the mesh uses none.

So for a deployment that scales to many replicas, two subtractions dominate everything formats
could offer:

#table(
  columns: (1fr, auto, 1fr),
  align: (left, right, left),
  [*Candidate*], [*Saving*], [*Needs*],
  [the leaked ANTLR generator — ICU4J, ST4, treelayout, tool], [\~14.4 MB],
    [one build-configuration exclusion; nothing else],
  [the gRPC transport as an optional module], [\~9.5 MB],
    [a module boundary, and a transport decision],
)

Together roughly 24 MB of a 59.8 MB payload — about forty per cent — against which selecting
formats is close to noise: eight of the eleven format modules pull *no* third-party code at all,
and only YAML, Avro and protobuf bring a dependency.

#verify("unzip -v modules/engine/build/libs/utlxe-*.jar")[
  Column three is the *compressed* size — what actually ships. `unzip -l` shows uncompressed
  sizes and will overstate every number in the table above by roughly two and a half times.
]

None of this argues against the seam. It argues that the seam is the mechanism, and that the
first things to put behind it may not be formats.

== The two sentences to remember

#keypoint[
  *Adding a codec is a packaging change. Adding a function is a language change.*

  The first can differ between distributions; the second cannot.
]
