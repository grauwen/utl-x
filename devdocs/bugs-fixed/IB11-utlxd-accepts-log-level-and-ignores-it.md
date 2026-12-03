# IB11: utlxd accepts `--log-level` and ignores it

> **IB = the IDE and the `utlxd` daemon**, which do not ship on `main` — hence `devdocs/`.

**Status:** Fixed — 2026-12-02. Compiles, 5 regression tests, 200/200 daemon tests.
**Runtime check on the jar deferred** — see *Verification*.
**Priority:** Medium-low on its own, higher than it looks in combination. Nothing produces wrong
output. But the daemon's log level cannot be changed by any means, and `--help` says it can — so
a reader who turns to the flag to diagnose something gets no more output and concludes the
problem lies elsewhere. [IB07](IB07-utlxd-execute-multipart-multiple-named-inputs-500.md) (`:88`)
already tells a reader to reproduce "with `--log-level DEBUG`", which has never done anything.
**Component:** `modules/daemon` — `commands/StartCommand.kt`, `config/DaemonConfig.kt`
**Found:** 2026-12-02, while deciding whether [IB10](IB10-a-script-error-is-reported-as-a-server-fault.md)'s
new script-error line should log at `INFO` or `WARN`. One argument for `WARN` is that it survives
an operator quieting the log to `WARN`. Checking whether that was true found that nobody can
quiet this log at all, which made the original question partly moot.

## Symptom

```bash
./utlxd start --api --api-port 7779 --log-level WARN     # still prints every INFO line
./utlxd start --api --api-port 7779 --log-level DEBUG    # prints no DEBUG line
./utlxd start --api --api-port 7779 --log-level banana   # accepted in silence
```

The flag is parsed, validated against nothing, and discarded. `--help` promises:

```
  --log-level LEVEL       Logging level: DEBUG|INFO|WARN|ERROR (default: INFO)
```

## Cause

**The value had a destination and no consumer.** `StartCommand.parseArguments` (`:486-489`)
stores it:

```kotlin
"--log-level" -> {
    i++
    options["logging.level"] = args[i]
}
```

and that key is read nowhere. The intended route was `DaemonConfig.logging.level`, and there are
two independent breaks on it:

1. **The override merge is a stub.** `DaemonConfig.load()` takes `cliOverrides` and then throws
   them away:

   ```kotlin
   // config/DaemonConfig.kt:37-41
   if (cliOverrides.isNotEmpty()) {
       // TODO: Properly apply nested overrides
       config = DaemonConfig()
   }
   ```

   So `config.logging.level` is permanently its `"INFO"` default (`:118-121`).

2. **Its only reader is commented out.** `StartCommand.kt:161-169`, a Ktor `CallLogging` block
   disabled with "TODO: Add CallLogging plugin once Ktor dependency is correct". Even enabled it
   would have set Ktor's request-logging level, not the root logger — so the flag would still not
   have done what `--help` describes.

**Why every other flag works.** `--api-port`, `--lsp-port`, `--lsp-transport`, `--host` are read
back out of the options map at their use sites (`:79-120`), bypassing the merge entirely.
`--log-level` is the one option that depended on the config object, which is why it is the one
that silently did nothing. That is the lesson here: the stub merge is not inert, it is a trap for
whichever option is wired "properly".

**There is also nothing to override.** The root level is a literal in
`modules/core/src/main/resources/logback.xml:30` (`<root level="INFO">`), a file the CLI and
engine share with the daemon, and no code anywhere in `modules/daemon` touches a logback level.

### Two neighbouring claims in `--help` that were also false

Found while confirming the above, and corrected in the same change because they are the same
defect:

- **`--config PATH`** — `configPath` is accepted by `DaemonConfig.load()` and never referenced in
  its body. No configuration file is read. `createDefaultConfigFile()` (`:54`), which writes
  `~/.utlx/config.yaml`, **has no callers**, and the file it would write names
  `server.rest_api.port: 7778` where the actual default is 7779.
- **The precedence list** (`StartCommand.kt:633-638`) advertised four layers:
  `1. CLI  2. Environment variables (UTLXD_*)  3. ~/.utlx/config.yaml  4. defaults`. Layers 2 and
  3 do not exist — no `UTLXD_*` variable is read anywhere — while the two environment variables
  that *are* honoured, `UTLX_WORKSPACE` (`rest/BundleRoutes.kt:41`) and `UTLX_PARSE_PROFILE`
  (`rest/RestApiServer.kt:105`), were absent from the list.

`hoplite-core` and `hoplite-yaml` are declared dependencies (`build.gradle.kts:66-67`) for the
configuration loading that was never written; they ship in `utlxd-*.jar` unused.

## Fix

**Apply the level from the options map, at the use site, like every flag that works.**

```kotlin
// StartCommand.execute(), straight after parseArguments
applyLogLevelFrom(options)
```

```kotlin
internal fun applyLogLevel(requested: String) {
    val level: Level? = Level.toLevel(requested.uppercase(), null)
    if (level == null) { /* warn, keep INFO */ return }

    val factory = LoggerFactory.getILoggerFactory()
    if (factory is LoggerContext) {
        factory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).level = level
    } else { /* warn: unsupported backend */ }
}
```

Four deliberate choices:

- **Not through `DaemonConfig`.** Routing it through the config object would mean implementing
  the nested-override merge, which is a larger change than this bug deserves and would be
  speculative without the Hoplite work. The merge stays broken and is recorded below; nothing
  else depends on it.
- **slf4j to log, logback to configure.** These are one logger, not two. slf4j is the facade the
  daemon logs *through*; logback-classic is the implementation bound at runtime
  (`build.gradle.kts:51-52`, already a declared dependency — no new one was added). The facade
  deliberately has no `setLevel`, because it cannot assume a backend has levels, so changing one
  means reaching through it: `getILoggerFactory()` returns slf4j's `ILoggerFactory`, which here
  *is* logback's `LoggerContext`.
- **The cast is guarded, not assumed.** Bound to another backend the flag degrades to a warning
  on stderr rather than taking the daemon down during startup.
- **An unrecognised level warns and keeps `INFO`.** Previously `--log-level banana` was accepted
  silently; it must not silently turn logging off either.

Applied immediately after argument parsing so the level covers startup as well as request
handling. Logback levels are mutable at runtime, so setting one after the loggers already exist
is correct — no initialisation-order trap, which a `logback.xml` property-substitution approach
would have had.

**`--help` made honest** in the same change: `--config` is marked "Accepted and ignored: no
configuration file is read yet", and the precedence list now says two layers and names the two
environment variables that really are read.

## Scope — what was left alone

- **`DaemonConfig.load()`'s override merge, the config file, and the Hoplite dependency.** The
  whole configuration layer is a stub. Implementing it is a feature, not this fix; `--help` no
  longer claims otherwise, which is the part that was actively misleading.
- **`createDefaultConfigFile()`** — dead code with a wrong port in it. Delete it or wire it;
  either way not here.
- **`IB07:88`'s instruction to reproduce with `--log-level DEBUG`** is now true for the first
  time, so that line needs no edit.

## Verification

```
./gradlew :modules:daemon:compileKotlin                      # exit 0
./gradlew :modules:daemon:test --tests "*IB11*"              # 5 passed
./gradlew :modules:daemon:test                               # 200 tests, 0 failures
```

`IB11LogLevelTest` drives the **real argument parser**, not just the applier:

```kotlin
val options = StartCommand.parseArguments(
    arrayOf("start", "--api", "--api-port", "7779", "--log-level", "WARN"))
assertEquals("WARN", options["logging.level"])   // the parser must still use this key
StartCommand.applyLogLevelFrom(options)
assertEquals(Level.WARN, root().level)
assertFalse(root().isInfoEnabled)
```

That shape is the point. A test calling `applyLogLevel("WARN")` directly would have passed with
the flag still unwired — the defect was never in the applier, it was the key having no consumer.
**Proved by breaking it:** renaming the looked-up key to `logging.levelX` fails
`the flag reaches the root logger from real argv` and nothing else. A guard only ever observed
passing has proved nothing — the discipline CB15 and EB26 record.

Assertions are on `isDebugEnabled` / `isInfoEnabled` — what a caller observes — not only on the
level field, and the root level is captured in `@BeforeEach` and restored in `@AfterEach` because
it is global to the test JVM; the full 200-test suite passing confirms nothing else was disturbed.
A vacuity guard fails the test outright if slf4j is ever bound to a non-logback backend, since
`applyLogLevel`'s guarded branch would otherwise make these tests pass while exercising nothing.

**The jar was not rebuilt.** The user's daemon was running from
`modules/daemon/build/libs/utlxd-1.4.4.jar` (PID 66480, ports 7777/7779) and overwriting that
file under a live JVM has already caused one `NoClassDefFoundError` in this session. The residual
link is one line — that `execute()` calls `applyLogLevelFrom(options)`. To close it, with the
daemon stopped:

```bash
./gradlew :modules:daemon:jar
./utlxd start --api --api-port 7779 --log-level WARN   # startup INFO lines must be gone
```

## What to take from this

**A stub that discards its input is worse than one that fails.** `DaemonConfig.load()` accepting
`cliOverrides` and quietly replacing them with defaults looks like plumbing in progress; what it
actually does is make the *first* option wired through the intended route stop working, while
every option wired around it keeps working. That is indistinguishable from the route being fine.
A `TODO` that throws, or a `load()` that does not accept overrides until it can apply them, would
have surfaced this the day the flag was added.

**And the second-order cost is what AGENTS.md was written about:** the dead flag got documented in
`--help`, then cited as a troubleshooting step in IB07, so one unwired option became advice.
