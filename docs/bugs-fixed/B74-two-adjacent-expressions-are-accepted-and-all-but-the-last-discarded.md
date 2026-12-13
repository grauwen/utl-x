# B74: two adjacent expressions are accepted, and all but the last silently discarded

> **B = core/formats/stdlib** — the cause is `modules/core`'s parser.

**Status:** Fixed for Tier-1 outputs — 2026-11-29; **incomplete for Tier-2**, see *What this fix
does not cover* (added 2026-12-13). Shipped in 1.4.5. `main` had the defect too (its content loop was
unchanged), so the fix ships with the 1.4.4 promotion.
**Priority:** Medium. Nothing crashed and no correct program misbehaved, but a malformed one was
accepted in silence and returned a plausible value: `5-3` answered `-3`.
**Component:** `modules/core` — `parser/parser_impl.kt:114` (`parseProgram`, the content-section loop)
**Found:** while merging `docs/language-guide/syntax.md` for the `development` → `main` promotion.
Checking whether hyphens are legal in identifiers — they are — turned up a result the hyphen rule
does not explain.

## Symptom

A transformation body may contain any number of value expressions. The parser accepts them, and
the result is the **last** one:

```
$ utlx -e '1 2'          → 2
$ utlx -e '1 2 3'        → 3
$ utlx -e '"a" "b"'      → b
$ utlx -e 'true false'   → false
$ utlx -e '[1] [2]'      → Error: Array index out of bounds   (parsed as indexing)
```

None of those should parse. Each is two complete expressions with nothing joining them.

## Why it is worth a report rather than a shrug

The reachable form is arithmetic, and it looks right:

```
$ utlx -e '5 - 3'   → 2      correct
$ utlx -e '5-3'     → -3
$ utlx -e '5 -3'    → -3
$ utlx -e '10-4'    → -4
```

`5` is one expression; `-3` is a negative numeric literal, a second. The block returns the second.
So a missing space around `-` does not produce an error — it produces a number, of the right
magnitude and the wrong sign, which is the hardest kind of wrong answer to notice.

## This is NOT the hyphen rule

`docs/language-guide/syntax.md`, *"Hyphens, and why subtraction needs spaces"*, documents that a
hyphen is an identifier character, so `-` only means subtraction when spaced. That rule is
**correct and working**:

```
$ utlx -e 'x-y'                                    → Error: Undefined variable: x-y
$ utlx -e '$input.total-discount'  on {total,discount} → null     (one key, no such key)
$ utlx -e '$input.my-key'          on {"my-key":1}     → 1
$ utlx -e 'let my-var = 10 in my-var'                  → 10
```

Hyphens are legal in both path segments and variable names, and `x-y` is correctly read as a single
identifier. `5-3` is a different matter: `5` cannot begin an identifier, so there is no name to
form, and `5 -3` — with a space before the hyphen — gives the same `-3`, which the hyphen rule
cannot account for at all. The defect is juxtaposition, and `-` is merely the easiest way to reach
it.

## Cause

`parser_impl.kt:114`, in `parseProgram`'s content section:

```kotlin
while (!isAtEnd()) {
    val expr = parseExpression()
    allExpressions.add(expr)

    // B61: accept an explicit `;` or `,` between top-level expressions …
    match(TokenType.SEMICOLON) || match(TokenType.COMMA)
}
```

The loop runs to EOF and the separator is **optional** — `match` returns false without consuming
when there is none, and newlines never reach the parser at all. Everything collected is then
reordered (`let` bindings first, for hoisting) and, when more than one expression remains, wrapped
in `Expression.Block`, which evaluates to its last element.

That is exactly right for the case it was built for:

```
let x = 1
x + 1            → 2      one LetBinding + one value expression
```

and `let x = 1; x + 1` works too, which is what [B61](B61-top-level-let-rejects-the-semicolon-separator-that-blocks-accept.md)
added. The problem is that nothing distinguishes *that* shape from two unrelated values. A `let`
binding must be collected; a bare value must not be, because the language has nowhere to put it.

## The rule this breaks

AGENTS.md, *Language gotchas*:

> **One transformation, one output** — by design. Use orchestration for fan-out.

A body holding two value expressions asks for two outputs and silently gets one. So the fix does
not need a new design decision — the decision exists and the parser does not enforce it.

## The fix

`parseProgram` already splits what the loop gathered, so the check is one condition on a value the
function has in hand:

```kotlin
val letBindings      = allExpressions.filterIsInstance<Expression.LetBinding>()
val otherExpressions = allExpressions.filter { it !is Expression.LetBinding }
```

**More than one non-`LetBinding` expression is a parse error.** Any number of `let` bindings stays
legal, hoisting is unaffected, and B61's `let x = 1  x + 1` and `let x = 1; x + 1` keep working.

### But the check cannot be unconditional — USDL

USDL is a subset of UTL-X, written in a `.utlx` whose declared **input or output is a Tier-2
schema format**: XSD, JSCH, AVRO, PROTO, TSCH, OSCH. Such a body is not a transformation at all —
it is a schema document, and its many top-level `%directive:` constructs are legitimately a
sequence. An unconditional check would have rejected every USDL file in the repository.

So the check is gated on the body not being USDL, read off the header:

```kotlin
val tier2 = setOf(FormatType.XSD, FormatType.JSCH, FormatType.AVRO,
                  FormatType.PROTO, FormatType.TSCH, FormatType.OSCH)
val isUsdlBody = (header.inputs.map { it.second.type } + header.outputs.map { it.second.type })
    .any { it in tier2 }

if (!isUsdlBody && otherExpressions.size > 1) { /* ParseException at otherExpressions[1] */ }
```

**Residual limitation, stated plainly:** a Tier-2 body keeps the old last-wins behaviour. There,
the sequence is the point, so nothing better is available without a separate USDL grammar.

## What this fix does not cover

**Added 2026-12-13**, from a question while designing the format-registry seam: *in execution mode
a Tier-2 format is just a format — it parses to UDM and serialises from UDM like any other. So why
does the parser branch on it at all?*

It is a fair objection, and following it finds a hole.

The gate exempts a body whose **input or output** is Tier-2, because a USDL body is a bare sequence
of top-level `%directive:` pairs and would otherwise be rejected. But "the output is a schema
format" is not the same as "the body is USDL". `input xsd, output json` is an ordinary
transformation that happens to read a schema, and it is exempted for no reason. Measured on 1.4.5:

| body | output | result |
|---|---|---|
| `%namespace: "x"` + `%version: "1.0"` | `json` | `Expected expression` — a bare directive sequence only parses with a Tier-2 output |
| `1 2` | `xsd` | **not caught.** Fails later as *"UDM must be Object type for XSD serialization. Got: Scalar"* |
| `1 2` | `json` | caught, with this report's message |

So the silent-acceptance defect is **still reachable whenever the output is a schema format**. It
does not produce a wrong answer there — it produces a confusing one, two layers down in the
serializer, which is the same "loud error in the wrong place" shape this report was written about.

### Is that a regression this fix introduced? No.

Three checks, all run against 1.4.5:

1. **The change can only reject, never accept.** Before it, every body silently kept the last
   expression; after it, a Tier-1 body with more than one non-`let` top-level expression is a parse
   error. It adds an error and removes no behaviour.
2. **For Tier-2 outputs it changed nothing.** `1 2` with `output xsd` behaves identically before and
   after — parse succeeds, last expression kept, serializer complains. The hole is pre-existing.
3. **The realistic false positive does not occur.** If `function` or `template` declarations counted
   as top-level expressions, any script with a helper plus an output object would now be rejected.
   They do not: `examples/json/00-enterprise-order-to-fulfillment-ticket.utlx` has **three**
   top-level `function` declarations followed by the output object and runs clean.

So this fix is **incomplete, not wrong** — an un-fixed remainder, not a regression. (It does carry a
deliberate breaking change: scripts that previously ran with two adjacent expressions now fail to
parse. That is the fix working, and it is called out in the 1.4.5 release notes.)

### The better test: branch on the body, not on the format

The distinguishing property is visible in the body itself. A top-level expression beginning
`%identifier:` is a directive; a body whose top-level expressions are all directives is USDL.
`%` is otherwise the modulo operator and cannot begin an expression, so the test is unambiguous.

That is strictly better than the format test:

- it needs no Tier-2 set, so the parser stops knowing which formats exist at all
- a schema format the parser has never heard of gets the right behaviour automatically
- `1 2` with `output xsd` becomes an error again, closing the hole above

Note the parser has **two** format-conditional behaviours here, not one — whether a bare directive
sequence parses at all, and whether this check applies. Both key on the same Tier-2 set, and the
body test replaces both. The first is why this cannot simply be deferred to a later phase: it
decides *how to parse the body*, so there is no AST yet to analyse.

Left unfixed here deliberately: the change touches `parseProgram` and the grammar, so it wants its
own gate rather than riding along with a report that is already shipped.

## What this is *not*: the `$s2-1` question

Asked whether `$s2-1` — where input `s2` is declared and `s2-1` is not — was a malformed
definition being silently read as `$s2` minus `1`. It is malformed, but it was **already** being
reported, and B74 never fires on it:

```
$ utlx transform a.utlx --input s2=in.json      # body: { r: $s2-1 }
Error: Undefined variable: s2-1
```

The lexer's identifier loop (`lexer_impl.kt:335`) consumes `-` as an identifier character, so
`$s2-1` is a **single token**. There is no dangling `-1` to become a second expression. The
`-` dispatch that turns `-3` into a negative number only runs when scanning *starts* at `-`,
which is why `5-3` splits and `$s2-1` does not.

A consequence worth knowing: `parser_impl.kt`'s `tryParseHyphenatedInputReference` exists to
reassemble `$a` + `-b` into a declared input name, but because the lexer glues the hyphen first,
the lookahead that calls it (`check(TokenType.MINUS) || ...`) is unreachable for the normal
`$a-b` spelling. It is not wrong, only largely unexercised.

## Verification

| expression | before | after |
|---|---|---|
| `1 2`, `"a" "b"`, `true false` | `2`, `"b"`, `false` | parse error naming the second expression |
| `5-3`, `5 -3`, `10-4` | `-3`, `-3`, `-4` | parse error |
| `{ a: 1 }` `{ b: 2 }`, Tier-1 header | `{"b": 2}` | parse error at the second literal |
| `{ a: 1 }` `{ b: 2 }`, Tier-2 header | parses | **parses** — the USDL gate |
| `5 - 3` | `2` | `2` |
| `$s2-1`, `s2-1` undeclared | `Undefined variable: s2-1` | unchanged |
| `$s2-1`, `s2-1` declared | resolves | unchanged |
| `$input.my-key`, `$input.doc.@content-type` | the key | unchanged |
| `let my-var = 10  { r: my-var }` | `10` | unchanged |
| `let x = 1  x + 1`, `let x = 1; x + 1` | `2` | `2` — B61's forms |

Juxtaposition *inside* an object value (`{ r: 1 2 }`) was always a parse error, so the gap was
only ever at the top level.

### Tests

- `modules/core/.../parser/B74AdjacentExpressionsTest.kt` — the refusals, the diagnostic's
  wording, the Tier-2 gate open **and** the same text refused under a Tier-1 header (which is what
  proves the gate reads the header), and a hyphen in every legal position.
- `conformance-suite/utlx/tests/language/selectors/b74_hyphenated_names.yaml` — hyphenated XML
  elements and attributes, JSON keys, `let` bindings and emitted keys, with spaced subtraction as
  the guard against over-reach.
- `conformance-suite/utlx/tests/multi-input/syntax_colon_hyphenated_names.yaml` — hyphenated input
  declarations, and `s2` alongside `s2-1` so the two stay distinct.

The two fixtures buy TEMPLATE/COPY/COMPILED coverage free via `ConformanceStrategyParityTest`,
which matters because the hyphenated member access and `let` bindings they exercise are rebuilt
from the same AST nodes by the compiled path.

**Coverage note:** before these fixtures, **no conformance fixture used a hyphenated name
anywhere** — which is why a parser change in hyphen territory had nothing to break.

### The hyphen fixture found an unrelated engine bug

`b74_hyphenated_names.yaml` failed `ConformanceStrategyParityTest` on its first run: COPY and
COMPILED answered `null` for `$input.doc.my-elem.@order-id` where TEMPLATE answered `A1`.

**The hyphen was irrelevant.** Decomposition showed `$input.doc.plainelem.@plain`, with no hyphen
anywhere, diverging identically — the real rule is that *any* attribute read from an element
holding only text was broken in the engine. That is
[EB24](EB24-attributes-are-discarded-from-an-xml-element-that-has-text-content.md), fixed
separately; it predates B74 and has nothing to do with it.

Worth recording because the lesson is about fixtures rather than about either bug: this fixture
was written to cover hyphens, and its value turned out to be that it walked
`$a.b.c.@attr` — a shape **no fixture in 592 had ever walked**. The depth-2 attribute read is
deliberately kept in the fixture so the corpus keeps that coverage.
