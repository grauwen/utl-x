# B74: two adjacent expressions are accepted, and all but the last silently discarded

> **B = core/formats/stdlib** — the cause is `modules/core`'s parser.

**Status:** Open — found 2026-11-29.
**Priority:** Medium. Nothing crashes and no correct program misbehaves, but a malformed one is
accepted in silence and returns a plausible value. `5-3` answers `-3`.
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

## Fix sketch

After the collection loop, `parseProgram` already splits what it gathered:

```kotlin
val letBindings     = allExpressions.filterIsInstance<Expression.LetBinding>()
val otherExpressions = allExpressions.filter { it !is Expression.LetBinding }
```

so the check is one condition on a value the function already has: **more than one
non-`LetBinding` expression is a parse error.** Any number of `let` bindings stays legal, hoisting
is unaffected, and `let x = 1  x + 1` keeps working.

The error should name the second expression's location and say what is missing, because the likely
cause is a typo rather than a misunderstanding — something like *"unexpected second expression; a
transformation body produces one value. Did you mean `-` as subtraction? Write it spaced: `5 - 3`."*

Two things to check before committing to that shape:

- whether any fixture or example in the corpus has two top-level value expressions today. If one
  does, it is relying on all but the last being discarded, which is worth seeing;
- whether the `[1] [2]` case reaches the same code path, since it is currently parsed as an index
  rather than juxtaposition and may need the postfix parser to refuse it separately.

## Verification

Not fixed yet. When it is, the fixture should pin both the refusals and the shapes that must keep
parsing, since the risk in this change is over-reach:

| expression | expected |
|---|---|
| `1 2`, `"a" "b"`, `true false`, `5-3`, `5 -3` | parse error naming the second expression |
| `5 - 3` | `2` |
| `x-y` | `Undefined variable: x-y` — the hyphen rule, unchanged |
| `$input.total-discount` | `null` — one key |
| `let x = 1  x + 1`, `let x = 1; x + 1` | `2` — B61's forms, unchanged |

A conformance fixture buys cross-strategy coverage for free (`ConformanceStrategyParityTest`
auto-discovers the corpus), which matters here because the fix is in the parser and therefore
shared by all three strategies — but a fixture is the only thing that would catch the interpreter
and the compiled path disagreeing about the refusal.
