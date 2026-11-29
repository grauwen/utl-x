# Syncing `development` → `main` via `uat`: decisions and execution

**Status:** **Phases 0–4 executed** 2026-11-29. Phases 5–7 outstanding. Branch `uat` created from
`main`; five commits on it so far. §6 records what executing the plan proved wrong about the plan.
**Why it lives in `devdocs/`:** development-only process material, and it must never reach `main`
(AGENTS.md, *Documentation: `docs/` vs `devdocs/`*).
**Scope:** core and UTLXe. Not the IDE, not the daemon, not the website, not the book.

---

## 1. The branch name: `uat`, because that is what worked last time

The previous promotion used a `uat` staging branch, and `main`'s history still shows it:

```
2026-04-06   1f9e8b41  Merge branch 'development' into uat
2026-04-07   4115097a  Merge uat into main: UTL-X 1.0.0 release
```

`uat` was deleted afterwards — correct lifecycle for a staging branch. The name says what the
branch is *for*: a candidate assembled and **accepted** before it reaches `main`. "Reconcile"
describes the mechanics instead, and `reconcile/1.4` then sat untouched from September to November
precisely because nothing in its name implied a finish line. It held **0 commits of its own** and
was deleted.

Note that `2026-04-06` is also `git merge-base main development` — the last promotion is exactly
where the branches parted.

---

## 2. Where things stand

| | tip | date | Gradle version |
|---|---|---|---|
| `main` | `28cd8c30` CLA update | 2026-11-21 | **1.3.1** |
| `development` | `e67670bc` devdocs: per-directory plan | 2026-11-29 | **1.4.4** |
| `uat` | `28cd8c30` (= main) | created 2026-11-29 | 1.3.1 |

```
$ git merge-base main development
094339e0  2026-04-06  github workflows put to manually

$ git rev-list --left-right --count main...development
300     1009
```

Eight months of divergence, 300 commits on `main`, 1009 on `development`.

### `main`'s 300 commits are history, not lost work

```
$ comm -23 <(git ls-tree -r --name-only main        | grep ^docs/bugs-fixed/ | xargs -n1 basename | sort) \
           <(git ls-tree -r --name-only development | grep ^docs/bugs-fixed/ | xargs -n1 basename | sort)
(empty)
```

**Zero** bug reports exist on `main` and not `development`; `development` has **91** more. B27,
fixed on `main` during the divergence, is present on both. So the content was carried across; only
the commits differ. **Do not `git merge development`** — with 1009 commits and a partial scope it
is unreviewable, and most of `development` must not ship.

### Only 22 files exist on `main` and not on `development`

Each decided, in §4.

### `main` is already clean of everything that must not ship

`modules/daemon`, `conformance-suite/{lsp,daemon-rest-api,mcp-server,theia-extension,ide-udm}` and
`devdocs` are all **absent** on `main`. Nothing has to be deleted to keep them out.

### Two things found by inspection, both important

**UTLXe has never shipped to `main`.** `main`'s `modules/` contains only `analysis`, `cli`, `core`.
So `modules/engine` and `modules/bundle` are **additions**, not updates — this promotion is the
first time the production runtime reaches `main` at all.

**`main`'s `settings.gradle.kts` is already inconsistent.** It declares

```kotlin
include("modules:daemon")   // directory ABSENT on main
include("modules:engine")   // directory ABSENT on main
```

so it references two modules `main` does not contain. Taking `development`'s settings file and
adding `engine` + `bundle` fixes half of that; the `modules:daemon` include must be **deleted**,
because the daemon is not coming.

---

## 3. Per-directory decisions

### Ships — the product

| path | main | dev | note |
|---|---|---|---|
| `modules/core` | ✓ | ✓ | the language: lexer, parser, interpreter, UDM, semantic validation |
| `modules/cli` | ✓ | ✓ | the `utlx` binary |
| `modules/analysis` | ✓ | ✓ | type inference, schema analysis |
| `modules/engine` | — | ✓ | **new on main** — UTLXe, the production runtime |
| `modules/bundle` | — | ✓ | **new on main** — `modules:engine` declares `implementation(project(":modules:bundle"))`; omitting it breaks the engine build |
| `stdlib` | 153 | 171 | 700 functions + 26 aliases |
| `formats` | 67 | 79 | xml json csv yaml xsd jsch avro protobuf odata osch tsch |
| `schema` | 8 | 8 | USDL, schema serializers |
| `proto` | — | 1 | the engine's stdio protobuf contract |
| `gradle`, `tools`, `THIRD-PARTY-LICENSES` | ✓ | ✓ | build infrastructure, licence compliance |

### Ships, with editing

| path | note |
|---|---|
| `docs` | take **additively** — `main` has files worth keeping (§4). Then `scripts/check-docs-boundary.py` must pass: no `docs/` → `devdocs/` link, or it is silently broken on `main`. |
| `conformance-suite/utlx`, `conformance-suite/utlxe` | the two suites that test shipped code. **Not** `lsp/`, `daemon-rest-api/`, `mcp-server/`, `theia-extension/`, `ide-udm/`. |
| `settings.gradle.kts` | take, then **delete `include("modules:daemon")`**. |
| `scripts` | selectively. `check-docs-boundary.py` and `check-no-pinned-versions.py` must come; daemon/IDE drivers must not. |
| `.github` | selectively. JVM/conformance and docs-boundary ship; wrapper CI only if `wrappers/` ships. |
| root files | `build.gradle.kts`, `gradle.properties`, `gradlew*`, `README.md` yes. `CONTRIBUTING.md` / `CLA.md` keep **main's** (§4). |

### Does not ship

| path | dev files | reason |
|---|---|---|
| `devdocs` | 385 | **never** — hard rule, enforced in CI |
| `modules/daemon` | — | `utlxd` (LSP + REST) does not ship on `main` |
| `theia-extension`, `vscode-extension`, `playwright-mcp-server`, `utlxe-ui` | 171 | IDE and UI; IB/IF stay in `devdocs` |
| `mcp-server` | 43 | daemon-adjacent |
| `website` | 745 | published separately |
| `books` | 230 | *"later I'll publish the book manually back to main"* — out of scope. `main` already has two PDFs; leave them. |
| `test-corpora`, `test-data`, `vendor` | 85 | large fixtures / scratch |

### Open — your call, defaults marked

1. **`deploy/` (47 files)** — Azure Marketplace templates, Bicep, GCP terraform, submission history with SHA-256 digests. `main` is public. **Default: do not ship.**
2. **`wrappers/` (40 files)** — the .NET and Go clients customers embed; arguably product. But their CI has never run green against 1.4.4 (the `UTLXE_JAR_PATH` pin, CB14/IB09). **Ship only after one green run.**
3. **`AGENTS.md`** — useful to contributors, but it documents `devdocs/`, the IDE and the daemon, none of which `main` will contain. Ship trimmed, or not at all.
4. **`examples/`** — 780 vs 454. Anything using `validate.*` needs `%utlx 1.1`; IDE/daemon workflows do not belong. Filter, do not copy wholesale.
5. **Version** — this makes `main` **1.4.x**, which lifts the ceiling recorded in AGENTS.md *Versioning: stay on 1.4.x*. Once `main` catches up, 1.5.0 becomes available for the next breaking change.

---

## 4. The 22 `main`-only files, each decided

```
$ comm -23 <(git ls-tree -r --name-only main | sort) <(git ls-tree -r --name-only development | sort)
```

**Keep** — an additive `git checkout development -- docs examples` preserves these automatically:

```
books/UTL-X One Language All Formats.pdf        books/UTLXe on Azure.pdf
conformance-suite/.github/workflows/release.yml
conformance-suite/utlx/validation-tests/level1-syntax/missing_comma_in_object.yaml
docs/examples/README.md                          docs/examples/idoc/IDOC-meta-data.md
docs/examples/idoc/sap-idoc-integration-study.md docs/images/utlx-icon.png
examples/json/array-schema.json                  examples/json/expected-output.json
examples/json/generated-schema.json              examples/json/wrong-expected-output.json
examples/utlx/miscellaneous/*.utlx  (7 files)    examples/utlx/miscellaneous/customer.xsd
```

**Delete** — two exceptions:

| file | why |
|---|---|
| `docs/features/IF02-ide-xslt-migration-assistant.md` | an **IF** doc, which belongs in `devdocs/`. `development` already has it at `devdocs/features/IF02-…`. `main`'s copy predates the boundary rule. |
| `docs/index.md` | `development` replaced it with `docs/README.md` — 214 lines against main's 50. No site config exists in either branch (no mkdocs/_config), nothing links to `index.md`, and GitHub renders `README.md` when browsing `docs/`. |

**Keep `main`'s version** — the three files edited *after* the branch point:

| file | main vs development |
|---|---|
| `CLA.md` | differs → keep main's |
| `CONTRIBUTING.md` | +63 / −77 → keep main's |
| `docs/language-guide/syntax.md` | +188 / −53 → **merge by hand**: `development` adds `%utlx 1.1` syntax `main` has never seen, `main` has later editorial fixes |

---

## 5. Progress

| phase | state | commit |
|---|---|---|
| 0 — recoverable point | done | tag `uat-start` |
| 1 — code, exact replace | done | `13295051` — 310 files, +40388/−1953 |
| 2 — build files | done | `8002b6de` — 2 files; `include("modules:daemon")` removed |
| 3 — conformance | done | `4af9d185` — 202 files; `utlx` + `utlxe` |
| 4 — docs | done | `20725122` (224 files) and `c9b46779` (`syntax.md` merge) |
| 5 — examples, root files, workflows | done | `f9286c5f` — 358 files |
| 6 — the gates (five, see §6.11) | **all green** | — |
| 7 — prove nothing unwanted arrived | **passed** | — |

Final gate results on `uat`:

| gate | result |
|---|---|
| `./gradlew clean build -x nativeCompile` | 12m 57s — **4898 tests, 0 failures** |
| `./gradlew :modules:cli:nativeCompile` | 4m 11s — binary verified working |
| conformance corpus | **591/591**, identical to `development` |
| `check-docs-boundary.py` | 4/4 at the 26 baseline |
| `check-no-pinned-versions.py` | clean |
| `ConformanceStrategyParityTest` (within the build) | 423/423 |

The proposal: **1097 files changed, +115621/−3383, in 6 commits.** Thirteen directories that must
not ship are at zero tracked files; the two intended exceptions are `books` (main's two PDFs) and
`proto` (the engine's protobuf contract).

Gates as measured on `uat` after Phase 3: **4898 tests, 0 failures** (not 5093 — see §6.7) and
**423 parity tests, 0 failures**; `check-docs-boundary.py` 4/4 at the 26 baseline. Build time
7m 41s. `modules/engine` and `modules/bundle` compile and pass on a `main`-derived tree for the
first time.

## 6. What executing the plan proved wrong about the plan

Recorded because each of these cost time, and because the next promotion will hit them again.

**6.1 Phase 2's verification was wrong — it cannot be `./gradlew build`.**
`build` runs tests, and `ConformanceStrategyParityTest` reads the conformance corpus that Phase *3*
brings. Running it after Phase 2 fails with the corpus still at `main`'s:

```
only 336 fixtures loaded from conformance-suite/utlx/tests, expected at least 390
compiled coverage dropped to 324, floor is 362 — the parity assertions would still pass by
  running the interpreter three times, so this floor is the only thing that notices
```

Both are **vacuity guards**, and the second is the instructive one: without that floor the parity
test would have passed while silently running the interpreter three times. Phase 2 must verify
**compilation only** (`./gradlew assemble -x :modules:cli:nativeCompile`, or the `compileKotlin` /
`compileTestKotlin` tasks); the full `build` belongs after Phase 3.

**6.2 Phase 2 names five files; only two are work.**
`gradlew` and `gradlew.bat` are byte-identical between the branches, and **`gradle.properties` does
not exist on `development` at all**. That last one matters more than it looks: `git checkout <ref>
-- a b c` refuses the **entire** command when one pathspec misses, so the first attempt took
nothing and printed only `error: pathspec 'gradle.properties' did not match`.

**6.3 Phase 4 cannot verify itself — the linter arrives in Phase 5.**
`scripts/check-docs-boundary.py` is not on `main`. The two check scripts must be pulled forward
into Phase 4, which is where the docs change needs checking.

**6.4 `CONTRIBUTING.md` and `CLA.md` need no action whatever.**
`uat` is branched from `main`, so they are already `main`'s. `git checkout main -- …` is a no-op.
The plan presented this as a step; it is simply a consequence of the branch point.

**6.5 A file cannot be "kept" inside an exact-replaced path.**
§4 listed `conformance-suite/utlx/validation-tests/level1-syntax/missing_comma_in_object.yaml`
under *keep*, and Phase 3 then exact-replaces `conformance-suite/utlx`, which deletes it. The two
instructions contradict each other and the mechanic won silently.

As it happens the right thing occurred: that fixture asserted a **parse error for syntax that is
now legal**. Development replaced it with `newline_separated_properties.yaml`, whose header says
*"F02 (1.1.0, May 2026) deliberately made the comma optional … the old expectation inverted
silently."* So the *keep* classification was wrong on the merits too. The lesson stands regardless:
when a path is exact-replaced, every main-only file beneath it goes, and that must be checked
rather than assumed.

**6.6 `docs/` needed two link edits the plan did not predict.**
Taking `development`'s docs onto a `main` base broke the boundary linter at 27 against its 26
baseline, in both directions:

| file | edit | why |
|---|---|---|
| `docs/README.md` | re-link *CLI Reference* | `development` de-links it because the page lives outside `docs/` there; `docs/cli/cli-reference.md` **does** ship here |
| `docs/language-guide/README.md` | de-link `../../CLAUDE.md` | `CLAUDE.md` is development-only agent tooling and is not on this branch |

Expect this class of edit on every promotion: a de-link stub whose target *does* ship must be
restored, and a live link whose target does *not* ship must be de-linked.

**6.7 Test totals must come from git, not from `build/` output.**
An aggregation over `*/build/test-results/` reported **5093** tests on `uat`, including a
`modules/daemon` module that is not on this branch. Those 195 results were **stale artifacts** from
a build on `development` four days earlier: `modules/daemon/` still exists on disk holding only
`bin/` and `build/`, with no `src/` and nothing tracked. The real figure is **4898**.
Run `./gradlew clean build -x :modules:cli:nativeCompile` before the PR, which also removes that
orphaned directory.

**6.8 `syntax.md` needed a three-way merge, and picking lines by hand would have been wrong.**
The plan said "merge by hand". Doing that would have reintroduced bad documentation. `main`'s two
post-branch commits left it 1033 lines against `development`'s 1168, with 50 lines unique to `main`
and 150 to `development` — but two of `main`'s "unique" items are present in the **common
ancestor** and were deliberately deleted by `development`:

| `main` says | `development` says | verdict |
|---|---|---|
| `❌ Hyphens not allowed` | *"A hyphen **is** an identifier character, so that a path can address the data you actually have"* | `main` is **stale**; verified — `let my-var = 10` → `10`, `$input.my-key` → `1` |
| a flat reserved-keyword list | `### Reserved Keywords` + *"a reserved word is fine as a property name"* | `development` rewrote it |

`git merge-file` against the merge-base gets this right automatically, because it can tell a
deletion from an absence:

```bash
MB=$(git merge-base main development)
git show "$MB":docs/language-guide/syntax.md > base.md
git show main:...  > main.md ; git show development:... > dev.md
cp dev.md merged.md && git merge-file merged.md base.md main.md
```

One conflict resulted — both branches add a `### Predicates` section at the same point — resolved
by keeping **both** contributions, since they are complementary: `development`'s
*"Recursive Descent — not supported"* (B49) and `main`'s *Predicates* section with the
`NOT SUPPORTED, and not planned` reasoning and the `filter(…)` replacements. `main`'s is 1.0-era
documentation `development` never received, and is worth preserving.

**Use `git merge-file` for every file where both branches have content.** Hand-picking cannot
distinguish "the other side never had this" from "the other side removed this on purpose".

**6.9 Phase 5 has one more item than listed: the root `./utlx` wrapper.**
`main`'s copy pins `cli-1.3.1.jar`, so on `uat` it fails with *"CLI JAR not found"* — the CB14
defect, on the file used to test everything by hand. Take `development`'s version, which resolves
the newest jar.

**6.11 The gate list is five, not four — native compile was missing.**
AGENTS.md documents `./gradlew build` and treats `nativeCompile` as a separate manual step, so it
was excluded from every run here. That is right while iterating and wrong for a release candidate:
the native binary is the artefact a user downloads, and `native-build.yml` ships to `main`. It
passed (4m 11s), and the binary was then exercised rather than merely built — `--version`,
a transform, `validate.*`, and `functions --format json` returning 726 entries, that last one
because resource inclusion is a classic native-image failure and the catalogue is a generated
resource. Add it to Phase 6.

**6.12 After dropping a module from `settings.gradle.kts`, `gradle clean` can no longer clean it.**
`modules/daemon/` survived a full `clean build` holding `bin/` and `build/` with no `src/` and
nothing tracked — Gradle only cleans projects it still knows about, and Phase 2 removed that one.
The stale `build/test-results/` then inflated any count taken from build output: an aggregation
reported **5093** tests where the real figure is **4898**, the difference being 195 daemon results
from a `development` build four days earlier. Delete the directory by hand (`rm -rf modules/daemon`
— it is gitignored and untracked) and take counts from git, not from `build/`.

**6.13 Conformance does not shrink, and expecting it to was wrong.**
The plan predicted "fewer conformance tests, because the LSP/daemon/MCP suites are not coming".
`uat` reports **591/591 — identical to `development`**. `simple-runner.py` only ever ran the
`conformance-suite/utlx` corpus, which is taken in full; the LSP, daemon-REST and MCP suites have
their own runners and were never part of that number. Remove the caveat from Phase 6.

**6.10 Git hygiene, learned the hard way.**
Two mistakes, both avoidable:

- an edit made in the working tree is **not** in the commit unless it is staged. A linter that
  reads the worktree will pass while the commit is broken. Verify with
  `git stash -q -u && python3 scripts/check-docs-boundary.py ; git stash pop -q`, which tests
  `HEAD` rather than your desk.
- `git commit --amend` rebuilds the commit from the **whole index**, so it absorbs anything else
  staged. Use `git commit -m … -- <paths>` for every commit in this migration; the `--` form
  cannot pick up a file you did not name.

## 7. Execution

### The mechanic that matters

`git checkout development -- <dir>` **adds and overwrites; it never deletes.** A file on `main`
but not `development` survives silently. So there are two different operations:

```bash
# EXACT: make the path identical to development (use for code)
take() { rm -rf "$1" && git checkout development -- "$1" && git add -A "$1"; }

# ADDITIVE: overlay development, keeping main-only files (use for docs, examples)
git checkout development -- <dir>
```

### Phase 0 — a recoverable point

```bash
git switch uat
git status --porcelain          # must be empty
git tag uat-start               # undo: git reset --hard uat-start
```

### Phase 1 — code, exactly

```bash
take modules/core
take modules/cli
take modules/analysis
take modules/engine            # new on main
take modules/bundle            # new on main
take stdlib
take formats
take schema
take proto
take gradle
take tools
take THIRD-PARTY-LICENSES
git commit -m "uat: core, cli, analysis, engine, bundle, stdlib, formats, schema from development"
```

### Phase 2 — build files, daemon removed, then prove it COMPILES

Two files, not five: `gradlew`/`gradlew.bat` are identical between branches and
`gradle.properties` does not exist on `development` (§6.2).

```bash
git checkout development -- build.gradle.kts settings.gradle.kts
# delete this line from settings.gradle.kts — the module is not coming:
#   include("modules:daemon")  // UTLXD - unified daemon with LSP + REST API + CLI

# COMPILE only. `build` runs tests, and the engine's parity test needs Phase 3's corpus (§6.1).
./gradlew assemble -x :modules:cli:nativeCompile

git commit -m "uat: build files; drop modules:daemon from settings (daemon does not ship on main)" \
  -- build.gradle.kts settings.gradle.kts
```

Check every included project exists before compiling — `main`'s settings referenced two modules it
did not contain:

```bash
python3 -c 'import re,pathlib; s=pathlib.Path("settings.gradle.kts").read_text(); [print(("ok   " if (pathlib.Path(m.group(1).replace(":","/"))/"build.gradle.kts").exists() else "MISS "), m.group(1)) for m in re.finditer(r"^include\(\"([^\"]+)\"\)", s, re.M)]'
```

**Stop here if it does not compile.** Everything after is docs and fixtures; there is no value in
layering them onto a broken build.

### Phase 3 — conformance

```bash
take conformance-suite/utlx
git checkout development -- conformance-suite/utlxe \
    conformance-suite/requirements.txt conformance-suite/test-case-schema.json \
    conformance-suite/CONFORMANCE-SUITES.md
# the full test run belongs HERE, now that the corpus is in place (§6.1)
./gradlew build -x :modules:cli:nativeCompile
cd conformance-suite && python3 utlx/runners/cli-runner/simple-runner.py; cd ..

git commit -m "uat: conformance utlx + utlxe suites" -- conformance-suite
```

`take` exact-replaces, so every `main`-only file under `conformance-suite/utlx` is deleted —
including one §4 listed as *keep* (§6.5). Check deliberately rather than assume:

```bash
comm -23 <(git ls-tree -r --name-only main -- conformance-suite/utlx | sort) \
         <(git ls-tree -r --name-only development -- conformance-suite/utlx | sort)
```

### Phase 4 — docs, additively; the linter comes with it

`CONTRIBUTING.md` and `CLA.md` need **no action** — `uat` is branched from `main`, so they are
already `main`'s (§6.4).

```bash
# the check scripts first: Phase 4 cannot verify itself without them (§6.3)
git checkout development -- scripts/check-docs-boundary.py scripts/check-no-pinned-versions.py

git checkout development -- docs                      # NO rm -rf — main-only pages must survive
git rm -q docs/features/IF02-ide-xslt-migration-assistant.md
git rm -q docs/index.md
```

Then the boundary edits (§6.6): a de-link stub whose target ships must be restored, and a live link
whose target does not ship must be de-linked. Here that was *CLI Reference* in `docs/README.md` and
`../../CLAUDE.md` in `docs/language-guide/README.md`.

`syntax.md` needs a **three-way merge**, not a hand-pick (§6.8):

```bash
MB=$(git merge-base main development); D=/tmp/syntax-merge; mkdir -p $D
git show "$MB":docs/language-guide/syntax.md > $D/base.md
git show main:docs/language-guide/syntax.md > $D/main.md
git show development:docs/language-guide/syntax.md > $D/dev.md
cp $D/dev.md $D/merged.md
git merge-file -L development -L ancestor -L main $D/merged.md $D/base.md $D/main.md
# resolve any conflict, then:
cp $D/merged.md docs/language-guide/syntax.md
```

Verify against `HEAD`, not the worktree (§6.10):

```bash
git add -A docs scripts
git commit -m "uat: docs and check scripts from development" -- docs scripts
git stash -q -u && python3 scripts/check-docs-boundary.py ; git stash pop -q
```

### Phase 5 — the rest, selectively

```bash
git checkout development -- examples                  # additive — keeps main's miscellaneous/*
git checkout development -- README.md
git checkout development -- utlx utlx.bat utlx.ps1    # §6.9: main's root wrapper pins cli-1.3.1.jar
git checkout development -- .github/workflows/        # then delete daemon/IDE/wrapper workflows
```

### Phase 6 — all four gates, SERIALLY

```bash
./gradlew build -x :modules:cli:nativeCompile
cd conformance-suite && python3 utlx/runners/cli-runner/simple-runner.py; cd ..
python3 scripts/check-docs-boundary.py
python3 scripts/check-no-pinned-versions.py
```

Serially, not in parallel. The conformance runner shells out to `./utlx`, so a concurrent Gradle
build replaces the jar mid-run and produces failures that mean nothing — this cost a retracted
127-failure report on 2026-11-26. The same hazard applies to a running `utlxd`: rebuilding its jar
under a live JVM kills it with `NoClassDefFoundError`.

On `development` these stand at **5093 JVM tests / 0 failures**, **591/591 conformance**, docs
linter at its 26-link baseline, version check clean. `uat` should match, with two expected
differences: fewer conformance tests (the LSP/daemon/MCP suites are not coming) and a lower
docs broken-link baseline (`docs/` is smaller).

### Phase 7 — prove nothing unwanted came along

```bash
for p in devdocs theia-extension vscode-extension mcp-server modules/daemon website \
         test-corpora test-data vendor utlxe-ui playwright-mcp-server; do
  printf "%-24s %s\n" "$p" "$(git ls-files "$p" | wc -l)"      # every one must be 0
done
git diff --stat main uat | tail -1                              # the size of the proposal
```

### Then

```bash
git push -u origin uat
# open the PR uat → main, titled like the precedent:
#   Merge uat into main: UTL-X 1.4.4 release
# after merging, delete uat — as was done in April
```
