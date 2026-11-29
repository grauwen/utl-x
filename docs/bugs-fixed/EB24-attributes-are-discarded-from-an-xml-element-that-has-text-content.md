# EB24: attributes are discarded from an XML element that has text content

> **EB = `modules/engine`** — the cause is the compiled path's `RuntimeOps`, shared by COPY and
> COMPILED. The interpreter was correct throughout.

**Status:** Fixed — 2026-11-29, on `development`.
**Priority:** High. `$input.order.line.@id` is an everyday XML idiom and it answered `null` in the
engine while answering the attribute from the CLI. Nothing errored, so a transformation tested with
`utlx transform` could ship and then silently drop data under `utlxe`.
**Component:** `modules/engine` — `strategy/compiled/RuntimeOps.kt:216` (`unwrapXmlTextNode`)
**Found:** 2026-11-29, by `ConformanceStrategyParityTest`, from a fixture added for an unrelated
reason — [B74](B74-two-adjacent-expressions-are-accepted-and-all-but-the-last-discarded.md)'s
hyphenated-name coverage.

## Symptom

For `<doc top="T"><item id="A1" kind="first">v</item></doc>`:

| expression | TEMPLATE (CLI) | COPY | COMPILED (engine default) |
|---|---|---|---|
| `$input.doc.@top` | `"T"` | `"T"` | `"T"` |
| `$input.doc.item` | `"v"` | `"v"` | `"v"` |
| `$input.doc.item.@id` | `"A1"` | **`null`** | **`null`** |
| `$input.doc.item.@kind` | `"first"` | **`null`** | **`null`** |
| `$input.doc.nested.deep.@id` | `"D1"` | **`null`** | **`null`** |

This is the **B63 direction reversed and the B48 shape repeated**: a silent, strategy-dependent
`null` where the loud answer was correct.

## Cause

Every property step in the compiled path ends in `unwrapXmlTextNode`, which exists for a good
reason: an XML parser represents `<item>v</item>` as `UDM.Object({_text: Scalar("v")})`, and
without unwrapping, `upper($input.doc.item)` would receive an object. The interpreter does the
same in `unwrapTextNode` — with one more condition:

```kotlin
// modules/core/.../interpreter/interpreter.kt:814
val nonXmlnsAttributes = udm.attributes.filterKeys { !it.startsWith("xmlns") && it != "xmlns" }
if (udm.properties.size == 1 && udm.properties.containsKey("_text") && nonXmlnsAttributes.isEmpty()) {
    udm.properties["_text"]!!
} else {
    udm
}
```

The engine's copy had only the first two clauses:

```kotlin
// modules/engine/.../compiled/RuntimeOps.kt:216 — before
if (value is UDM.Object && value.properties.size == 1 && value.properties.containsKey("_text")) {
    return value.properties["_text"] ?: value
}
```

So `<item id="A1">v</item>` — one `_text` property, and attributes — was unwrapped to the bare
`Scalar("v")`. **The attribute map went with the discarded wrapper.** The next step, `.@id`,
then called `getAttribute` on a `UDM.Scalar`, whose `else` branch returns null:

```kotlin
fun getAttribute(target: UDM, name: String): UDM = when (target) {
    is UDM.Object -> UDM.Scalar(target.attributes[name])
    else -> UDM.Scalar.nullValue()        // <-- arrives here
}
```

The `@` handling was never at fault, and neither was the parser. By the time the attribute was
asked for it no longer existed. That is why the symptom is `null` rather than an error: reading an
absent attribute is legitimately null, so the code could not tell the difference between "no such
attribute" and "the attributes were thrown away two steps ago".

The function's own comment claimed **"same behavior as the interpreter's unwrapTextNode()"**. That
comment is the defect's best disguise: it asserts the invariant that was broken, so a reader
checking for drift finds a reassurance instead of a difference.

## Why depth is what hid it

`$input.doc.@top` works. `doc` has element children, so `properties.size == 1` is false, so it is
never unwrapped and its attributes survive. The defect requires an attribute read from an element
holding **only text** — which in practice means one element step further down.

At the time of the fix the conformance corpus had **eight** attribute accesses, and every one was
`$input.<root>.@attr`:

```
depth>=2 attribute accesses in the corpus: 1   (the B74 fixture, just added)
depth-1   attribute accesses in the corpus: 8
```

So `ConformanceStrategyParityTest` ran 423 fixtures across three strategies and had nothing to
disagree about, because no fixture in 592 ever walked `$a.b.c.@attr`. The suite was working; the
corpus had a hole in exactly the shape of the bug.

It surfaced because a fixture added for **hyphenated names** happened to read
`$input.doc.my-elem.@order-id`. The hyphen was irrelevant — decomposition showed
`$input.doc.plainelem.@plain`, with no hyphen anywhere, diverging identically. This is the parity
suite's designed payoff: a fixture's *purpose* does not matter, only that it walks a path nothing
else walks.

## Fix

Port the missing clause, including the `xmlns` filtering:

```kotlin
if (value is UDM.Object && value.properties.size == 1 && value.properties.containsKey("_text")) {
    val nonXmlnsAttributes = value.attributes.filterKeys { !it.startsWith("xmlns") && it != "xmlns" }
    if (nonXmlnsAttributes.isEmpty()) {
        return value.properties["_text"] ?: value
    }
}
return value
```

`xmlns` must be filtered rather than testing `attributes.isEmpty()`: a namespace declaration is
not data, and counting it would keep every namespaced text element wrapped, changing the shape of
`<e xmlns="urn:x">text</e>` in output. The interpreter has always filtered it; the port matches.

### The worry that did not materialise

Keeping the wrapper means `$input.doc.item` now returns a `UDM.Object` where it previously returned
a `Scalar`, so `{ r: $input.doc.item }` could plausibly have started emitting `{"_text": "v"}`
instead of `"v"`. It does not — the serializers collapse a text-only object — and TEMPLATE has
behaved this way all along, which is the strongest evidence available that the shape is handled.
`text content still reads as a scalar, attributes or not` pins it in both positions.

## Verification

```
./gradlew :modules:engine:test --tests "*EB24*"     7 tests, 0 failures
```

`modules/engine/.../strategy/EB24AttributeOnTextElementTest.kt` asserts all three strategies agree
on: an attribute on a text-only element at depth 2 and depth 3, a second attribute on the same
element, the depth-1 case that always worked, text still reading as a scalar with and without
attributes, the `xmlns` exemption, and a genuinely missing attribute still being `null`.

**The corpus hole is closed independently of that test.**
`conformance-suite/utlx/tests/language/selectors/b74_hyphenated_names.yaml` keeps a depth-2
attribute read, so `ConformanceStrategyParityTest` now covers the shape even if the hand-written
test is someday deleted — which matters, because the hole is what let a High-priority defect sit in
the engine's default strategy unnoticed.

## What to take from this

AGENTS.md says semantics live in two places and a core fix usually needs both. EB24 is the
converse and the sharper case: **nothing was changed in core at all.** The two implementations were
never the same, and the copy carried a comment saying they were. A duplicated routine needs a test
that holds the two to one answer — as B73 now does for the seven interpreter-owned stdlib
functions — not a comment claiming they match.
