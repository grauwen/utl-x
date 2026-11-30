# EB25: the engine's GC policy reaches the container and nothing else

> **EB = `modules/engine`** — the policy is correct and correctly applied in the Docker image. What
> is wrong is that `modules/engine/build.gradle.kts` states it **differently**, and that no launcher
> exists to apply it outside a container. The second statement is legitimate; its disagreeing with
> the first is not.

**Status:** Fixed — 2026-11-30, for the engine's own surface. `utlxe`, `utlxe.bat` and
`utlxe.ps1` exist and are verified to apply the policy; the build declaration is corrected.
**A related defect is open elsewhere and is not EB:** both language wrappers spawn the engine with
no JVM flags at all — see *The wrappers have the same defect* below.
**Priority:** Medium. Container and Azure deployments are unaffected and correct, so no customer
workload is mistuned. The cost falls on anyone running `utlxe` outside a container — a local
benchmark, a reproduction of a production incident, a bare-metal or VM install — who silently gets
a different collector and a heap cap that depends on the host.
**Component:** `modules/engine` — `build.gradle.kts:98` (`applicationDefaultJvmArgs`), and the
absence of any launcher for `utlxe`
**Found:** 2026-11-30, while asking whether `utlxe` needs a `.bat` file. It has no launcher of any
kind, which led to checking what a plain `java -jar` actually gets.

## Symptom

The engine is a long-running message processor with four transports, a worker pool and a heap
backpressure mechanism. Its garbage collector is a deliberate, documented choice —
`books/engine-azure/chapters/ch10-persistence-and-scaling.typ`, *Why ZGC*:

> Sub-millisecond pauses — regardless of heap size. No message processing stalls during garbage
> collection. With the older G1 collector, pauses of 50–200ms would stall all in-flight
> transformations simultaneously.

Run the engine the way every local instruction says to, and none of it applies. Measured on this
machine:

| | documented | plain `java -jar utlxe-*.jar` |
|---|---|---|
| max heap | `3072m` (Starter), 75% of container memory | **25769803776** — 24 GB, ¼ of host RAM |
| collector | generational ZGC | **G1** (`UseZGC false`) |
| pre-touch | on | **off** (`AlwaysPreTouch false`) |
| container limits | `+UseContainerSupport` | absent |

The heap cap is the part that bites quietly: it is a fraction of *host* RAM, so the same command
behaves differently on a laptop and a build agent, and a local run cannot reproduce the backpressure
behaviour the engine is designed around (`ch12-operations.typ` documents rejection above 92% of a
3 GB heap — unreachable at 24 GB).

### The flags were always *passable* — nothing applied them

Worth separating, because it narrows what the defect is. A bare `java -jar` could always be given
the policy; three mechanisms work and always did:

| mechanism | plain `java -jar` |
|---|---|
| flags on the command line | works |
| `JDK_JAVA_OPTIONS` (JDK 9+) | honoured — the launcher prints `NOTE: Picked up JDK_JAVA_OPTIONS: …` |
| `JAVA_TOOL_OPTIONS` / `_JAVA_OPTIONS` | honoured |
| **`JAVA_OPTS`** | **silently ignored** |

So the defect is not "the flags cannot be applied" but "**nothing applies them unless you already
know to**" — and the engine is tuned on the assumption that they are.

The last row is the trap. `JAVA_OPTS` is not a JVM variable; it is a wrapper-script convention,
which `Dockerfile.engine` honours by expanding it in its `ENTRYPOINT`. But
`appendix-b-config-reference.typ` documents `JAVA_OPTS` as *the* way to pass JVM options — so a
reader who sets it and then runs `java -jar` directly gets no flags and no warning. Measured: zero
`-X` options in effect. That is worse than an absent default, because the override appears to be
available and is not.

The launchers close this by expanding `JAVA_OPTS` themselves, exactly as the Dockerfile does — so
the documented variable now means the same thing on both paths.

## Cause

**The container path is right.** `deploy/docker/Dockerfile.engine` implements the book exactly:

```dockerfile
ENV UTLXE_HEAP_SIZE="3072m"
ENV JAVA_OPTS="-XX:+UseZGC -XX:+ZGenerational -XX:+UseContainerSupport -XX:+AlwaysPreTouch"
ENTRYPOINT … java $AGENT_FLAG -Xmx${UTLXE_HEAP_SIZE} $JAVA_OPTS -jar /utlxe/utlxe.jar "$@"
```

All three Azure Marketplace templates pass `JAVA_OPTS`, so Marketplace deployments get the policy
too. Nothing in this report asks for a change there.

**The second copy diverges.** `modules/engine/build.gradle.kts:98`:

```kotlin
applicationDefaultJvmArgs = listOf(
    "-Xmx3072m", "-XX:+UseZGC", "-XX:+ZGenerational", "-XX:+AlwaysPreTouch"
)
```

`applicationDefaultJvmArgs` is honoured by the start scripts the `application` plugin generates —
`installDist`, `distZip`, `startScripts`. Nothing in the repository references any of them today and
no workflow publishes a distribution, so the arguments currently reach no process. That is context,
not the fault: see the Fix, where this declaration is kept.

**The build declaration turned out not to be at fault at all.** An earlier pass read its omission
of `-XX:+UseContainerSupport` as drift and added the flag "for alignment"; running the result showed
the JVM refusing to start outside Linux, so the omission was deliberate-looking because it was
*right*. The declaration's only real gap was cosmetic — `applicationName` was unset, so a
distribution would have shipped `bin/engine` rather than `bin/utlxe`.

Nor is the hardcoded `-Xmx3072m` a divergence: a Gradle declaration cannot read `UTLXE_HEAP_SIZE`
at configuration time, and 3072m is exactly that variable's default, so the two agree on the value
while `$JAVA_OPTS` supplies the override at runtime.

**What is actually wrong is row 4** — and it is wrong because of an absence, not a disagreement.

So the same policy is written down several times — and, as the Verification section records, the
difference between copies 1 and 2 turned out to be **correct**, not a defect:

```
1. Dockerfile.engine ENV      AlwaysPreTouch  UseContainerSupport  UseZGC  ZGenerational   (Linux image)
2. build.gradle.kts jvmArgs   AlwaysPreTouch  (rightly absent)     UseZGC  ZGenerational   (cross-platform)
3. azure book appendix-b      AlwaysPreTouch  UseContainerSupport  UseZGC  ZGenerational   (documents 1)
4. plain java -jar            (none — measured)                                            ← THE DEFECT
5. utlxe launchers (new)      AlwaysPreTouch  (rightly absent)     UseZGC  ZGenerational
```

`-XX:+UseContainerSupport` is Linux-only, so copies 1 and 3 are right to carry it and 2 and 5 are
right not to. **Row 4 is the defect**: not that the copies differ, but that the ordinary way of
starting the engine consults none of them.

This is [CB14](CB14-a-release-version-written-down-in-eleven-places.md)'s shape applied to
configuration rather than to a version string: one decision restated in several places and the
restatements drifting. Note what the defect is and is not — **copy 2 existing is fine; copy 2
disagreeing is not.** It is legitimate for the build to declare JVM defaults for a distribution the
`application` plugin may produce, which Open-M consumers could want. What is not legitimate is that
it says something different from the Dockerfile while reading, to anyone who finds it first, as the
authoritative answer.

**And there is nowhere else for the policy to live,** because `utlxe` has no launcher:

| | unix | `.bat` | `.ps1` | `createScripts` task |
|---|---|---|---|---|
| `utlx` | root + module | both | root | yes |
| `utlxd` | root + module | module only | — | yes |
| **`utlxe`** | **—** | **—** | **—** | **none** |

`utlx` and `utlxd` each have a generated launcher; the engine, the only one of the three that is a
long-running server, has none. So every instruction for running it locally is a bare `java -jar`,
which is exactly the invocation that drops the flags.

## Fix

**One contract, three places honouring it.** A `utlxe` launcher should mirror the Dockerfile's
interface rather than invent its own — the same two environment variables, the same defaults:

```bash
: "${UTLXE_HEAP_SIZE:=3072m}"
: "${JAVA_OPTS:=-XX:+UseZGC -XX:+ZGenerational -XX:+UseContainerSupport -XX:+AlwaysPreTouch}"
JAR="$(ls -t "$LIB_DIR"/utlxe-*.jar 2>/dev/null | head -n 1)"
[ -n "$JAR" ] || { echo "no utlxe-*.jar in $LIB_DIR — run ./gradlew :modules:engine:jar" >&2; exit 1; }
exec java -Xmx"$UTLXE_HEAP_SIZE" $JAVA_OPTS -jar "$JAR" "$@"
```

Then local, Docker and Azure are one contract, `appendix-b-config-reference.typ` documents all
three at once, and overriding the heap for a big local test is the same `UTLXE_HEAP_SIZE` a customer
sets on a container.

Three parts:

1. **Add `utlxe`, `utlxe.bat`, `utlxe.ps1`** — generated by a `createScripts` task in
   `modules/engine` mirroring `modules/cli`'s, with tracked root copies as `utlx` has. The jar is
   resolved by glob, never named, per
   [CB15](CB15-the-pinned-jar-check-looked-in-three-directories-and-the-defect-lived-in-seven.md).
2. **Align `applicationDefaultJvmArgs` with the Dockerfile — do not delete it.** Add
   `-XX:+UseContainerSupport`, so the list matches the authority:

   ```kotlin
   applicationDefaultJvmArgs = listOf(
       "-Xmx3072m", "-XX:+UseZGC", "-XX:+ZGenerational",
       "-XX:+UseContainerSupport", "-XX:+AlwaysPreTouch"
   )
   ```

   An earlier draft of this report proposed deleting it on the grounds that nothing builds the
   `application` plugin's scripts today. That was the wrong call. `stdio-proto` — **Open-M** — is
   how the .NET and Go wrappers drive the engine, and a consumer embedding `utlxe` that way may
   well want a plugin-generated distribution; what such a consumer needs is not settled here.
   A declaration that is *correct but currently unused* costs nothing and is ready when something
   uses it. A declaration that is **deleted** has to be rediscovered, and a declaration that is
   **wrong** actively misleads — only the third is a defect.

   **Done 2026-11-30.** Alignment is also free at runtime, confirmed against Gradle 8.5's actual
   `unixStartScript.txt` rather than assumed:

   ```
   241:  DEFAULT_JVM_OPTS=${defaultJvmOpts}        ← applicationDefaultJvmArgs lands here
   284:  printf '%s\n' "$DEFAULT_JVM_OPTS $JAVA_OPTS $${optsEnvironmentVar}" |
   ```

   `JAVA_OPTS` is appended *after* the defaults, so it overrides them — the same variable name the
   Dockerfile uses, so the override mechanism already agrees across both paths.

   One more misalignment found while checking that: **`applicationName` was unset**, so the plugin
   named things after the Gradle project. A distribution would have shipped `bin/engine` with an
   `ENGINE_OPTS` override variable, while the jar is `utlxe` and every document calls the binary
   `utlxe`. Now `applicationName = "utlxe"`.
3. ~~**Point the engine docs at `./utlxe`**~~ — **retracted; does not apply.** Those three places
   need a jar *path*, not a command: `conformance-suite/utlxe/runners/engine-runner.py` and both
   wrapper clients read `UTLXE_JAR_PATH` and spawn the JVM themselves. A launcher cannot serve
   them, and CB15 already made those paths version-agnostic. Proposing this was a guess about how
   they were used rather than a reading of them.

### The wrappers have the same defect — and it is WB, not EB

Checking whether part 3 applied turned up something larger. Both language wrappers spawn the
engine directly, with **no JVM arguments**:

```csharp
// wrappers/dotnet/src/UtlxClient/UtlxeProcess.cs:46
Arguments = $"-jar \"{_jarPath}\" --mode stdio-proto --workers {_workers}"
```
```go
// wrappers/go/utlxclient/client.go:71
exec.Command(javaExe, "-jar", jarPath, "--mode", "stdio-proto", "--workers", ...)
```

So the **Open-M integration path** — the .NET and Go SDKs, and the BizTalk host built on the .NET
client — runs the production engine on G1 with a heap cap derived from host RAM. That is the same
policy loss this report describes, in a path that is *more* production-facing than a developer's
local run, and it is not covered by adding a launcher: these clients never invoke one.

**Filed here only as a pointer.** The component is `wrappers/*`, so it belongs under **WB** by the
prefix rule in [the bug-report README](README.md) — the same split CB14 made when its defect
reached the daemon (IB09) and the engine (EB23). Fixing it means C# and Go changes plus a decision
about whether the flags are the client's default, an option, or the caller's business, which is a
design question this report should not pre-empt.

### Deliberately not proposed

- **No systemd unit, launchd plist or Windows service.** Docker and Azure Container Apps are the
  chosen production path and both work; adding unit files would invent a deployment story the
  project has not chosen. Worth revisiting only if bare-metal installs become a supported shape.
- **No removal of anything.** Every copy of the policy stays; the fix is to make them agree. The
  defect is divergence, not duplication — a second statement of a deliberate choice is reasonable
  where a plugin may need it, provided a check keeps the copies honest.
- **No change to the Dockerfile or the Azure templates.** They are the reference implementation
  here, not the defect.

## Verification

Flags were observed in the **running process**, not read off a declaration — reading them off
`build.gradle.kts` is what hid this in the first place.

| check | result |
|---|---|
| `./utlxe --mode http` | starts; `-Xmx3072m -XX:+UseZGC -XX:+ZGenerational -XX:+AlwaysPreTouch` all in effect; engine reports `is RUNNING` |
| `UTLXE_HEAP_SIZE=512m ./utlxe` | `-Xmx512m` — override takes |
| `JAVA_OPTS="-XX:+UseSerialGC" ./utlxe` | replaces the GC defaults, keeps `-Xmx` — override takes |
| `modules/engine/scripts/utlxe` (generated) | starts, 4 X-flags in effect |
| either launcher with no jar built | exit **1**, with the build command named |
| `:modules:engine:createScripts` | generates `utlxe` + `utlxe.bat`; `$` escapes produce real shell variables |

`utlxe.bat` and `utlxe.ps1` are **not** executed here — no Windows host was available. They are
transcriptions of `utlx.bat`/`utlx.ps1`, which are known-good, with the same two variables added.

### `-XX:+UseContainerSupport` must not be in a cross-platform launcher

The first attempt at this fix put all four Dockerfile flags in the launcher. It would not start:

```
$ ./utlxe --mode http
Unrecognized VM option 'UseContainerSupport'
Error: Could not create the Java Virtual Machine.
```

That flag is **Linux-only** — it reads cgroup limits — and on macOS and Windows the JVM refuses to
start when given it. So an earlier claim in this report was wrong twice over: the build file's
omission of it was **not** a divergence to be fixed but the correct choice for a cross-platform
artifact, and "align it with the Dockerfile" was advice that would have broken a plugin-generated
distribution on two of three platforms. Both the build declaration and all five launchers now carry
the three portable flags, with the exception commented in each.

What survives of the alignment idea is narrower and still true: the launchers use the **same two
variable names** as the Dockerfile — `UTLXE_HEAP_SIZE` and `JAVA_OPTS` — with the same values
where the platform allows, so the override mechanism is shared even where the defaults cannot be.

A guard remains worthwhile, but it must compare the *portable subset* rather than demand equality,
or it would re-assert the mistake above.
