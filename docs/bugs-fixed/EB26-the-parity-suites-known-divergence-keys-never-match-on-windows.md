# EB26: the parity suite's known-divergence keys never match on Windows

> **EB = `modules/engine`** — the defect is in that module's test suite,
> `ConformanceStrategyParityTest`. No production code is involved.

**Status:** Fixed — 2026-11-30.
**Priority:** Medium. Nothing ships wrong, but `./gradlew :modules:engine:test` fails on Windows
for a reason that has nothing to do with the change under test, and the failure message points
at the wrong thing — it reports a strategy divergence on a fixture that is already recorded as
divergent.
**Component:** `modules/engine` —
`src/test/kotlin/com/glomidco/utlx/engine/strategy/ConformanceStrategyParityTest.kt:287`
**Found:** 2026-11-30, reported by **Eikel1980** while verifying
[PR #11](https://github.com/grauwen/utl-x/pull/11) (xlsx) on Windows. He diagnosed it correctly
and separated it from his own change: *"The parity suite records a known `COPY` output
difference for `datacontract/02_servers_wildcard.yaml`. On Windows, the runner looks up that
fixture using backslashes and misses the recorded exception."* Fixed here rather than in his PR,
because it is unrelated to xlsx and should not wait on a format review.

## Symptom

On Windows, `:modules:engine:test` reports:

```
ConformanceStrategyParityTest > all strategies agree(Fixture) > datacontract\02_servers_wildcard.yaml FAILED
    COPY output differs from TEMPLATE
```

On macOS and Linux the same fixture passes. Nothing about the fixture, the strategies or the
engine differs between the platforms — only the string used to look it up.

The message is actively misleading. It says the strategies disagree, which is **true and
already known**: that fixture is listed in `KNOWN_DIVERGENCES` precisely because COPY produces
different output. What has actually gone wrong is that the suite failed to find its own
exception list.

## Cause

Discovery built the fixture identity with `java.io.File.path`:

```kotlin
// :287 — before
val rel = file.relativeTo(root).path
```

`File.path` uses the **platform** separator. On Windows that yields
`datacontract\02_servers_wildcard.yaml`. The exception list is a source literal with forward
slashes:

```kotlin
// :215
"datacontract/02_servers_wildcard.yaml" to Divergence.COPY_OUTPUT,
```

and the lookup is by that identity:

```kotlin
// :77
val known = KNOWN_DIVERGENCES[fx.path]
```

So on Windows `known` is `null`, the fixture takes the "must agree" branch, and the assertion
fires. The test is correct; the key is unreachable.

**Why only this one map.** `rel` also keys `SKIP_REASONS`, `compiledOk` and `compiledFallback`,
and those are *unaffected* — they are written and read with the same runtime value, so they stay
internally consistent on any platform. `KNOWN_DIVERGENCES` is the only path-keyed collection
whose keys are **source literals**, and there is exactly one live entry, which is why this
surfaced as a single mysterious failure rather than as wholesale breakage.

**Why it stayed hidden.** No CI runs the Kotlin suites — `jvm-and-conformance.yml` is
`workflow_dispatch` — and no maintainer develops on Windows. It took an external contributor
building on Windows to see it, and the misleading message nearly cost him the diagnosis.

## Fix

```kotlin
// :287 — after
val rel = file.relativeTo(root).invariantSeparatorsPath
```

Kotlin's `invariantSeparatorsPath` emits forward slashes on every platform, so the discovered
identity and the source literals agree everywhere. One line.

### A guard, because the failure mode was silence

The separator mismatch is one way a key can fail to match. A typo, a renamed fixture or a moved
category are others, and all of them are **inert**: the entry simply never applies, no test
fails, and the exception quietly stops existing. On Windows that inertness surfaced as a
confusing failure; on macOS it would surface as nothing at all.

Discovery now refuses to proceed if the list names a fixture it did not produce:

```kotlin
val discovered = out.mapTo(mutableSetOf()) { it.path } + SKIP_REASONS.keys
val orphaned = KNOWN_DIVERGENCES.keys - discovered
check(orphaned.isEmpty()) { … }
```

`SKIP_REASONS.keys` is included deliberately: a fixture that is discovered but skipped (bad
YAML, no transformation block, non-deterministic) still *exists*, so an entry naming it is not
stale. Only a key matching nothing at all is an error.

This completes the pair the suite already had. It asserted that a listed fixture which has
**started agreeing** must be delisted (`:82-86`, "delete the entry from KNOWN_DIVERGENCES") so
the baseline cannot rot into a blanket exemption. It did not assert that a listed fixture
**exists**. Both directions now hold, which is what makes the list an inventory rather than a
wish.

## Verification

```
./gradlew :modules:engine:test --tests "*ConformanceStrategyParityTest*"
```

425 fixtures across TEMPLATE, COPY and COMPILED, 0 failures, with
`datacontract/02_servers_wildcard.yaml` recognised as a known divergence as before — the fix
must not change which fixtures are excused, only whether the exclusion is findable.

The guard was proven to fail rather than assumed to work: adding a key for a fixture that does
not exist makes discovery refuse, naming the orphan. A check only ever observed passing has
proved nothing — the same discipline CB15 records.

**Not verified on Windows.** No Windows host is available here, so the fix rests on
`invariantSeparatorsPath`'s contract and on the diagnosis being unambiguous. Confirmation from
the reporter would close that gap, and he is best placed to give it.

## What to take from this

The suite's own header says the baseline "is not an exemption: a fixture that starts diverging
fails, and a fixture here that *stops* diverging also fails, so a fix cannot land without the
list shrinking." That reasoning was sound and the implementation honoured it — in one direction.
**A keyed exception list needs three invariants, not two:** entries must still diverge, entries
that stop diverging must be removed, and entries must *name something real*. The third is the
one that looks too obvious to write down, and it is the one that failed.
