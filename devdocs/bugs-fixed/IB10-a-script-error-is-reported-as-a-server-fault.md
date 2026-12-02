# IB10: a script error is reported as a server fault

> **IB = the IDE and the `utlxd` daemon**, which do not ship on `main` — hence `devdocs/`.
> The defect is in the daemon's REST layer, not in the interpreter that raised the error.

**Status:** Fixed — 2026-12-02. Compiles (`:modules:daemon:compileKotlin`); **runtime
verification pending a daemon restart** — see *Verification*.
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

**A second, quieter loss:** the generic branch answered with `e.message`, which discards the
`Location` the interpreter attached. `RuntimeError.toString()` formats itself as
`Runtime error at 5:12: <message>` — the line and column were available and thrown away, so the
IDE could not point at the offending line even though the information existed.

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
- **`toString()`, not `message`.** This is the half that improves the IDE: the author now
  receives `Runtime error at 5:12: Undefined variable: enterprise-order` instead of the bare
  text. `ExecutionResponse.error` stays a single `String`, so the contract the Theia extension
  consumes is unchanged — no field was added, because the extension cannot be rebuilt and
  verified here.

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
```

**Not yet exercised at runtime.** A daemon was listening on `:7779` (PID 46332) from the jar
directly, and rebuilding `utlxd-1.4.4.jar` overwrites the file under the live JVM — which
already killed a daemon once in this session with `NoClassDefFoundError`. The jar was therefore
left alone.

To finish the verification, with the daemon stopped:

```bash
./gradlew :modules:daemon:jar
./utlxd start --lsp --lsp-port 7777 --api --api-port 7779
# then repeat the original request with a deliberately wrong input name
```

Expected: `HTTP 400`, body `error: "Runtime error at <line>:<col>: Undefined variable: …"`, and a
single `INFO Script error in execute-multipart: …` line in the console — no stack trace.

Worth re-checking at the same time that a *genuine* fault still produces `ERROR` with a stack,
since the value of this change rests entirely on that distinction remaining visible.
