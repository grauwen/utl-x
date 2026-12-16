# How modularity binds: the four times

**Written 2026-12-13**, from the question *"is it something that needs to be linked at compile
time? Like the list for the lexer, tokenizer, parser is put together at compile time?"*

Short answer: **yes, today — and that is the whole defect.** Everything optional in UTL-X is
bound by the Kotlin compiler, which is the one binding time that can never be undone later.
This note explains the four times a dependency can bind, which one each artifact is entitled to,
and the single rule that follows.

It is the conceptual frame for [`../plans/format-registry-seam-plan.md`](../plans/format-registry-seam-plan.md),
which is the execution plan for one application of it.

---

## The four binding times

| # | time | what is decided | can it vary per distribution? |
|---|---|---|---|
| **1** | **source compile** (`kotlinc`) | what the code *names* | **no — never** |
| **2** | **assembly** (Gradle `jar` / shadow) | which class files land in the artifact | yes, *if* nothing bound at 1 |
| **3a** | **JVM startup** (classpath scan) | what `ServiceLoader` finds on the classpath | yes, per deployment, no rebuild |
| **3b** | **native-image build** (GraalVM) | the same scan, run during the image build and frozen in | yes, per image |
| **4** | **runtime** (a `URLClassLoader` over a plugins dir) | what is dropped in after startup | yes — JVM only, never native |

**Time 1 is the trap.** `GrpcTransport(engine, …)` and `"xlsx" -> XlsxParser(…)` are names the
compiler resolves. If the class is not on the compile classpath, compilation fails — so the
module can never be absent from *any* build, no matter what Gradle does at time 2. Everything
later is a choice; time 1 is a commitment.

### The rule

> **Nothing optional may bind at time 1.** Each artifact then takes the latest time its platform
> allows: the native CLI binds at **3b**, the engine and daemon jars at **3a**, and `utlxd` may
> additionally allow **4**.

The same mechanism serves all of them, which is why there is no branching: `ServiceLoader` is
resolved by GraalVM during the image build and by the JVM at startup. One design, three
deployment models.

## Why the lexer is the worst instance

The question named it exactly. Today the set of formats is a compile-time constant in
`modules/core` — the module every other module depends on:

```kotlin
// token_types.kt     a keyword map, compiled into core
"xml" to TokenType.XML,  "json" to TokenType.JSON,  …
// ast_nodes.kt       an enum, compiled into core
enum class FormatType { AUTO, XML, JSON, CSV, YAML, CUSTOM, XSD, … }
// parser_impl.kt     a when-chain over those token types
match(TokenType.XML) -> FormatType.XML
```

So the grammar's notion of "which formats exist" binds at time 1, in the deepest module in the
tree. That is not a style problem. It means a format the core was not compiled against **cannot
be named in a header at all** — the lexer will not tokenise it.

The cure is not a cleverer registry. It is that **the grammar stops having a notion of formats**:
a format name becomes an ordinary identifier, the parser keeps the string, and which names are
*available* is answered after parsing. The grammar must stay identical in every distribution —
otherwise the same script tokenises differently in different builds, and the language has forked.

## The same disease in three places

Formats are the loudest case, not the only one. All three bind at time 1 today:

| enhancement | where it binds now | the name that must stay valid everywhere | what may be absent |
|---|---|---|---|
| **format** | `FormatType`/lexer in core; `"xlsx" ->` in cli and engine | the format name in a header | the codec |
| **transport** | `GrpcTransport(…)` in `engine/Main.kt` (5 lines, 1 file) | the `--mode` value | the transport |
| **function family** | `register("signXML", …)` in `StandardLibrary` | the function name in the catalogue | the implementation |

### The union property is the hard part, not the plumbing

For each of the three, a lean build must **still know the name** and must fail with *"not
available in this build"* — never with "unknown". Otherwise the distribution has changed the
language, which is the thing we refuse to do.

- **Formats** — settled: the name always parses; the registry answers at runtime.
- **Transports** — easy: `--mode grpc` on a build without it is a startup error naming the build.
- **Functions** — *not* solved today, and this is the subtle one. `StandardLibrary.getFunction`
  returns `null` for a missing name, which the interpreter reports as an unknown function. So an
  optional crypto pack would make `signXML` **unknown** in a lean build rather than unavailable,
  and the 726-name catalogue would differ per edition. The stdlib needs the same split the
  formats get: **catalogue = the union, implementations = the subset.**

That asymmetry is why function packs are the last of the three to attempt, not the first.

## Order of work

**Revised 2026-12-13.** An earlier version of this note put *transports* first, on cost grounds:
`GrpcTransport` is named in one consumer (`Main.kt`, five lines) behind ~9.5 MB of dependencies,
and `TransportServer` already exists. That reasoning was incomplete. A transport has **no options
map, no binary-ness, no tiers and no grammar** — formats have all four — so a transport pilot
teaches almost nothing that transfers to the hard case.

What it would have bought is one thing, and it is existential:

```
$ find . -path '*/META-INF/services/*' -not -path '*/build/*'
(nothing)
```

**No service file exists anywhere in this repository.** The whole design rests on `ServiceLoader`
resolving during a GraalVM image build under `--no-fallback --strict-image-heap`, and that has
never been tried here. If it does not work, the design is wrong.

So:

0. **Spike the mechanism — one day, throwaway.** One trivial interface, one implementation, one
   `META-INF/services` entry, `:modules:cli:nativeCompile`, and check the binary resolves it. This
   answers the only question that can invalidate everything else, and it costs nothing to discard.
1. **Formats — the real work**, and the one with external drivers (xlsx, Guard). Ten files, the
   grammar change, and the Step 0 fixture coverage.
2. **Transports — a later cleanup**, once the pattern is known good: still one file, still ~9.5 MB.
3. **Function packs — last.** Blocked on giving the stdlib a union catalogue, which is a language
   commitment rather than a packaging change.

## Files stay at the edge; the contract is bytes

**Decided 2026-12-13.** A codec's contract takes **bytes**, never a `File`. File handling differs
across Linux, macOS and Windows, and a per-format file entry point drags that difference into the
core for the sake of one format.

It is also already how the CLI works — it resolves the path and hands over bytes, for every
format:

```kotlin
// modules/cli/.../TransformCommand.kt:399-403
TransformationService.InputData(
    content = file.readText(charsetHint),
    bytes   = file.readBytes(),
```

And the engine never has a file at all: input arrives over HTTP, stdio-proto or gRPC as bytes, so
a file-based entry point would be unusable there by construction. PR #11's
`InputData(xlsxFile: File? = null)` — with `@JvmOverloads` to keep Java and .NET callers linking
— is therefore redundant with the existing `bytes` field and should go.

**The cost, stated rather than discovered:** POI's `OPCPackage.open(File)` can stream from disk
while `open(InputStream)` buffers the whole workbook. A large spreadsheet will sit in memory,
which matters in a 2 GiB container. If that ever bites, the answer is a **streaming contract for
every format**, not a `File` for one — the same reason function packs cannot be extended by
dropping files somewhere.

## What this is not

Not plug-ins for the CLI. The native image is closed-world by construction: time 4 does not exist
there, and that is deliberate — it is what buys the sub-10 ms start. Runtime drop-ins are a
`utlxd` capability at most, and must be described that way or the asymmetry becomes a support
problem.

Not a second language. Editions differ in which *implementations* are present. The grammar, the
catalogue and the `%utlx` version are identical in every build. **The language is the union; the
distribution is a subset.**
