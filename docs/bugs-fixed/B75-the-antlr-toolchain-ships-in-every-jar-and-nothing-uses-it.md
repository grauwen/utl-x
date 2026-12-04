# B75: the ANTLR toolchain ships in every jar and nothing uses it

> **B = core/formats/stdlib.** The declaration is in `modules/core`, which every artifact
> depends on, so the consequence lands in `cli`, `utlxe` and `utlxd` alike.

**Status:** **Fixed** — 2026-12-04, by Option 2 below: the `antlr` plugin, both ANTLR
dependencies and all five task wirings are gone from `modules/core/build.gradle.kts`, and
`UDMLang.g4` is kept with a header stating that it is a specification and is not built.
Measured result: `utlxe-1.4.4.jar` **63.08 MB → 47.34 MB**, `cli-1.4.4.jar` **→ 20.56 MB**, with
zero `com/ibm/`, `org/antlr/`, `org/stringtemplate/` and `org/abego/` entries in either.
**Priority:** Medium. No wrong output and nothing crashes — this is **14.70 MB of unreachable
third-party code in every jar**: 45% of `cli-1.4.4.jar`'s payload and 24% of `utlxe-1.4.4.jar`'s.
It is paid on every container pull and in every replica, and because `modules/core` applies
`maven-publish` it would also be inherited by anyone depending on `utlx-core`.
**Component:** `modules/core` — `build.gradle.kts:5` (the `antlr` plugin), `:19-20` (the tool and
runtime dependencies), and `src/main/antlr4/com/glomidco/utlx/core/udm/UDMLang.g4`
**Found:** 2026-12-04, while measuring the engine jar for the format-registry/editions work. ICU4J
was the largest single entry in the jar and the question was whether it could be subsetted. It
cannot be *needed*, which turned out to be the better answer.

## Symptom

```
$ unzip -l modules/cli/build/libs/cli-1.4.4.jar | grep -c "com/ibm/icu/"
5453
$ unzip -l modules/cli/build/libs/cli-1.4.4.jar | grep -c "org/antlr/v4/tool/\|org/antlr/v4/codegen/"
233
$ unzip -l modules/cli/build/libs/cli-1.4.4.jar | grep -c "com/glomidco/utlx/core/udm/parser/"
0
```

Every artifact carries ICU4J, the ANTLR **generator tool**, ST4 and treelayout. None carries a
single generated parser class, because none is ever produced.

| shipped in `cli`, `utlxe`, `utlxd` (identical) | compressed | reachable? |
|---|---|---|
| `com.ibm.icu:icu4j:72.1` | 12.85 MB | no |
| `org.antlr:antlr4:4.13.1` (tool) + `antlr-runtime:3.5.3` | 1.35 MB | no |
| `org.antlr:antlr4-runtime:4.13.1` | 0.27 MB | no |
| `org.antlr:ST4:4.3.4` | 0.21 MB | no |
| `org.abego.treelayout` | 0.02 MB | no |
| **total** | **14.70 MB** | |

For scale: `cli-1.4.4.jar`'s whole payload is 32.85 MB, and UTL-X's own code across the engine
jar is 3.5 MB. **The dead toolchain is four times the size of the product.**

## Cause

Four independent conditions, each sufficient on its own to make this dead weight.

**1. The grammar is in the wrong directory for Gradle, so it is never generated.**
`UDMLang.g4` lives at `modules/core/src/main/antlr4/...` — the **Maven** convention. Gradle's
`antlr` plugin reads `src/main/antlr`, which does not exist here:

```
$ ./gradlew :modules:core:generateGrammarSource
> Task :modules:core:generateGrammarSource NO-SOURCE
```

`build.gradle.kts:39-43` carefully configures that task's heap, arguments and output directory,
and `:45-52` wires the output into the `main` source set. All of it operates on nothing.

**2. Nothing references the generated classes.** No source file mentions `UDMLangParser`,
`UDMLangLexer` or the `core.udm.parser` package. The UDM text format is parsed by **hand-written
Kotlin**: `modules/core/.../udm/UDMLanguageParser.kt`, with its own `Token`, `TokenType` and
`Parser`. Its consumers are `modules/cli`'s `UDMCommand.kt` and `UDMService.kt`, and they use the
hand-written parser.

**3. No source file imports `org.antlr` at all.** Repo-wide, across `*.kt`, `*.java` and `*.kts`,
the only two matches are the dependency declarations themselves.

**4. Gradle's `antlr` plugin puts the generator on the runtime classpath.** This is the mechanism
that turns an unused plugin into 14.70 MB of payload:

```
$ ./gradlew :modules:engine:dependencyInsight --dependency icu4j --configuration runtimeClasspath
com.ibm.icu:icu4j:72.1
\--- org.antlr:antlr4:4.13.1
     \--- project :modules:core
```

The tool needs ICU for Unicode property escapes (`UCharacter`, `UProperty`, `UnicodeSet`) while
*generating* a parser — a build-time concern that should never reach a runtime classpath. ANTLR
added that dependency in 4.10; this project pins 4.13.1.

## It is not the compiled strategy, and it is not the XML signatures

Two plausible explanations were checked and ruled out, because both had been assumed at
different points:

**The COMPILED execution strategy uses ASM, not ANTLR.** `ASTCompiler.kt` imports
`org.objectweb.asm.*` and its header says "Compiles a UTL-X AST body expression to JVM bytecode
using ASM". A constant-pool scan of all **1,866** `com/glomidco/**` classes in `utlxe-1.4.4.jar`
finds **0** referencing `org.antlr`, **0** referencing `com.ibm.icu`, and exactly **3**
referencing `org.objectweb.asm` — `ASTCompiler`, its `CompileContext`, and one lambda. ASM is
**0.22 MB**. The library that powers the compiled path costs one sixtieth of the toolchain that
powers nothing.

**ICU4J does not come from `org.apache.santuario:xmlsec`.** A byte scan of `xmlsec-3.0.3.jar`
finds **zero** references to `com.ibm.icu`; Santuario's own weight is 0.73 MB. An earlier
internal analysis attributed ICU4J to the F11 security functions; that attribution was wrong and
has been corrected at its source.

**And GraalVM already agrees.** `strings` on `modules/cli/build/native/nativeCompile/utlx` finds
**0** occurrences of `com.ibm.icu`, `org.antlr.v4.runtime` and `UDMLangParser`. The native image's
closed-world reachability analysis dropped the entire family — independent confirmation from a
tool whose whole job is deciding what is reachable. The jars ship it only because the fat-jar
task copies the runtime classpath wholesale.

## Fix

Three options. The second is recommended.

**Option 1 — exclude the tool, keep the plugin.** Saves 14.43 MB; leaves `antlr4-runtime`
(0.27 MB), itself unused.

**Option 2 — remove the plugin and both dependencies; keep the grammar as a specification.**
Saves the full 14.70 MB. **This is what was applied.**

```kotlin
// modules/core/build.gradle.kts
plugins {
    kotlin("jvm") version "1.9.21"
    `java-library`
    `maven-publish`
    // `antlr` removed (B75): generateGrammarSource was NO-SOURCE -- UDMLang.g4 lives in
    // src/main/antlr4 (the Maven layout), nothing references a generated parser, and the UDM
    // text format is parsed by the hand-written UDMLanguageParser.kt. The plugin's only effect
    // was to put the generator -- and ICU4J -- on every runtime classpath.
}
```

and delete `implementation("org.antlr:antlr4-runtime:4.13.1")` plus **five** wirings, one of
which is easy to miss:

| line (before) | what |
|---|---|
| `:19-20` | `antlr("org.antlr:antlr4:4.13.1")` and `implementation("org.antlr:antlr4-runtime:4.13.1")` |
| `:38-43` | the `tasks.generateGrammarSource { ... }` configuration |
| `:45-52` | the `sourceSets { main { java { srcDir(generated-src) } } }` block |
| `:54-62` | `compileJava dependsOn generateGrammarSource`, `compileTestKotlin dependsOn generateTestGrammarSource` |
| `:73-76` | `sourcesJar dependsOn generateGrammarSource` — *after* the `java {}` block, and the one a quick read misses |

`UDMLang.g4` keeps a header recording that it is a specification only, what actually parses the
UDM text format (`UDMLanguageParser.kt`), and what would have to happen for the grammar to become
load-bearing — so the next reader does not rediscover this from scratch or re-add the plugin.

If keeping the plugin is preferred for a future ANTLR-based parser, the surgical form is:

```kotlin
configurations.configureEach {
    if (name != "antlr") {                       // the generation task's own configuration
        exclude(group = "org.antlr")             // tool, runtime, antlr-runtime 3, ST4
        exclude(group = "com.ibm.icu")           // pulled only by the tool
        exclude(group = "org.abego.treelayout")
    }
}
```

**Option 3 — also delete `UDMLang.g4`.** A separate question, and a real one: the grammar
describes the same language as `UDMLanguageParser.kt` with **no test tying the two together**, so
it is a second specification that can drift unnoticed — the "semantics in two places" pattern
this repository has been bitten by before (B73, and `RuntimeOps.kt` versus the interpreter). It
has never been generated, so it has never been checked even for syntactic validity. Either make
it the source of truth and test the generated parser against the hand-written one, or delete it.
Keeping a grammar that nothing builds is the one option with no upside.

## Why it stayed hidden

Nothing reports on jar composition. The build is green, the tests pass, the native binary is
correct *and silently excludes all of it*, and `generateGrammarSource` prints `NO-SOURCE` — a
line that looks like "nothing to do" rather than "your grammar is invisible". The only way to
see this was to ask what is actually inside the artifact, which is not a question any gate asks.

The adjacent lesson is about method: two confident wrong attributions preceded the right one
(the compiled strategy, then the XML-signature functions), both reached by reading build files
and reasoning about what a library is *for*. The answer came from `dependencyInsight` and a
constant-pool scan. **Measure the artifact; do not reason about the build file.**

## Verification

Proven so far, with the exclusion injected through `--init-script` so no tracked file changed.
The probe, reproducible as `no-antlr.init.gradle.kts`:

```kotlin
gradle.allprojects {
    configurations.configureEach {
        if (name != "antlr") {
            exclude(group = "org.antlr")
            exclude(group = "com.ibm.icu")
            exclude(group = "org.abego.treelayout")
        }
    }
}
```

```
./gradlew --init-script no-antlr.init.gradle.kts \
    :modules:engine:dependencyInsight --dependency icu4j --configuration runtimeClasspath
  -> No dependencies matching given input were found

./gradlew --init-script no-antlr.init.gradle.kts \
    :modules:core:compileKotlin :stdlib:compileKotlin :modules:cli:compileKotlin \
    :modules:engine:compileKotlin :modules:daemon:compileKotlin
  -> BUILD SUCCESSFUL

./gradlew --init-script no-antlr.init.gradle.kts :modules:core:test :modules:engine:test
  -> BUILD SUCCESSFUL in 7m 15s
     modules/core    468 tests, 0 failures
     modules/engine 1072 tests, 0 failures  (includes the 425 parity fixtures across
                                             TEMPLATE / COPY / COMPILED)
```

The engine run is the one that matters for the "surely the compiled strategy needs it" question:
1,072 tests including every parity fixture on the COMPILED path, green with ICU4J, the ANTLR
tool, `antlr4-runtime`, ST4 and treelayout all absent from the classpath.

After applying Option 2:

```
./gradlew :modules:core:compileKotlin :stdlib:compileKotlin :modules:cli:compileKotlin \
          :modules:engine:compileKotlin :modules:daemon:compileKotlin   -> BUILD SUCCESSFUL

dependencyInsight --dependency icu4j --configuration runtimeClasspath
  cli    -> No dependencies matching given input were found
  engine -> No dependencies matching given input were found
  daemon -> No dependencies matching given input were found

./gradlew :modules:cli:jar :modules:engine:jar
  utlxe-1.4.4.jar  63.08 MB -> 47.34 MB   (-15.74 MB)
  cli-1.4.4.jar             -> 20.56 MB
  both: 0 entries under com/ibm/, org/antlr/, org/stringtemplate/, org/abego/
  utlxe keeps org/objectweb/asm/ (107 entries) -- the COMPILED strategy, untouched

./utlx transform t.utlx in.json   -> correct output, exit 0
./utlx udm --help                 -> the UDM text-format command still works

cd conformance-suite && python3 utlx/runners/cli-runner/simple-runner.py
  -> 593/593 tests passed, 100.0%

./gradlew test        (`test`, not `build`: see note 1 below)
  -> BUILD SUCCESSFUL in 2m 4s
     5123 tests, 0 failures, 0 skipped, across 19 modules
     stdlib 2382 · engine 1072 · core 468 · cli 212 · daemon 200 · analysis 172 · formats 545 ·
     schema 59 · bundle 13
```

The engine's 1,072 include all 425 parity fixtures across TEMPLATE, COPY and COMPILED — the set
that would notice if the compiled path had depended on anything removed here.

The on-disk saving (15.74 MB) exceeds the 14.70 MB of compressed payload because ~5,700 fewer
entries also removes their central-directory overhead.

Completed once the daemon was stopped:

```
./gradlew :modules:daemon:jar
  utlxd-1.4.4.jar  46.67 MB -> 30.93 MB   (-15.74 MB)
  0 entries under com/ibm/, org/antlr/, org/stringtemplate/, org/abego/
  logback.xml and ch/qos/logback/core/joran/sanity/Pair still present, Main-Class intact
  (the two things that produced a NoClassDefFoundError scare earlier in this project)

./gradlew :modules:cli:nativeCompile        -> BUILD SUCCESSFUL, image generated in 2m 31s
  native binary 85.97 MB -> 85.95 MB
  strings: 0 occurrences of com.ibm.icu, org.antlr.v4, stringtemplate, UDMLangParser
  ./utlx --version, a transform, and B33's regional canary all correct:
      eu "1.234,56" · fr "1<U+202F>234,56" (narrow no-break space) · nordic "1 234,56"

cd conformance-suite && python3 utlx/runners/cli-runner/simple-runner.py \
    --utlx-cli ../modules/cli/build/native/nativeCompile/utlx
  -> 593/593 tests passed, 100.0%     <- the B17/B33 gate, on the native binary

python3 scripts/check-no-pinned-versions.py   -> clean
```

**The native binary being unchanged in size is the finding, not a disappointment.** GraalVM's
reachability analysis had already excluded the entire ANTLR family, so removing it from the
classpath moved the image by ~20 KB of build metadata. The 15.7 MB was only ever paid by the
**jars** — which is precisely where it hurts, because those are what a container pulls and what
multiplies across replicas.

All three artifacts now:

| artifact | before | after | saving |
|---|---|---|---|
| `cli-1.4.4.jar` | ~36.3 MB | **20.56 MB** | −15.7 MB |
| `utlxe-1.4.4.jar` | 63.08 MB | **47.34 MB** | −15.74 MB |
| `utlxd-1.4.4.jar` | 46.67 MB | **30.93 MB** | −15.74 MB |
| native `utlx` | 85.97 MB | 85.95 MB | — (already excluded) |

**One correction about method.** An earlier draft of this report said no jar task had been run.
That was wrong in effect: `:modules:engine:test` resolves `project(":modules:cli")` through its
jar, so the probe test run rebuilt `cli-1.4.4.jar` at 14:15 **with the exclusion active**. The
CLI jar was therefore already ANTLR-free, and in use, for ten minutes before the fix was applied
— which is incidental evidence that the removal is safe, but it was not deliberate, and the
daemon jar was never at risk because nothing depends on that project.

## What to take from this

**A build plugin that silently does nothing is not free.** The `antlr` block reads as working
configuration — a heap size, generator arguments, an output directory, source-set wiring, two
task dependencies — and every line of it has been dead since it was written, while the plugin's
side effect quietly became the largest single thing in the product's artifacts.

`NO-SOURCE` is the tell, and it is easy to miss in a hundred-task build log. Worth a thought for
the release checklist: something that fails when a configured generator has no input, and
something that reports jar composition, would each have caught this years earlier than a
measurement taken for an unrelated reason.
