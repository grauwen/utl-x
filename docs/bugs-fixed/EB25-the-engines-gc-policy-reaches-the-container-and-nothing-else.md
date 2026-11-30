# EB25: the engine's GC policy reaches the container and nothing else

> **EB = `modules/engine`** — the policy is correct and correctly applied in the Docker image. What
> is wrong is that `modules/engine/build.gradle.kts` states it **differently**, and that no launcher
> exists to apply it outside a container. The second statement is legitimate; its disagreeing with
> the first is not.

**Status:** Partly fixed — 2026-11-30. The build file is aligned (`-XX:+UseContainerSupport`
added, `applicationName` set). **Still open:** no `utlxe` launcher exists, so running the engine
outside a container still gets none of the policy — which is the half that affects anyone.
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

**The fault is one missing flag:** `-XX:+UseContainerSupport`, which the Dockerfile and the book
both carry. The hardcoded `-Xmx3072m` is *not* a divergence — a Gradle declaration cannot read
`UTLXE_HEAP_SIZE` at configuration time, and 3072m is precisely that variable's default, so the two
agree on the value; the generated script's `$JAVA_OPTS` handling is what provides the override the
Dockerfile gets from the variable.

So the same policy is written down four times:

```
1. Dockerfile.engine ENV      AlwaysPreTouch  UseContainerSupport  UseZGC  ZGenerational
2. build.gradle.kts jvmArgs   AlwaysPreTouch  ← MISSING            UseZGC  ZGenerational
3. azure book appendix-b      AlwaysPreTouch  UseContainerSupport  UseZGC  ZGenerational
4. plain java -jar            (none — measured)
```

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
3. **Point the engine docs at `./utlxe`** — `conformance-suite/utlxe/README.md` and the two wrapper
   READMEs currently resolve a jar path by hand because there was nothing to point at.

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

When fixed, the launcher's flags should be observed in the running process rather than assumed —
reading them off `build.gradle.kts` is what hid this:

```bash
./utlxe --mode http --admin-port 18099 &
ps -o command= -p "$(pgrep -f utlxe-)" | tr ' ' '\n' | grep '^-X'
#   expect: -Xmx3072m -XX:+UseZGC -XX:+ZGenerational -XX:+UseContainerSupport -XX:+AlwaysPreTouch
UTLXE_HEAP_SIZE=512m ./utlxe --mode http --admin-port 18099 &   # and that the override takes
```

A guard is also possible and probably warranted, since this is the second configuration value to
drift: assert that the flag list in `Dockerfile.engine` and the launcher agree, the way
`scripts/check-no-pinned-versions.py` asserts no version is restated. Both are the same failure —
one decision, several copies, no check that they match.
