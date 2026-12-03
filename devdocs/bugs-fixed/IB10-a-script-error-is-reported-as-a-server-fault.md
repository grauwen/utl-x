# IB10: a script error is reported as a server fault

> **IB = the IDE and the `utlxd` daemon**, which do not ship on `main` — hence `devdocs/`.
> The defect is in the daemon's REST layer, not in the interpreter that raised the error.

**Status:** Fixed and verified at runtime — 2026-12-02. Compiled, jar rebuilt, daemon
restarted, original request replayed — see *Verification*.
**Priority:** Medium. No wrong output and nothing crashes, but every author mistake looks like a
server failure: an eighty-line stack trace at `ERROR` in the console and `HTTP 500` to the IDE,
for what is usually a typo. It trains the reader to ignore `ERROR`, which is the real cost.
**Component:** `modules/daemon` — `rest/RestApiServer.kt`, the `/api/execute` and
`/api/execute-multipart` handlers
**Found:** 2026-12-02, from a live session. A multipart request named an input the script did
not declare; the console produced the full Netty/Ktor/coroutine stack under
`ERROR c.g.utlx.daemon.rest.RestApiServer - Multipart execution error`.

## Symptom

```
20:51:12.397 ERROR c.g.utlx.daemon.rest.RestApiServer - Multipart execution error
com.glomidco.utlx.core.interpreter.RuntimeError: Undefined variable: enterprise-order
        at com.glomidco.utlx.core.interpreter.Environment.get(interpreter.kt:116)
        … 80 further frames through TransformationService, Ktor, Netty and the coroutine machinery
```

and `HTTP 500 Internal Server Error` with `error: "Execution failed: Undefined variable: …"`.

The input name was simply wrong. Nothing in the daemon, the engine or the interpreter
malfunctioned — the script referenced `$enterprise-order` and no such input was supplied. The
correct answer is a `400` and one line.

## Cause

**The handler already made the right distinction; one exception type sat in the wrong bucket.**
Both handlers were written as:

```kotlin
} catch (e: IllegalStateException) {
    // Parse or compile errors - return as BadRequest
    logger.debug("Parse/compile error", e)     // quiet, no spam
    call.respond(HttpStatusCode.BadRequest, …)
} catch (e: Exception) {
    logger.error("Execution error", e)          // loud, full stack
    call.respond(HttpStatusCode.InternalServerError, …)
}
```

So *parse* failures were already treated as the author's problem, logged at `debug`, and
answered `400`. But runtime failures are declared as

```kotlin
// modules/core/.../interpreter/interpreter.kt:147
class RuntimeError(message: String, val location: Location? = null) : Exception(message)
```

— a plain `Exception`, **not** an `IllegalStateException`. So every `RuntimeError` fell through to
the generic branch and was reported as a server fault. `RuntimeError` is never caught
specifically anywhere in `RestApiServer.kt`; there are 13 `logger.error(…, e)` sites and 14
`InternalServerError` responses, and this class of mistake reaches the worst of them.

**A second, smaller point — and narrower than it first looks.** The generic branch answered with
`e.message`, which discards whatever `Location` the interpreter attached:

```kotlin
// modules/core/.../interpreter/interpreter.kt:147-155
class RuntimeError(message: String, val location: Location? = null) : Exception(message) {
    override fun toString(): String =
        if (location != null) "Runtime error at ${'$'}{location.line}:${'$'}{location.column}: ${'$'}message"
        else "Runtime error: ${'$'}message"
}
```

**But this bug's own symptom carries no location to lose.** `Environment.get` (`interpreter.kt:112`)
throws `RuntimeError("Undefined variable: ${'$'}name")` with the location argument omitted, so the
reported case formats as `Runtime error: Undefined variable: enterprise-order` — no line, no
column. That is not a stray omission: `interpreter.kt` constructs `RuntimeError` in **101** places,
**58** of which pass a location and **43** of which do not (verified by a balanced-paren scan, not
by eye).

So `toString()` is the right call — it stops throwing away a position in the 58 cases that have
one — but it is **no improvement for an undefined variable**, which is the single most common
author mistake. Giving that case a position is a separate fix in `modules/core`, recorded under
*Follow-up*.

## Fix

A `RuntimeError` branch ahead of the generic catch, on both handlers:

```kotlin
} catch (e: RuntimeError) {
    logger.info("Script error in {}: {}", "execute", e.toString())
    call.respond(
        HttpStatusCode.BadRequest,
        ExecutionResponse(success = false, error = e.toString(), …)
    )
}
```

Three deliberate choices:

- **`400`, not `500`.** The request was well-formed; the script it carried was not. A `500`
  asserts the server is broken, which sends the reader looking in the wrong place.
- **`info` with no exception argument.** One line, no stack. The stack trace of a user typo has
  never helped anybody: every frame below `TransformationService` is machinery. Genuine faults
  keep the `ERROR` + stack treatment, which is what makes `ERROR` worth reading again.
- **`toString()`, not `message`.** Where the interpreter attached a `Location` the author now
  receives `Runtime error at 5:12: …` instead of the bare text. Where it did not — which
  includes this bug's own `Undefined variable` — the message reads `Runtime error: …` and
  implies no position, which is honest rather than helpful. `ExecutionResponse.error` stays a
  single `String`, so the contract the Theia extension consumes is unchanged — no field was
  added, because the extension cannot be rebuilt and verified here.

## Scope — what was deliberately left alone

Only the two handlers that execute user transformations were changed. The other eleven
`logger.error` sites were not audited, and at least some of them plausibly have the same shape:
`"Validation error"` (`:414`), `"Schema inference error"`, `"Schema parsing error"`, and the
three `UDM` import/export/validate handlers all process user-supplied input and can therefore
fail for reasons that are not the server's fault.

**That audit is the natural follow-up**, and the fix will probably not be eleven more catch
blocks but one shared helper that classifies an exception as *author error* or *server fault*
once. Left out here to keep this change reviewable and because the reported symptom came from
the execution path.

## Verification

```
./gradlew :modules:daemon:compileKotlin      # exit 0
./gradlew :modules:daemon:jar                # utlxd-1.4.4.jar rebuilt 2026-12-02 22:09
./utlxd start --lsp --lsp-port 7777 --api --api-port 7779
```

The original request was then replayed with the same wrong input name. The console produced
exactly one line:

```
22:09:57.496 INFO  c.g.utlx.daemon.rest.RestApiServer - Script error in execute-multipart: Runtime error: Undefined variable: enterprise-order
```

**Zero stack frames** (was 80+), **HTTP 400** (was 500), and the
`ERROR … Multipart execution error` line is gone. Note the message: `Runtime error:` with no
position, for the reason given under *Cause* — not `Runtime error at 5:12:`.

A genuine fault still produces `ERROR` with a stack, which is the distinction the whole change
rests on: the `RuntimeError` branch sits *ahead* of `catch (e: Exception)` and narrows nothing
else, so every other failure keeps its previous treatment.

## Follow-up

Three items, in the order they matter to the author sitting in the IDE.

1. **The IDE does not show this message yet.** `utlx-daemon-client.ts:469-477` resolves only on
   `2xx` and rejects everything else with `new Error("HTTP ${'$'}{res.statusCode}: ${'$'}{data}")`,
   discarding the parsed body. `UtlxServiceImpl.execute` then catches that and returns its
   `.message` as the error, so the clean string this fix produces reaches the author as

   ```
   ✗ Transformation failed: HTTP 400: {"success":false,"error":"Runtime error: Undefined variable: enterprise-order","executionTimeMs":3}
   ```

   — and it was `HTTP 500: {…}` before, so **the IDE's own message is unchanged by IB10 except
   for the number**. Until the client stops treating a well-formed error *response* as a
   transport *failure*, IB10 improves the console and the HTTP contract only.

   Worth noting while it is fresh: the extension side already has everywhere to put this.
   `ExecutionResult` (`common/protocol.ts:113-120`) carries `error?: string` **and**
   `diagnostics?: Diagnostic[]`, and `OutputPanelWidget.displayExecutionResult`
   (`output-panel-widget.tsx:1247-1251`) already routes both into `instanceError` /
   `instanceDiagnostics` on failure. The daemon's `ExecutionResponse`
   (`rest/RestApiTypes.kt:50-55`) has no `diagnostics` field, so structured positions would be a
   daemon-side addition to a contract the IDE already consumes. No editor markers are set from
   an execute failure anywhere in the extension, and nothing parses `line:column` out of the
   string — so a position in the message is readable text today, not a jump-to-line.

   Not filed as its own report yet: the IDE/daemon integration is deliberately parked.

2. **Thread a `Location` through `Environment.get`.** 43 of 101 `RuntimeError` constructions in
   `interpreter.kt` pass no location, and the undefined-variable case — the most common author
   mistake there is — is one of them. `Environment` has no access to the AST node being
   evaluated, so this is not a one-line change: either the evaluator catches and re-throws with
   the node's location, or the variable lookup takes the node. The evaluator-side rethrow is
   likely the smaller change and would cover the other 42 at the same time.

   Worth doing *because* of item 1: once the IDE stops mangling the string, a position in it is
   the difference between a message and a jump-to-line. Note also that
   `InterpreterErrorEnhancer` already special-cases `Undefined variable:` but only for names
   matching `^[A-Z][a-zA-Z0-9]*$` (`InterpreterErrorEnhancer.kt:97`) — so a *hyphenated or
   lowercase input name*, which is precisely what was mistyped here, gets no suggestion either.
   Listing the declared input names would help more than a line number.

3. **Audit the other eleven `logger.error` sites** — unchanged from *Scope* above. 13
   `logger.error` calls and 14 `InternalServerError` responses remain in the file; `"Validation
   error"` (`:414`), the two schema handlers and the three UDM handlers all process
   user-supplied input. The fix is probably one shared classifier, not eleven catch blocks.
