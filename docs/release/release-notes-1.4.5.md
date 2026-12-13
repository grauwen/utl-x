# UTL-X 1.4.5 — Release Notes

**Released 2026-12-13.** Written as the work landed so the behaviour changes are not
reconstructed from commit messages later; the counts were verified against a real run before
publishing. Binaries and jars: [the v1.4.5 release](https://github.com/grauwen/utl-x/releases/tag/v1.4.5).

**A stdlib and tooling release.** Where [1.4.2](release-notes-1.4.2.md) fixed what the first real
deployment exposed, this fixes what *measuring the function catalogue* exposed: a library that
could not describe itself accurately. Of 724 callable names, 36 worked but were undocumented, 11
were documented but uncallable, 9 were documented twice, and 1 was documented but unparseable.

> **Why 1.4.5 and not 1.5.0.** Three of the changes below are breaking, which semver would make a
> minor bump. The version line is capped at 1.4.x while `main` is on 1.3.x — see
> *Version ceiling* in [the release plan](version-release-plan.md). So the number does not warn
> you; this section does.

## Three behaviour changes to read before upgrading

### `findIndex` and `findLastIndex` answer `null`, not `-1`

[B73](../bugs-fixed/B73-the-interpreter-reimplements-seven-stdlib-functions-and-findindex-disagrees.md)

```utlx
findIndex([1, 2, 3], x => x > 100)      // was -1 on the CLI, null in the engine; now null in both
findIndex([1, 2, 3], x => x > 100) ?? -1  // the old value, if you want it
```

The two execution strategies **disagreed**: the CLI's interpreter answered `-1` while the engine's
compiled path answered `null`, for the same script. So a transformation verified at the prompt could
behave differently in production. `null` is the house convention — `indexOf`, `lastIndexOf` and
`find` all answer `null` — and it composes: `?? -1` recovers the old value, whereas recovering
`null` from `-1` needs a comparison and searches twice.

**If you test for "not found":** `findIndex(…) >= 0` and `== -1` need to become `!= null`, or add
`?? -1` to keep the old shape. Nothing in this repository relied on `-1`.

### `concat` is strings only

[B71](../bugs-fixed/B71-concat-was-four-operations-behind-one-name.md)

```utlx
concat("ORD-", 42)        // "ORD-42"   unchanged — 68 of 70 call sites looked like this
concat(42, 58)            // "4258"     was 100
concat([1,2], [3,4])      // error, naming arrayConcat
```

One function was performing four unrelated operations, dispatching on its first argument's type —
including **adding numbers**, so `concat(42, 58)` returned `100`. In XPath and XSLT, which
`docs/comparison/vs-xslt.md` maps `concat()` straight onto, the answer is `"4258"`.

The other three operations already had names, and the errors now name them:

| was | now |
|---|---|
| `concat([1,2], [3,4])` | `arrayConcat([1,2], [3,4])` — new, named for the existing `binaryConcat` |
| `concat({"a":1}, {"b":2})` | `merge(…)` |
| `concat(42, 58)` | `sum(…)` if you wanted arithmetic |

### Two adjacent expressions are now a parse error

[B74](../bugs-fixed/B74-two-adjacent-expressions-are-accepted-and-all-but-the-last-discarded.md)

```utlx
5 - 3        // 2        correct, unchanged
5-3          // was -3,  now a parse error
1 2 3        // was 3,   now a parse error
"a" "b"      // was "b", now a parse error
```

A transformation body could contain any number of value expressions; the parser took the **last**
and discarded the rest in silence. The reachable form is arithmetic without spaces: `5-3` is not a
subtraction — the lexer reads `5` and `-3`, two complete expressions — so it answered **-3**, a
plausible number that is not the one you asked for.

Any number of `let` bindings is still legal, so `let x = 1  x + 1` and `let x = 1; x + 1` keep
working. The check is also **deliberately skipped for USDL**: a body whose declared input or
output is a Tier-2 schema format (XSD, JSCH, AVRO, PROTO, TSCH, OSCH) is a schema document, and its
many top-level directives are legitimately a sequence.

**If a script stops parsing on this release,** it was already not doing what it looked like it was
doing. The fix is almost always a missing operator or a stray line.

## New functions

| name | what it does |
|---|---|
| `arrayConcat(a, b, …)` | joins arrays, keeping duplicates — unlike `union`, which de-duplicates |
| `parseIntOr(text, fallback)` | parses, returning the fallback instead of throwing |
| `parseDateOr(text, fallback, pattern?)` | the same for dates, yielding a typed date |
| `conditional(cond, then, else)` | the function form of the conditional |

`parseIntOr`/`parseDateOr` fill a real gap: `parseInt` throws, and a thrown error cannot be caught
in UTL-X — `parseInt(x) ?? 0` and `coalesce(parseInt(x), 0)` both fail — so for a column that is
mostly numeric with the occasional `"N/A"`, the fallback has to be part of the call.

`conditional` replaces a registration of `if` that was **never reachable**: `if` is a keyword the
parser claims, so `if(c, a, b)` had always been a parse error
([B70](../bugs-fixed/B70-the-catalogue-advertised-if-which-the-parser-can-never-reach.md)). Note it
evaluates both branches, since they are arguments — use the `if (c) a else b` syntax when a branch
must not run.

## The catalogue now describes the library

[B68](../bugs-fixed/B68-working-functions-are-absent-from-the-catalogue.md) ·
[B69](../bugs-fixed/B69-one-name-several-signatures-in-the-catalogue.md) ·
[B72](../bugs-fixed/B72-contains-searched-for-empty-text-when-given-null.md)

`utlx functions info <name>` is generated from `@UTLXFunction` annotations, while `register(…)` is
what makes a name callable. Nothing compared the two lists, and they had drifted both ways. Now:
every callable name is listed, every listed name is callable *and* parses, and no name is listed
twice — four invariants, each mutation-proven, so the catalogue is a control rather than a
document.

QName functions are also spelled consistently: `createQName`, `resolveQName`, `matchesQName`
(TIBCO BusinessWorks' spelling, and what the reference already documented). The old
lower-case-n spellings remain callable as deprecated aliases.

## Correctness

### XML attributes below the root survive COPY and COMPILED

[EB24](../bugs-fixed/EB24-attributes-are-discarded-from-an-xml-element-that-has-text-content.md)

For `<doc top="T"><item id="A1">v</item></doc>`:

| expression | before (COPY / COMPILED) | now |
|---|---|---|
| `$input.doc.@top` | `"T"` | `"T"` |
| `$input.doc.item.@id` | **`null`** | `"A1"` |
| `$input.doc.nested.deep.@id` | **`null`** | `"D1"` |

An element carrying both text and attributes was unwrapped to its text, taking the attributes with
it — but only below the root, and only on the two strategies the **engine** runs. The CLI was
right, so a transformation verified at the prompt lost attributes in production. This is the B63
direction reversed and the B48 shape repeated: a silent, strategy-dependent `null` where the loud
answer was correct.

It survived 423 passing parity fixtures because every attribute access in the corpus was
`$input.<root>.@attr` — the one depth that happens to work. The fixture that exposed it was added
for an unrelated reason.

## Smaller artifacts

[B75](../bugs-fixed/B75-the-antlr-toolchain-ships-in-every-jar-and-nothing-uses-it.md)

| jar | before | now |
|---|---|---|
| `cli-X.Y.Z.jar` | ~36.3 MB | **20.6 MB** |
| `utlxe-X.Y.Z.jar` | 63.1 MB | **47.3 MB** |
| `utlxd-X.Y.Z.jar` | 46.7 MB | **30.9 MB** |

Every jar carried the ANTLR generator toolchain — ICU4J, ST4, treelayout and the tool itself,
14.7 MB — that no code could reach. The grammar it was configured for had never been generated
(it sits in the Maven source layout, which Gradle's plugin does not read), nothing imports
`org.antlr`, and the UTL-X and UDM parsers are both hand-written. GraalVM's reachability analysis
had already excluded all of it, which is why the native binary is unchanged at ~86 MB.

Nothing was removed from the product: same functions, same behaviour, 4,923 tests and 593
conformance fixtures green before and after.

### The engine ships its own launcher

[EB25](../bugs-fixed/EB25-the-engines-gc-policy-reaches-the-container-and-nothing-else.md)

`utlxe`, `utlxe.bat` and `utlxe.ps1` at the repository root, plus generated launchers under
`modules/engine/scripts/`, so the engine starts the same way the CLI does. They set the heap and
collector the engine is actually tuned for — `UTLXE_HEAP_SIZE` (3072m) and ZGC — which a bare
`java -jar` does not: that gets G1 and a quarter of host RAM, so the heap backpressure the engine
is designed around cannot be reproduced locally. `-XX:+UseContainerSupport` is deliberately *not*
set: it is Linux-only, and a macOS or Windows JVM refuses to start with it.

## Tooling

[CB14](../bugs-fixed/CB14-a-release-version-written-down-in-eleven-places.md) ·
[EB23](../bugs-fixed/EB23-utlxe-version-reports-a-build-two-releases-old.md)

A release version was written down in eleven places besides `build.gradle.kts`, and they disagreed:
the REPL said `v1.0.0`, `utlxe --version` said 1.4.0 on a 1.4.4 jar, `/api/health` said 1.4.0 while
serving 1.4.4, and the four launcher scripts were pinned to `cli-1.4.4.jar` — so cutting this
release would have left them running the *previous* build, silently.

All of them now read `Implementation-Version` from the jar manifest, which every module already
stamped. `scripts/check-no-pinned-versions.py` fails the build on a reintroduction; this defect had
already been fixed twice (EB19, CB08) without anything stopping the third.

[CB15](../bugs-fixed/CB15-the-pinned-jar-check-looked-in-three-directories-and-the-defect-lived-in-seven.md)
then widened that guard, which had been watching three directories while the defect lived in seven.
It found 31 pinned jar filenames across 19 files — including a test script that could not run at
all after a version bump, and two conformance runners starting a daemon from a path that no longer
existed. A version bump now touches a handful of files instead of dozens.

[EB26](../bugs-fixed/EB26-the-parity-suites-known-divergence-keys-never-match-on-windows.md)
fixes `:modules:engine:test` on **Windows**, where the parity suite looked up its own
known-divergence list with backslashes and missed every entry, failing on a fixture that is
recorded as divergent on purpose. Reported and correctly diagnosed by **Eikel1980** while verifying
an unrelated contribution — no maintainer develops on Windows, and no CI runs the Kotlin suites, so
nothing else would have caught it.

## Upgrade notes

- `%utlx 1.0` scripts are unaffected unless they test `findIndex`/`findLastIndex` for `-1`, call
  `concat` on arrays, objects or numbers, or contain two adjacent expressions (B74) — the last of
  which was never doing what it looked like.
- **Output can change for the better.** A transformation that reads an XML attribute below the root
  returned `null` on the engine before this release and returns the attribute now (EB24). If
  anything downstream compensated for the missing value, it will need unwinding.
- **Run `scripts/check-no-pinned-versions.py` before tagging**, or the launcher scripts will need
  regenerating after the bump.
