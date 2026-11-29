# Syncing `development` → `main` via `uat`: decisions and execution

**Status:** plan + recipe. Branch `uat` created 2026-11-29 from `main`; no content moved yet.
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

## 5. Execution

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

### Phase 2 — build files, daemon removed, then PROVE it compiles

```bash
git checkout development -- build.gradle.kts settings.gradle.kts gradle.properties gradlew gradlew.bat
# delete this line from settings.gradle.kts — the module is not coming:
#   include("modules:daemon")  // UTLXD - unified daemon with LSP + REST API + CLI
./gradlew build -x :modules:cli:nativeCompile
git commit -am "uat: build files; drop modules:daemon from settings (daemon does not ship on main)"
```

**Stop here if it does not compile.** Everything after is docs and fixtures; there is no value in
layering them onto a broken build.

### Phase 3 — conformance

```bash
take conformance-suite/utlx
git checkout development -- conformance-suite/utlxe \
    conformance-suite/requirements.txt conformance-suite/test-case-schema.json \
    conformance-suite/CONFORMANCE-SUITES.md
cd conformance-suite && python3 utlx/runners/cli-runner/simple-runner.py; cd ..
git add -A conformance-suite && git commit -m "uat: conformance utlx + utlxe suites"
```

### Phase 4 — docs, additively, then the four decisions

```bash
git checkout development -- docs                      # NO rm -rf
git checkout main -- CONTRIBUTING.md CLA.md           # main wins
git rm -q docs/features/IF02-ide-xslt-migration-assistant.md
git rm -q docs/index.md
git diff main development -- docs/language-guide/syntax.md    # merge by hand
python3 scripts/check-docs-boundary.py                # expect a LOWER baseline — re-baseline, never raise
git add -A docs && git commit -m "uat: docs; keep main's CONTRIBUTING/CLA; drop IF02 and index.md"
```

### Phase 5 — the rest, selectively

```bash
git checkout development -- examples                  # additive — keeps main's miscellaneous/*
git checkout development -- scripts/check-docs-boundary.py scripts/check-no-pinned-versions.py
git checkout development -- README.md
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
