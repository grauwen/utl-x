# B76: CSV writes the internal UDM representation into a cell

> **B = core/formats/stdlib.** The cause is `formats/csv`'s serializer. Nothing in the CLI, the
> engine or the parser is involved.

**Status:** **Fixed** — 2026-12-17, by option A below: a non-scalar reaching a cell is now a
`CSVSerializeException` naming the kind and the column, instead of a data-class dump.
**Priority:** High. Not because it crashes — because it does not. A transformation whose output
cannot be expressed in CSV produces a **syntactically valid CSV file**, **exit code 0**, and a
cell containing a Kotlin data-class dump. Every downstream consumer accepts it.
**Component:** `formats/csv` —
`src/main/kotlin/.../csv_serializer.kt`, `extractValue` and `extractRuntimeValue`
**Found:** 2026-12-14, while testing a `cat order.xml | utlx --to csv` one-liner for a release
announcement. The demo was dropped; the defect is older than the demo.
**Affects:** `main` and `development` alike, and therefore **released 1.4.5 and 1.3.1**. The line
predates the `org.apache.utlx` → `com.glomidco.utlx` rename (`c557858d`), so it has been there
essentially since the serializer was written.

## Symptom

```
$ cat order.xml
<order id="A-1"><customer>Acme</customer><total>42.50</total></order>

$ utlx transform identity.utlx order.xml        # %utlx 1.0 / input xml / output csv / $input
order
"Object(properties={customer=Object(properties={_text=Scalar(value=Acme)}, attributes={}, name=customer, metadata={}), total=Object(properties={_text=Scalar(value=42.50)}, …)"

$ echo $?
0
```

Arrays take the same path:

```
%utlx 1.0 / input json / output csv / [{ id: 1, tags: ["a","b"] }]

id,tags
1,"Array(elements=[Scalar(value=a), Scalar(value=b)])"
```

A **flat** object is correct, which is why this has gone unnoticed:

```
[{ id: 1, name: "Acme" }]   ->   id,name
                                 1,Acme
```

**The output is well-formed CSV.** Read it back and the garbage returns as a quoted string:

```
$ utlx transform back-to-json.utlx bad.csv
[ { "order": "Object(properties={customer=Object(properties={_text=Scalar(value=Acme)}, …" } ]
```

So there is no error anywhere in the chain — not at write time, not at read time, not in the exit
code. A pipeline ingests `Object(properties={…})` as if it were a value.

## Cause

One branch, in two functions:

```kotlin
// csv_serializer.kt — extractValue(udm: UDM?): String
is UDM.Scalar   -> …
is UDM.DateTime -> udm.toISOString()
else            -> udm.toString()      // ← UDM.Object and UDM.Array land here
```

```kotlin
// the RuntimeValue twin has the identical hole
is RuntimeValue.UDMValue -> extractValue(value.udm)
else                     -> value.toString()
```

`UDM.Object` and `UDM.Array` are Kotlin data classes, so `toString()` emits the generated
structural dump. The `else` was written as a defensive fallback for an unexpected type; what
actually reaches it is the **ordinary, expected** case of a non-scalar cell value.

CSV is a flat, two-dimensional format. A nested value has no representation in it. The serializer
has no branch that says so, so the fallback answers instead.

## Why it stayed hidden

The corpus exercises CSV output with flat rows — which is the shape CSV is *for*, so the fixtures
are reasonable. Nothing drives a nested value into a CSV cell, because nobody writing a
transformation deliberately asks for one. It surfaces through the **identity transform**
(`$input` with `output csv`) and through `--to csv`, where the author never chose the shape at
all: the input decides it.

That is the same lesson as EB24 — the corpus covered the sensible paths, and the defect lived in
the shape nobody writes on purpose.

## Fix

The code change is small; the decision is which behaviour is right. Three candidates:

| option | result | verdict |
|---|---|---|
| **A — fail** | `Error: CSV cannot represent a nested value at column 'order'. Flatten it in the transformation, or choose a different output format.` | **recommended** — the only one that cannot silently mislead |
| **B — flatten** | `order.customer,order.total` with dotted paths | a *feature*, not a fix; needs a design (collisions, arrays, depth limits) and an option to switch it on |
| **C — embed JSON** | the cell contains `{"customer":"Acme",…}` | a real CSV convention, but it silently changes the data model and would need to be opt-in |

**A was taken; B is left as a possible feature.** The `else -> toString()` branch is gone from
**both** functions — `extractValue` and `extractRuntimeValue` — because fixing one would move the
defect to whichever path the caller happens to take. Both now call one shared `nestedValueMessage`
so the two messages cannot drift, and the column name is threaded in from the four call sites that
know it:

```kotlin
else -> throw CSVSerializeException(nestedValueMessage(udm, column))
```

`CSVSerializeException` is new and mirrors `YAMLSerializeException`; before this the serializer had
no serialize-side error at all, which is precisely why anything unexpected fell through to
`toString()`.

What a user sees now:

```
$ utlx transform identity.utlx order.xml
Error: Error serializing output: CSV cannot represent a nested object at column 'order'.
Flatten it in the transformation (select the fields you want as columns), or choose a
different output format.
$ echo $?
1
```

## Verification

`formats/csv/src/test/kotlin/.../B76NestedValueTest.kt` — five tests, and the set is chosen so
that no single wrong fix passes them all:

| test | holds |
|---|---|
| a flat object still serializes | the fix is not "reject everything" |
| nested **object** refused | names the kind *and* the column |
| nested **array** refused | the other half of the `else` branch |
| the identity-transform shape | `output csv` over `$input` — how a user meets this without asking |
| **no internal representation can reach the output** | vacuity guard: asserts the output never contains `properties=` or `Scalar(value=`, so a future `toString()` fallback is caught even if the exception type changes |

```
./gradlew :formats:csv:test --tests "*B76*"   5 passed
./gradlew build                               4205 tests re-run, 0 failures
                                              formats/csv 44 -> 49 tests
conformance corpus (JVM)                      593/593
./gradlew :modules:cli:nativeCompile          SUCCESS, 3m 43s
  native binary, nested object                same error, exit 1
  native binary, flat object                  correct output
conformance corpus (NATIVE binary)            593/593
UTLXe engine suite (stdio-proto)              49/49, 18 skipped
```

The native run is not ceremony here: the CSV serializer runs inside the engine as well as the
CLI, and **B17** and **B33** are both cases where a format behaved differently once compiled
ahead of time while the JVM stayed green.

**The corpus was unaffected — and that is the finding, not a relief.** This is a behaviour change:
anything relying on the old output would now fail. Nothing did, because no fixture ever drove a
nested value into a CSV cell. The defect was not merely untested; it was unreachable from the
corpus, exactly as *Why it stayed hidden* predicts.

## What to take from this

**A defensive `else` branch is a decision, not a safety net.** This one reads as "handle the
unexpected", but the unexpected case was ordinary and the handling was to print a debug
representation into user data. An `else` that cannot state what it is handling is better written
as an error — the cost of being wrong in the loud direction is a message; the cost of being wrong
in the quiet direction is this.
