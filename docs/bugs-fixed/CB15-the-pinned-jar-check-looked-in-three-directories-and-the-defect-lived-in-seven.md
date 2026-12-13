# CB15: the pinned-jar check looked in three directories, and the defect lived in seven

> **CB = `modules/cli` and the tooling shipped with it** — the cause is
> `scripts/check-no-pinned-versions.py`, the guard
> [CB14](CB14-a-release-version-written-down-in-eleven-places.md) introduced. The remediation
> swept files belonging to the engine, the daemon and the wrappers; those are named below rather
> than filed separately, because there is one defect here and it is the guard's coverage.
>
> **Reading this on the release branch?** The remediation swept the whole repository, so some
> paths named below do not exist here: `test-corpora/`, `wrappers/`, `devdocs/`, and the
> `conformance-suite/daemon-rest-api` and `conformance-suite/mcp-server` suites all live only on
> the development line, as does `utlxd` itself. They are named because the fix touched them and
> the record should say so — not because you are missing a file. Of the seven swept directories,
> four ship here.

**Status:** Fixed — 2026-11-29, by widening the guard and de-pinning everything it then found.
**Priority:** Medium. One test script could not run at all after a version bump and two conformance
runners started their daemon from a path that no longer existed — but nothing computed a wrong
answer, and the rest was documentation telling readers to type a filename that had not existed
since 1.4.0.
**Component:** `scripts/check-no-pinned-versions.py` — the guard introduced by CB14
**Found:** 2026-11-29, while asking a different question: how many files a version bump still
requires. `docs/release/version-release-plan.md` listed roughly two dozen, and checking which of
them were still real turned up a set the guard had never examined.

## Symptom

CB14 closed with a promise:

> **Status:** Fixed — 2026-11-26, with a check so there is no fourth time.

The fourth time was already in the tree. `scripts/test_stdlib_integration.sh`, a test script, ran:

```bash
java -jar modules/cli/build/libs/cli-1.4.0.jar functions --help || {
```

That command fails outright on any build after 1.4.0 — and the project had since released 1.4.1,
1.4.2, 1.4.3 and 1.4.4. The guard reported `ok` throughout.

Four of the findings were genuine failures rather than stale prose:

| where | effect |
|---|---|
| `scripts/test_stdlib_integration.sh` | the script's first command fails on any build ≥ 1.4.1 |
| `.../daemon-rest-api-runner.py` | `--jar` **defaulted** to `utlxd-1.4.0.jar`, so the suite died on a missing file instead of on anything it tested |
| `conformance-suite/lsp/.../initialize_basic.yaml` | asserted a version the daemon had not reported since 1.4.0 (de-pinned earlier, and the origin of the `CB15` references that existed before this report did) |
| `scripts/test-cli-comprehensive.sh` | asserted the banner `UTL-X CLI v1.4.0`; the suite has failed 45/1 since 1.4.1 — see *A second shape* below |

The remaining 28 were documentation and example scripts naming `cli-1.4.0.jar`,
`utlxd-1.4.0.jar` or `utlxe-1.4.0.jar` — a reader following them types a filename that is not
there.

### A second shape, found only by running the scripts

A pinned **filename** is not the only form. `scripts/test-cli-comprehensive.sh` asserted the
banner *text*:

```bash
assert_contains "$TEST_DIR/version.txt" "UTL-X CLI v1.4.0"
```

That suite has failed since 1.4.1 — 45 passed, 1 failed — and the guard's `(cli|utlxd|utlxe)-X.Y.Z.jar`
pattern could not see it. `version-release-plan.md` Step 7 had listed the file as carrying
`cli-X.Y.Z.jar` **AND** `"UTL-X vX.Y.Z"`; only the first was fixed on the first pass.

The script also carried a comment dated 2026-11-14 explaining that the *prefix* had been corrected
because the old expectation "never matched" — so a previous repair had touched this very line and
left the number to rot beside it.

It is now `UTL-X CLI v1.`, and the suite passes 46/0. The banner owes its caller that a version is
reported, not which one — the same reasoning as the LSP fixture's `contains: ["1."]`.

**This was found by executing the scripts, not by reading them.** `bash -n` passes on a script
whose every assertion is wrong, and the resolution expressions can be verified in isolation while
the script around them is broken. Two of the three defects in this report were invisible until the
scripts ran.

## Cause

The guard scanned **three** paths:

```python
Path("modules").glob("*/src/main/kotlin")     # Kotlin sources
Path(".github/workflows").glob("*.yml")       # CI
Path("modules").glob("*/scripts")             # the generated launchers
```

Those are the three places CB14 had just fixed. The defect was never confined to them. Pins also
lived in top-level `scripts/`, `examples/`, `docs/`, `conformance-suite/`, `test-corpora/`,
`wrappers/` and `tools/` — **seven** directories, four of which ship to `main`.

So the guard was not wrong, it was narrow: written to assert that the specific eleven places CB14
repaired stayed repaired, rather than that the defect was gone. It passed with 31 live pins in the
tree, which is the worst shape a guard can take — green, and silent about the thing it is named
after.

**Why documentation is the harder half.** EB19, CB08, CB14 and EB23 were all fixed the same way:
read `Implementation-Version` from the jar manifest. A markdown file cannot do that. The fix for
prose is therefore not "read it from somewhere" but **do not state it at all** — resolve the jar in
the example, or point the reader at a wrapper that resolves it. That is the same conclusion CB15's
earlier, unfiled half reached for the LSP fixture, which now asserts `version: contains: ["1."]`
because the contract is that a version *is* reported, not which one.

## Fix

**31 pinned jar filenames across 19 files**, in two passes — five files de-pinned by hand, then
fourteen more the widened guard found — **plus one pinned banner assertion** in a file already in
that set, which is a 32nd restatement rather than a 20th file.

| area | files | approach |
|---|---|---|
| top-level `scripts/` | 4 | `ls -t …/cli-*.jar \| head -n 1`, and exit loudly when there is none |
| `examples/utlxe/` | 4 | the same for `utlxe-*.jar` |
| CLI docs (`cli_quickstart.md`, `HARNESS.md`) | 2 | point at the `./utlx` wrapper, which already resolves |
| conformance docs (`CONFORMANCE-SUITES.md`, `daemon-rest-api`, `mcp-server`, `utlxe`) | 5 | wrapper, or a resolved `UTLXE_JAR_PATH` |
| daemon runners | 3 | resolution **implemented**, not merely defaulted to `None` |
| wrapper READMEs (`go`, `dotnet`) | 2 | `export UTLXE_JAR_PATH="$(ls -t …/utlxe-*.jar \| head -n 1)"` |

Three traps worth recording, because each was nearly shipped:

- **A default of `None` is not a resolution.** Setting `--jar`'s default to `None` with a comment
  saying it resolved the newest jar left `script_dir / args.jar` raising a `TypeError`. The comment
  asserted behaviour the code did not have — the same shape as EB24's "same behavior as the
  interpreter's unwrapTextNode()".
- **The `utlx` wrapper does not forward `JAVA_OPTS`.** It is `exec java -jar "$CLI_JAR" "$@"`, so
  rewriting the debug-mode example as `JAVA_OPTS=-Dutlx.debug=true ./utlx` would have silently
  dropped the flag. That example keeps a `java -D… -jar "$(ls -t …)"` form.
- **"Or using Java directly" followed by `./utlxd`** is wrong twice over: a wrapper is not Java,
  and `./utlxd` does not resolve from `conformance-suite/`. Repo-root-relative examples keep the
  glob form.

### The guard now covers the defect, not the last fix

A second pattern was added for the banner shape:

```python
PINNED_BANNER = re.compile(r'UTL-X(?: CLI)? v\d+\.\d+\.\d+')
```

**Applied only to files that execute** — `.sh`, `.py`, `.yaml`, `.bat`, `.ps1`. A test *asserting*
`UTL-X CLI v1.4.0` fails at the next release; a document *showing* that line is sample output, and
the release plan's README/installation step exists to bump it deliberately. The first draft of this
check flagged `docs/getting-started/installation.md` for illustrating `--version` output, which is
the check crying wolf rather than finding a defect.

```python
SWEEP = ["scripts", "examples", "docs", "conformance-suite", "test-corpora", "wrappers", "tools"]
```

Reports are exempt **by directory** — `docs/bugs-fixed`, `docs/features`, `docs/limitations`,
`docs/release`, `devdocs/archive` and the `devdocs` report folders — not by pattern. Each report
describes the release it was written against, and rewriting those would falsify the record. The
guard also exempts itself, since it quotes the pins it exists to forbid.

## Verification

```
$ python3 scripts/check-no-pinned-versions.py     # before widening
ok    no module source or launcher script restates a release version

$ python3 scripts/check-no-pinned-versions.py     # after widening, before the sweep
FAIL  23 place(s) restate a release version

$ python3 scripts/check-no-pinned-versions.py     # after the sweep
ok    no module source or launcher script restates a release version
```

That middle line is the evidence the guard can now fail; a check only ever observed passing has
proved nothing. Re-pinning the banner assertion by hand and re-running also produces a failure, so
both patterns are live rather than decorative.

**Nine of the eleven changed scripts were then executed**, not merely syntax-checked:

| script | result |
|---|---|
| `scripts/benchmark-cli.sh` | ran; resolved both the jar and the native binary |
| `scripts/test-cli-comprehensive.sh` | **46 passed, 0 failed** (45/1 before the banner fix) |
| `examples/utlxe/run-all-tests.sh` | **3/3** |
| `examples/utlxe/*.utlxp/run-test.sh` ×3 | exit 0 each, with real transformed output |
| `conformance-suite/daemon-rest-api/…` | daemon started and stopped cleanly; **12/14** |
| `conformance-suite/mcp-server/…` | **33/33** |

Two were deliberately not run: `scripts/test_stdlib_integration.sh` invokes `./gradlew build`, and
`scripts/cli_build_script.sh` opens with `./gradlew clean`, which would delete the native binary.
For those two the resolution expression was evaluated in isolation and confirmed to resolve to the
real jar. The docs linter held at its baseline, 26 at the time (25 since the main-edition doc restores).

### Two pre-existing failures this surfaced, both out of scope

- `examples/utlxe/*.utlxp/run-test.sh` passed **`--port`**, which `utlxe` rejects
  (`Error: Unknown argument: --port`); only `--admin-port` exists, which `run-all-tests.sh` used
  correctly. With `2>/dev/null` swallowing the error the symptom was an empty `$OUTPUT` and a `jq`
  failure. Fixed here because the three scripts were already being edited, but it is a different
  defect from version pinning.
- The daemon REST suite fails 2 of 14 on HTTP status assertions (expected 500 got 400; expected 200
  got 500). Untouched: unrelated to jar resolution, and the daemon does not ship on `main`.

## What this changes about the release procedure

`docs/release/version-release-plan.md` Step 7 listed these as "Still pinned — update `PREV` to
`X.Y.Z` in each". That list is now empty of everything except genuine version *statements*, and the
step records that the guard covers the ground. Together with Step 2 (superseded by CB08/EB23/CB14)
and Step 7's CI section (superseded by CB14/WB02), a version bump is `build.gradle.kts` plus the
handful of places that legitimately name the release: the README badge, `Current Version`, the
verify-installation banner, and `dockerfile.txt`'s `LABEL version`.

The lesson is narrower than "add a check". CB14 added one and it passed for four releases while the
defect persisted. **A guard written around the files you just fixed asserts that your fix stuck; a
guard written around the defect asserts the defect is gone.** The two look identical on the day you
write them, and only the second one still works a release later.
