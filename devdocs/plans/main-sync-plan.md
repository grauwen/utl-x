# Syncing `development` → `main`: a per-directory decision list

**Status:** Plan — written 2026-11-29, nothing executed yet.
**Why it lives in `devdocs/`:** this is development-only process material and must never reach
`main` (AGENTS.md, *Documentation: `docs/` vs `devdocs/`*).
**Scope:** the user's stated target — *core and UTLXe* — not the IDE, not the website, not the book.

---

## 1. Where the branches actually stand

Measured, not assumed:

| | tip | date | Gradle version |
|---|---|---|---|
| `main` | `28cd8c30` CLA update | 2026-11-21 | **1.3.1** |
| `development` | `716c462b` updated help → demo files | 2026-11-28 | **1.4.4** |
| `reconcile/1.4` | `cfc55b24` 1.3.1 release prep | 2026-09-01 | 1.3.1 |

```
$ git merge-base main development
094339e0  2026-04-06  github workflows put to manually

$ git rev-list --left-right --count main...development
300     1009
```

**The branches forked on 2026-04-06 — nearly eight months ago**, and each has had real work
since: 300 commits on `main`, 1009 on `development`.

### The 300 "main-only" commits are not a problem

They are distinct SHAs, but their *content* is already on `development`:

```
$ comm -23 <(git ls-tree -r --name-only main        | grep ^docs/bugs-fixed/ | xargs -n1 basename | sort) \
           <(git ls-tree -r --name-only development | grep ^docs/bugs-fixed/ | xargs -n1 basename | sort)
(empty)
```

**Zero** bug reports exist on `main` and not on `development`; `development` has **91** more. Spot
check: B27 (XML prolog/epilog crash), fixed on `main` in that window, is present on both. So
`development` is a content superset, and the 300 commits are history, not lost work.

### `reconcile/1.4` is stale and should not be the base

It has **0 commits of its own** — it is a pointer at `main` as of 2026-09-01 — and `main` has
moved **6 commits** since:

```
$ git log --oneline $(git merge-base main reconcile/1.4)..main
28cd8c30 CLA update
41985e3d Update syntax.md
7976db42 Update syntax.md
c8c2ca19 Update CONTRIBUTING.md
11c8f933 Update CONTRIBUTING.md
fbd3b90b Update CONTRIBUTING.md
```

Branching again from today's `main` is correct. Keep `reconcile/1.4` for reference or delete it;
it carries nothing.

### The three files that a naive merge would destroy

Those 6 commits touched exactly three files, and **all three differ from `development`**:

| file | main vs development |
|---|---|
| `CLA.md` | differs |
| `CONTRIBUTING.md` | +63 / −77 |
| `docs/language-guide/syntax.md` | +188 / −53 |

`CONTRIBUTING.md` and `CLA.md`: **main wins** — they are the newer, deliberate edits.
`docs/language-guide/syntax.md`: **needs a real merge, not a side.** `development` legitimately
documents `%utlx 1.1` syntax that `main` has never seen, while `main` carries later editorial
fixes. Diff it by hand.

---

## 2. Creating the branch

```bash
# 1. make sure local main is current
git fetch origin
git switch main
git pull --ff-only origin main

# 2. branch from today's main — NOT from reconcile/1.4
git switch -c reconcile/1.4.4 main

# 3. push it so the work is recoverable from the start
git push -u origin reconcile/1.4.4
```

`reconcile/1.4.4` matches the existing `reconcile/1.4` naming and states which development version
is being reconciled in.

**Do not** `git merge development` into it. With an eight-month fork and 1009 commits, that merge
is unreviewable, and the point of this exercise is that only part of `development` belongs on
`main`. Bring content over per directory instead:

```bash
# per directory, from the branch:
git checkout development -- <path>        # take development's version wholesale
git diff main development -- <path>       # inspect before deciding
```

---

## 3. The per-directory decision list

Counts are tracked files per branch, measured with `git ls-tree -r --name-only`.

### Ships to main — the product

| directory | main | dev | decision |
|---|---|---|---|
| `modules/core` | — | — | **take** — the language: lexer, parser, interpreter, UDM, semantic validation |
| `modules/cli` | — | — | **take** — the `utlx` binary |
| `modules/engine` | — | — | **take** — UTLXe, the production runtime |
| `modules/analysis` | — | — | **take** — type inference, schema analysis |
| `modules/bundle` | — | — | **take** — `modules:engine` declares `implementation(project(":modules:bundle"))`; dropping it breaks the engine build |
| `stdlib` | 153 | 171 | **take** — 700 functions + 26 aliases |
| `formats` | 67 | 79 | **take** — xml json csv yaml xsd jsch avro protobuf odata osch tsch |
| `schema` | 8 | 8 | **take** — USDL, schema serializers |
| `proto` | 0 | 1 | **take** — the engine's stdio protobuf contract |
| `examples` | 454 | 780 | **take** — but see *Examples* below |
| `gradle`, `tools` | 2, 1 | 2, 1 | **take** — build infrastructure |
| `THIRD-PARTY-LICENSES` | 3 | 3 | **take** — license compliance |

### Ships, with editing required

| directory | main | dev | decision |
|---|---|---|---|
| `docs` | 86 | 255 | **take, then run the boundary linter.** `scripts/check-docs-boundary.py` must pass: no file under `docs/` may link into `devdocs/`, or the link is silently broken on `main`. `main` accumulated 22 such links before that rule existed. Resolve `syntax.md` by hand (above). |
| `conformance-suite` | 371 | 685 | **take `utlx/` and `utlxe/`; leave `lsp/`, `daemon-rest-api/`, `mcp-server/`, `theia-extension/`, `ide-udm/`.** The last four test the daemon and IDE, which do not ship on `main`. |
| `scripts` | 30 | 37 | **take selectively.** `check-docs-boundary.py` and `check-no-pinned-versions.py` must come. Scripts that drive the daemon or IDE must not. |
| `.github` | 7 | 12 | **take selectively.** The JVM/conformance and docs-boundary workflows ship. Wrapper CI ships only if `wrappers/` does. |
| root files | 20 | 29 | **take selectively.** `build.gradle.kts`, `settings.gradle.kts`, `README.md`, `LICENSE` yes. `CONTRIBUTING.md`/`CLA.md` keep **main's**. `AGENTS.md` references `devdocs/` paths — decide whether it ships at all (see *Open questions*). |

### Does not ship — development only

| directory | dev | reason |
|---|---|---|
| `devdocs` | 385 | **Never.** Hard rule in AGENTS.md, enforced in CI. |
| `theia-extension` | 137 | The IDE does not ship on `main` (AGENTS.md: IB/IF stay in devdocs). |
| `vscode-extension` | 11 | Same. |
| `playwright-mcp-server` | 17 | Demo/test tooling for the IDE. |
| `utlxe-ui` | 6 | The Admin UI image is built and published separately. |
| `mcp-server` | 43 | Daemon-adjacent; the daemon does not ship on `main`. |
| `modules/daemon` | — | `utlxd` (LSP + REST) — explicitly does not ship on `main`. |
| `website` | 745 | Published separately; 745 files of site build would swamp the repo. |
| `books` | 230 | The user's standing instruction: *"later I'll publish the book manually back to main"* — not part of this sync. |
| `test-corpora` | 72 | Large third-party corpora; keep out unless a shipped test needs them. |
| `test-data` | 12 | Scratch fixtures. |
| `vendor` | 1 | Vendored artefact; check what it is before shipping. |

---

## 4. Open questions — yours to decide, not mine

1. **`deploy/` (47 files).** The Azure Marketplace templates, Bicep, GCP terraform and the
   acceptance script. `main` is the public AGPL repo. Publishing the offer's internals — plan
   definitions, `createUiDefinition.json`, submission history with SHA-256 digests — may or may
   not be wanted in public. **Default: do not ship**, pending your call.
2. **`wrappers/` (40 files).** The .NET and Go clients customers embed. They are arguably product,
   not tooling, so they probably *should* ship — but their CI has never run green against 1.4.4
   (the `UTLXE_JAR_PATH` pin, CB14/IB09). **Ship only after one green run.**
3. **`AGENTS.md`.** Useful to contributors, but it describes `devdocs/`, the IDE and the daemon —
   things `main` will not contain. Either ship a trimmed version or leave it out.
4. **`examples/`.** 780 files on `development` vs 454 on `main`. Any example using `validate.*`
   requires `%utlx 1.1`; any example of an IDE or daemon workflow does not belong. Needs a pass,
   not a wholesale copy.
5. **Version number.** Merging this makes `main` **1.4.x** (currently 1.3.1). That also lifts the
   constraint recorded in AGENTS.md *Versioning: stay on 1.4.x* — the ceiling exists because
   `main` was on 1.3.x, so once `main` catches up, 1.5.0 becomes available for the next breaking
   change.

---

## 5. Verification before the branch is merged

Nothing here is finished until all of these pass **on the reconcile branch**:

```bash
./gradlew build -x :modules:cli:nativeCompile      # all module tests
cd conformance-suite && python3 utlx/runners/cli-runner/simple-runner.py
python3 scripts/check-docs-boundary.py             # no docs/ → devdocs/ links
python3 scripts/check-no-pinned-versions.py        # no restated versions
```

On `development` as of 2026-11-28 those stand at **5093 JVM tests / 0 failures**, **591/591
conformance**, docs linter at its 26-link baseline, and the version check clean. The reconcile
branch must match, with two differences expected and acceptable:

- fewer conformance tests, because the LSP/daemon/MCP suites are not coming;
- a lower docs broken-link baseline, because `docs/` will be smaller — re-baseline it, do not
  raise it.

**Run the gates serially.** The conformance runner shells out to `./utlx`, so a concurrent Gradle
build replaces the jar mid-run and produces failures that mean nothing (this cost a retracted
127-failure report on 2026-11-26). The same applies to a running `utlxd`: rebuilding its jar
under a live JVM kills it with `NoClassDefFoundError`.

---

## 6. Suggested order of work

1. Branch `reconcile/1.4.4` from `main`; push it.
2. Take the unambiguous code directories: `modules/{core,cli,engine,analysis,bundle}`, `stdlib`,
   `formats`, `schema`, `proto`, `gradle`, `tools`, `THIRD-PARTY-LICENSES`.
3. Take `build.gradle.kts` + `settings.gradle.kts`, then get it **compiling** before anything else.
4. Take `conformance-suite/utlx` + `utlxe`; get the suite green.
5. Take `docs`, resolve `syntax.md` by hand, keep main's `CONTRIBUTING.md`/`CLA.md`, run the
   boundary linter and re-baseline.
6. Take `examples` with a filtering pass; take the two `scripts/check-*.py`.
7. Decide the four open questions above.
8. Run all four gates serially, then open the PR `reconcile/1.4.4` → `main`.
