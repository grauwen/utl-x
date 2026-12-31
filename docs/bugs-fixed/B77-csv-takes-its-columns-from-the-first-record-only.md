# B77: CSV takes its columns from the first record only

> **B = core/formats/stdlib** — the defect is in `formats/csv`, in both of the
> serializer's two value paths.

**Status:** Fixed — 2026-12-29
**Priority:** High for a silent-data-loss defect, low in blast radius today. Output is
well-formed CSV and the exit code is 0, so nothing downstream can detect it. It bites only when
records in one array disagree about their keys — but that is the normal shape of JSON and XML
data, and it is the *only* shape that matters once flattening exists (see
*What this unblocked*).
**Component:** `formats/csv` —
`src/main/kotlin/formats/csv/com/glomidco/utlx/formats/csv/csv_serializer.kt`,
`serializeArray` and `serializeRuntimeArray` (line numbers below are as they stood before the
fix, which moved them)
**Found:** 2026-12-23, while deciding whether `output csv` should enable flattening by default
([F35](../features/F35-flattening-nested-values-for-csv.md)). The question "what columns would
flatten produce?" led to the existing answer for ordinary keys, which turned out to be wrong.

## Symptom

An array of objects is written using **only the first element's keys as the header**. Any key
that appears later and not in the first record is dropped without a word.

```bash
$ cat t.utlx
%utlx 1.0
input json
output csv
---
$input

$ cat a.json
[{"id":1,"a":"x"},{"id":2,"a":"y","b":"EXTRA"}]

$ utlx transform t.utlx a.json
id,a
1,x
2,y
$ echo $?
0
```

`b` is gone. No error, no warning, no non-zero exit.

**The same data in the other order keeps it**, which is what makes this a defect rather than a
convention:

```bash
$ cat b.json
[{"id":1,"a":"x","b":"PRESENT"},{"id":2,"a":"y"}]

$ utlx transform t.utlx b.json
id,a,b
1,x,PRESENT
2,y,
```

So the column set — and therefore which values survive at all — depends on **record order**, not
on the data. Reordering the input silently changes the content of the output.

## Cause

The header is read off `first`, and every record is then projected onto exactly those keys:

```kotlin
// csv_serializer.kt:181-200 — the UDM path
private fun serializeArray(array: UDM.Array, writer: Writer) {
    if (array.isEmpty()) return
    val first = array.elements.first()
    when (first) {
        is UDM.Object -> {
            val headers = first.keys().toList()            // :189  record 1 decides the columns
            if (includeHeaders) writeRow(writer, headers)
            array.elements.forEach { element ->
                if (element is UDM.Object) {
                    val values = headers.map { extractValue(element.get(it), it) }   // :197
                    writeRow(writer, values)
                }
            }
        }
```

`element.get(it)` returns `null` for a key the record does not have, and `extractValue` opens
with `null -> ""` (`:307`), so a *missing* key degrades to an empty cell. That half is fine and
is what CSV should do. The broken half has no code at all: nothing ever looks at a key that is
absent from `headers`, so an *extra* key is not written, not counted and not reported.

**Both value paths have it.** `serializeRuntimeArray:227-246` is the same function over
`RuntimeValue`:

```kotlin
val headers = first.properties.keys.toList()                                  // :235
… headers.map { extractRuntimeValue(element.properties[it], it) }             // :243
```

This matters because of the split AGENTS.md warns about: the UDM path serves the interpreter and
the CLI, the `RuntimeValue` path serves the compiled strategy and the engine. Here they agree —
both are wrong in the same way — so unlike B48 or B63 there is no strategy divergence to chase,
and **a fix must change both or it will create one.**

Verified by driving the serializer directly on both paths with the record-2-has-an-extra-key
fixture above; each returned `id,a` / `1,x` / `2,y`.

## Why it stayed hidden

The failure writes nothing. There is no malformed row, no ragged line count, no diagnostic and
no exit code to assert against — the output is valid CSV that simply contains less than it
should. A fixture catches this only if it was written for this shape *and* asserts the full
expected text, so the 36 conformance fixtures that produce CSV output say nothing about it
either way.

It is also undocumented. `docs/csv/csv.md` specifies `headers`/`includeHeaders` as a *row*
toggle (`:239` — "Include header row (default: true)") and documents explicit
`headers: [...]`, but nowhere states which keys become columns when the header is derived.
There is therefore no documented contract that first-record-wins satisfies — it is an artefact
of reading `first`, not a decision anyone recorded.

The explicit forms are unaffected: `{headers: [...], rows: [...]}` (`:101`, `:146`) and a
configured `headers:` list name their own columns and never consult record 1.

## Fix

The header is the **union of every record's keys, in first-seen order**, in both functions:

```kotlin
// serializeArray — the UDM path
val headers = array.elements
    .filterIsInstance<UDM.Object>()
    .flatMap { it.keys() }
    .distinct()

// serializeRuntimeArray — the RuntimeValue path
val headers = array.elements
    .filterIsInstance<RuntimeValue.ObjectValue>()
    .flatMap { it.properties.keys }
    .distinct()
```

Three properties, each chosen rather than fallen into:

- **First-seen order, not sorted.** Record 1's columns keep their existing positions and new ones
  are appended after them, so any output that was already uniform is byte-identical. Sorting
  would have silently rewritten the column order of every CSV the project produces.
- **`distinct()`, so a key shared by several records yields one column.** Without it the common
  case — every record having the same keys — would emit each column once per record.
- **`filterIsInstance`, so a non-object element contributes no columns.** This mirrors the row
  loop, which already skips non-objects (`if (element is UDM.Object)`). Before the fix the
  question could not arise, because only `first` was ever inspected.

The projection at `:197` / `:243` needed no change: a record lacking a column already yields an
empty cell through `extractValue`'s `null -> ""`, so every row still has the same field count.

**Both paths were changed together**, per *Cause*. Fixing one would have converted a consistent
bug into a strategy-dependent one, which is the B48 failure mode and strictly worse.

### What was deliberately not done

- **Not made an error.** Keeping first-record-wins and refusing an unknown key was the
  alternative, on B76's principle that silence is the defect. It is wrong here: unlike a nested
  value, an extra scalar key has an obvious and lossless CSV representation, so refusing it would
  be a limitation rather than honesty.
- **Not made lazy.** The union walks the array a second time. The serializer already
  materialises the whole document, so this costs nothing today — but it is a real consideration
  for the streaming ambitions in [F35](../features/F35-flattening-nested-values-for-csv.md), and
  that document now says so rather than assuming union semantics were free.
- **`headers: [...]` and `{headers: [...], rows: [...]}` untouched.** They name their own columns
  and never consulted record 1.

## Verification

Run on 2026-12-29 against the fix.

| check | result |
|---|---|
| `./gradlew :formats:csv:test` | **58 tests, 0 failures** (was 49 — B77 adds 9) |
| `./gradlew :stdlib:test` | 2382 tests, **1 pre-existing failure**, see below |
| `./gradlew :modules:engine:test` | **1072 tests, 0 failures**, incl. `ConformanceStrategyParityTest` **425/425** |
| `cd conformance-suite && python3 utlx/runners/cli-runner/simple-runner.py` | **593/593, 100%** |
| `:modules:cli:nativeCompile`, then the same corpus with `--utlx-cli <native>` | built in 8m 40s; **593/593, 100%** |
| `python3 scripts/check-docs-boundary.py` | ok, broken links 25 (baseline 25) |

### Native was run, not reasoned about

The fix is pure Kotlin collection code with no reflection and no resource loading, so there was a
good argument that native could not differ. B33 is the reason that argument is not enough: a
missing locale resource produced *wrong numbers* in the native binary while the JVM stayed green,
and only the corpus against the real binary caught it. So the binary was rebuilt and the symptom
checked on it directly:

```
$ utlx transform ex.utlx ex.json      # native, late key on record 2
id,a,b
1,x,
2,y,late

$ utlx transform ex.utlx rev.json     # native, the records reversed
id,a,b
2,y,late
1,x,
```

Both orders carry `late`, which is the property this bug was about, followed by the full corpus at
593/593.

### Why the engine suite is the load-bearing one

`:modules:engine:test` is the check that matters most here and it is not optional: the
`RuntimeValue` path this fix changes **is** the compiled strategy's, and
`ConformanceStrategyParityTest` runs all 425 corpus fixtures through TEMPLATE, COPY and COMPILED.
A one-sided fix would have shown up here as a divergence. The B73 control
(`B73InterpreterAndStdlibAgreeTest`, 2 tests) also passes.

`:stdlib:test` is included because `renderCsv`
(`SerializationFunctions.kt:450`) and `render(obj, "csv")` (`:620`) route through this same
serializer, so stdlib inherits the behaviour change.

### The tests were proven to fail, not merely observed passing

With the fix stashed and the serializer pristine, `B77HeaderUnionTest` reports **6 of 9 failing**.
The three that still pass are guards rather than detectors, and the distinction is worth
recording:

| test | against the bug |
|---|---|
| late key becomes a column — UDM | **fails** |
| late key becomes a column — RuntimeValue | **fails** |
| reordering records does not change which values are written | **fails** |
| new columns appended in first-seen order | **fails** |
| `headers: false` still writes no header row | **fails** |
| a non-object element contributes no columns | **fails** |
| both value paths produce the same CSV | *passes* — both paths were **equally** wrong, so this is a divergence guard, not a defect detector |
| a uniform array is unchanged | *passes* — regression guard for the first-seen-order property |
| a key shared by several records appears once | *passes* — guards `distinct()` |

A check only ever observed passing has proved nothing, which is the discipline CB15 and EB26
record. The parity test passing against the buggy code is the most informative line in the table:
it is exactly why this bug produced no strategy divergence to notice.

### The one stdlib failure is not this change

`RichDateFunctionsTest.testAgeNotYetBirthday` fails, and it is a rotted time-bomb assertion
unrelated to CSV:

```kotlin
val futurebirthDate = UDM.DateTime(Instant.parse("1995-12-25T00:00:00Z"))
assertTrue((result.value as Double) >= 29.0 && (result.value as Double) <= 30.0)
```

On 2026-12-29 that age is **31**, so the hardcoded window has expired; the test's own name is also
no longer true, since 25 December has already passed this year. **Proven independent**: with the
CSV fix stashed and the serializer pristine, the same single failure occurs (61 tests, 1 failure).
Worth filing separately — the repository has no report about date-dependent test assertions, and
this one will keep failing until the window is replaced by a relative computation.

## What this unblocked

[F35](../features/F35-flattening-nested-values-for-csv.md) asks whether selecting CSV output
should enable flattening by default. **This bug was the reason to say no** — not anything about
flattening itself, which is why it was worth separating.

Flattening turns nested structure into keys, so uneven nesting becomes uneven keys. Under
first-record-wins:

```json
[{"id":1,"cust":{"name":"A"}},
 {"id":2,"cust":{"name":"B","vip":true}}]
```

would have yielded `id,cust.name` and dropped `cust.vip` in silence, where that input stops with
B76's error today. A flatten-by-default built on first-record-wins would therefore have
*converted a loud failure into a quiet one*, on precisely the inputs most likely to hit it —
uneven JSON and XML. [B47](B47-renderjson-and-object-rebuilds-drop-xml-attributes.md) is the precedent worth
weighing: XML attributes went missing with no error on a path a user relied on, and the reporter
of [issue #10](https://github.com/grauwen/utl-x/issues/10) was keeping a Java step in production
solely because of it. B47's cause was `renderJson` never reading `attributes` rather than any
default, so it is not the same bug — but it is the same lesson about what silent loss costs, and
it is the reason a lossy CSV default deserves more suspicion than it looks like it needs.

Note that the hazard belonged to the *default*, not to flattening. An author who writes
`flatten: true` has opted into whatever the header derivation does; everyone receiving it unasked
has not.

**With the union in place that mode is gone**: the same input now yields `id,cust.name,cust.vip`
whichever record carries the deeper nesting, so the column set no longer depends on record order
and flattening can no longer lose a field by arriving late. The flatten-by-default question is
therefore reopened on its remaining merits — collisions, arrays, round-trip asymmetry and column
explosion, none of which this fix touches.

## Documentation

`docs/csv/csv.md` gained a **"Which keys become columns"** section. The rule was undocumented
before — the file specified `headers`/`includeHeaders` as a row toggle and the explicit
`headers: [...]` form, but never said which keys become columns when the header is derived. So
first-record-wins satisfied no documented contract; it was an artefact of reading `first`.

The example there is a complete program and its output was produced by running it, not written by
hand.

## Follow-up

1. **A corpus fixture for the uneven-key shape.** Nothing in 593 walks it — which is why a defect
   this blunt survived. Per the EB24 lesson the useful question is not whether a fixture asserts
   the right answer but whether it walks a path nothing else walks, and this is such a path.
   Adding one also buys cross-strategy coverage free, since
   `ConformanceStrategyParityTest` auto-discovers the corpus.
2. **`RichDateFunctionsTest.testAgeNotYetBirthday`** — file the rotted assertion above.
3. **Reopen the flatten-by-default question** in
   [F35](../features/F35-flattening-nested-values-for-csv.md). It was blocked on this bug and the
   block is now lifted; with a header that is stable against record order, flatten-by-default
   loses the silent-loss mode that ruled it out.
