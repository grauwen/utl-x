# Plan: top up `uat` with the fixes made after it was prepared

**Written 2026-12-12.** Small, surgical follow-on to
[`main-sync-plan.md`](main-sync-plan.md) — `uat` is already a curated subset of `development`;
this only adds what landed afterwards.

**Scope.** `uat`'s tip `070e493f` is development's `3cbf1b91` ("repaired workflows", 2026-11-29).
Everything on `development` after that point is **24 commits / 63 changed files**, of which
**36 files belong on `uat`** and **27 must not cross**.

---

## 1. What goes over

Ten commits are **100% shippable** and can be cherry-picked as they are, oldest first:

| commit | what |
|---|---|
| `71e172e9` | README — main's edition restored, development's additions merged |
| `7296562c` `290ab6aa` `831abe23` `99ab55b2` | **EB25** — engine GC policy, `utlxe` launchers, `applicationName` |
| `6469d4dc` `5f41240f` | doc and script follow-ups to EB25 |
| `91e67659` `3b6cc5ff` | **B14** and **B47** report corrections |
| `50560163` | **EB26** — Windows path separators in the parity suite |
| `4ec8ea1d` | **B75** — the ANTLR toolchain removed from every jar |

One commit is **mixed** and is the only real trap: **`c09dfdc7` (CB15)** carries 14 shippable
files and 8 that must not cross. Do **not** cherry-pick it. Take its files by path:

```bash
git checkout development -- \
  conformance-suite/CONFORMANCE-SUITES.md conformance-suite/utlxe/README.md \
  docs/bugs-fixed/CB15-*.md docs/cli/cli_quickstart.md docs/release/version-release-plan.md \
  examples/utlxe/customer-api.utlxp/run-test.sh \
  examples/utlxe/fulfillment-pipeline.utlxp/run-test.sh \
  examples/utlxe/order-enrichment.utlxp/run-test.sh examples/utlxe/run-all-tests.sh \
  scripts/benchmark-cli.sh scripts/check-no-pinned-versions.py scripts/cli_build_script.sh \
  scripts/test-cli-comprehensive.sh scripts/test_stdlib_integration.sh
```

If cherry-picking turns messy, the whole port can be done this way instead — it is how `uat` was
built in the first place (`13295051` "uat: core, cli, … from development"), and naming what comes
over is leak-proof by construction, where excluding is not.

New paths `uat` does not have yet and should gain: `modules/engine/scripts/utlxe{,.bat}`, the root
`utlxe`, `utlxe.bat`, `utlxe.ps1`, and four new reports under `docs/bugs-fixed/`
(B75, CB15, EB25, EB26).

## 1a. The README question, checked (2026-12-12)

*"The one on uat came from main and has potentially moved back to development — check double."*
Checked, and the assumption does not hold for `README.md`: **uat has the stalest edition of the
three.**

| | lines | retains of main's 404 non-blank lines | version it advertises |
|---|---|---|---|
| `main` | 678 | — | 1.3.1 |
| `uat` | **601** | **72%** | **1.4.0** |
| `development` | 736 | **97%** | 1.4.5 |

`uat:README.md` is byte-identical to `development:README.md` *before* `71e172e9` — it is
development's old edition, not main's. It still carries a 1.4.0 badge, "UTL-X version 1.4.0" and
"**Current Version**: 1.4.0", which is neither where main is nor where the release is going.

`71e172e9` did what its message claims: development keeps 395 of main's 404 lines and adds 55.
The nine it drops are the *same constructs* with the version moved on — verified by counting them
on both sides: version badge, `curl …/v1.3.1/…`, the release-tag line, the `# UTL-X CLI v1.3.1`
banner and `Current Version` all appear in development too, at 1.4.5. **Nothing of main's was
lost.** So porting `71e172e9` is not optional housekeeping: it is the only thing that stops uat
carrying a 1.4.0 README into main.

The same check across the other "main is the lead" documents:

| file | main | uat | development | note |
|---|---|---|---|---|
| `docs/getting-started/installation.md` | 299 | **600** | 299 | uat has the bloated pre-restore edition; `6469d4dc` fixes it |
| `docs/language-guide/overview.md` | 345 | **623** | 345 | development is **byte-identical to main**; porting makes uat match exactly |
| `docs/comparison/vs-cel.md` | 250 | 250 | 250 | uat vs development differ on **one line**: the footer, `April 2026 — v1.0.1` → `November 2026 — v1.4.5` |
| `docs/README.md` | **50** | 214 | 214 | uat and development are near-identical; note the PR replaces main's 50-line file with the 214-line one — deliberate, decided earlier |
| `docs/community/faq.md` | absent | 685 | 683 | main does not carry it |
| `QUICKSTART.md` | 170 | 170 | 220 | **uat == main here**, development diverges — and it is *outside this port* (unchanged since the port point). Decide separately |

So: no file in the port set would push a *main* edition backwards. The one place where uat
genuinely matches main and development does not is `QUICKSTART.md`, and that file is not being
ported.

## 2. What must not cross, and why

| left behind | why |
|---|---|
| `devdocs/**` — IB10, IB11, the seam proposal, two plans, the Paris deck | development-only by the hard boundary; `uat` has no `devdocs/` at all |
| `modules/daemon/**` — IB10's `RestApiServer`, IB11's `StartCommand` + test | the daemon does not ship; `8002b6de` dropped `modules:daemon` from `uat`'s `settings.gradle.kts` and the sources are absent |
| `books/**` — `books/README.md`, the whole new `books/extending/` | `uat` carries **two released PDFs only** (`UTL-X One Language All Formats.pdf`, `UTLXe on Azure.pdf`) — no sources, no README. A Typst source tree would be a new shape on `main` |
| `conformance-suite/daemon-rest-api/**`, `conformance-suite/mcp-server/**` | absent from `uat`; those suites exercise the daemon and the MCP server |
| `wrappers/**`, `test-corpora/**` | absent from `uat` |

The last three are the easy ones to get wrong, because the *parent* directories (`books/`,
`conformance-suite/`, `docs/`) **do** ship. The rule is per-path, not per-top-level-directory.

## 3. The leak gate — run on `uat` after porting

```bash
git checkout uat
test -e devdocs && echo "LEAK: devdocs"            || echo "ok devdocs absent"
test -e AGENTS.md && echo "LEAK: AGENTS.md"        || echo "ok AGENTS.md absent"
test -e CLAUDE.md && echo "LEAK: CLAUDE.md"        || echo "ok CLAUDE.md absent"
test -e modules/daemon && echo "LEAK: daemon"      || echo "ok daemon absent"
test -e theia-extension && echo "LEAK: theia"      || echo "ok theia absent"
test -e website && echo "LEAK: website"            || echo "ok website absent"
test -e books/extending && echo "LEAK: book src"   || echo "ok books unchanged"
grep -rl "devdocs/" docs/ | sed 's/^/LEAK (link): /' || true
python3 scripts/check-docs-boundary.py
python3 scripts/check-no-pinned-versions.py
```

`check-docs-boundary.py` is the one that matters most: it fails on any `docs/` → `devdocs/` link
and on the broken-link count rising above its ratcheting baseline (**25**). Note the ported
`scripts/check-docs-boundary.py` is itself part of the port.

## 4. Three content caveats, not file leaks

The four new reports are shippable, but three of them *describe* things that do not exist on
`main`. Prose, not links — the linter will not catch them, and a reader will notice:

- **CB15** names the `daemon-rest-api` runner, `utlxd-1.4.0.jar`, and `devdocs/archive` as
  directories the guard sweeps. On `main` none of those exist.
- **B75** quotes `utlxd-1.4.4.jar`'s before/after size in two tables.
- **EB25** lists `utlxd` in its launcher comparison.

Each is one or two lines. Decide before the PR: trim them for `main`, or accept that a bug report
describes the whole development tree. **Recommendation: leave B75 and EB25, trim CB15's two
daemon/devdocs rows** — CB15 is the one where a reader could try to run something that is not
there.

## 5. Version

Both branches are **1.4.4**. The release notes, `AGENTS.md` and the closed GitHub issues all say
the next release is **1.4.5**, and the issues were closed with "fixed in 1.4.5". So the bump is a
deliberate step of its own, after the port and before the PR — `docs/release/version-release-plan.md`
(itself part of this port, updated by CB15) carries the current file list.

## 6. Re-gate `uat`

```bash
./gradlew build
cd conformance-suite && python3 utlx/runners/cli-runner/simple-runner.py
./gradlew :modules:cli:nativeCompile      # B75 touches modules/core's build
```

Expect `uat`'s test total to be **lower than development's 5123** — it has no `modules:daemon`
(200 tests there, IB11's 5 included). Do not treat the difference as a regression; compare
against `uat`'s own previous run.

**B75 deserves one extra check on `uat`**, because it is the only change here that alters the
build graph: after `./gradlew :modules:cli:jar :modules:engine:jar`, confirm `0` entries under
`com/ibm/` and `org/antlr/` in both jars, and that the native binary still passes the full corpus.

## 7. Order

1. Cherry-pick the ten clean commits, oldest first.
2. Take CB15's fourteen files by path.
3. Run the leak gate (§3).
4. Decide the three content caveats (§4).
5. Bump to 1.4.5 (§5).
6. Re-gate (§6), then open the `uat` → `main` PR.
