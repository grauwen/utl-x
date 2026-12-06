#import "_helpers.typ": verify, keypoint

= Formats Are Not Special

The question this book exists to answer is narrow and practical: *what is a format in UTL-X, and
what does it cost to add one?* Everything else here follows from the answer, so it is worth
stating in one sentence before any code appears.

#keypoint[
  *A format in UTL-X is a pair of total functions between bytes and the Universal Data Model.*
  Nothing more is required of it, and nothing less will do.
]

That is not a simplification for the introduction. It is the whole contract, it holds for all
eleven formats in the tree, and it is the reason the rest of the system does not need to know
how many formats exist.

== One hub, not N² converters

Integration tools usually grow converters. With four formats you need twelve directed
conversions; with eleven you need a hundred and ten. Nobody writes a hundred and ten converters,
so in practice such tools grow a favourite format and convert through it by accident, and the
accidental hub leaks its own quirks into every path that passes through.

UTL-X makes the hub explicit. Every parser produces one model, every serializer consumes that
same model, and transformation logic is written against the model rather than against any
format. Eleven formats therefore cost eleven parsers and eleven serializers — twenty-two pieces
of work, not a hundred and ten — and a twelfth format costs two more.

The model is the Universal Data Model, UDM, defined in
`modules/core/.../udm/udm_core.kt`. A UDM value is an object, an array, a scalar, or null, with
objects carrying both properties and attributes — the one concession to the XML family, and the
reason an XML document survives a round trip through the model with its attributes intact.

What matters for a format author is what UDM *is not*. It is not XML with a JSON hat on; it is
not a DOM; it is not the runtime value type the interpreter evaluates (that is `RuntimeValue`,
a separate thing, and a format never needs to touch it). UDM is the narrow waist of the system,
and a format sits entirely on one side of it.

== The consequence: a format cannot change the language

Because the waist is narrow, a format has no way to reach past it. A new format cannot

- add syntax, because the parser in `modules/core` never sees format-specific text;
- change selector semantics, because selectors walk UDM, not your document;
- affect the three execution strategies — TEMPLATE, COPY and COMPILED — because all three
  consume UDM and never learn where it came from;
- alter how another format behaves, because the only thing two formats share is the model
  between them.

This is why "adding a format" is a smaller act than it sounds, and it is the first thing a
reader should take from this book. The alarming-sounding question *does a new format destabilise
the language?* has a short answer: it cannot.

The question that *does* need care is the opposite one — what a format adds *around* the waist:
functions, schema vocabulary, dependencies, and jar weight. Those are the subject of
Chapter 2, and they are where the real cost lives.

== The eleven, in two tiers

#table(
  columns: (auto, auto, 1fr),
  align: (left, left, left),
  [*Tier*], [*Formats*], [*What the body of a transformation means*],
  [Tier 1 — data], [`xml` `json` `csv` `yaml` `odata`],
  [A document. The transformation maps data to data.],
  [Tier 2 — schema], [`xsd` `jsch` `avro` `proto` `tsch` `osch`],
  [A *schema*. The UDM holds USDL, and a Tier-2 `input` means the body is USDL rather than a
   transformation.],
)

Five plus six is eleven, and the split is not cosmetic: a Tier-2 format parses a schema document
into USDL — the Universal Schema Definition Language — which is itself represented as UDM. So
the contract from the first page of this chapter holds for both tiers without amendment. A
Tier-2 parser still returns UDM; what differs is the *shape* of the UDM it returns, and the fact
that a human reading it sees `%types` and `%namespace` rather than invoice lines.

#verify("ls formats/ && ls formats/*/src/main/kotlin")[
  The tree is the authority on which formats exist. At the time of writing, eleven directories,
  five of them Tier 1. A twelfth may well exist by the time you read this — `xlsx` is in review
  — which is exactly why this book quotes commands rather than lists.
]

== Three constraints that shape every decision in this book

A reader who understands the UDM contract still needs to know why the design around it looks the
way it does. Three facts about how UTL-X is deployed constrain everything that follows, and all
three are external to the language.

*The base must always compile under GraalVM.* The `utlx` CLI is compiled ahead of time to a
native binary with `--no-fallback` and `--strict-image-heap`. A native image is a *closed world*:
every class that will ever run must be reachable at build time. This is not a preference to be
traded away for flexibility — it is the property that gives the CLI its startup time, and the
base is required to keep it. Any extension mechanism that works only by loading code at runtime
is therefore, by construction, not available to the CLI. Chapter 7 treats this as a ladder with
three rungs rather than a yes-or-no question.

*Format demand is growing, not stable.* UTL-X Guard brings a civil set of content-inspection
formats, and its defence sibling adds further standards on top. Planning for "a new format
occasionally" would be planning for the wrong system; the right assumption is that the format
count doubles and that most of the new ones live outside this repository.

*Weight multiplies.* The engine ships inside containers that scale horizontally — in Open-M
deployments, into most pods. A megabyte in the jar is a megabyte in every replica, pulled on
every cold start. This makes a question that is usually an afterthought — "what is actually in
the jar?" — load-bearing for the architecture. Chapter 2 answers it with measurements, and the
answer is not the one most people guess.

== What this book does not cover

The language itself, which is the subject of _UTL-X: One Language, All Formats_; deployment,
which the `UTLXe on Azure` book covers; and mapping theory, which belongs to
_Many to One: The Theory of N:1 Data Mapping_. This book assumes you can read a transformation
and have built the project at least once.

It also does not teach Kotlin. The examples are small and conventional, and a reader fluent in
any statically typed language will follow them, but the formats are Kotlin and so is the model.
