# F35: flattening nested values for CSV

**Status:** Proposed — not implemented. Raised by
[B76](../bugs-fixed/B76-csv-writes-the-internal-udm-representation-into-a-cell.md), which made a
nested value an error rather than a silent data-class dump. The error tells the author to flatten
by hand; this is the question of whether UTL-X should do it for them.
**Priority:** Medium. Nothing is broken — B76 closed the defect. This is about whether the sharp
edge it exposed should be smoothed, and the answer is not obviously yes.
**Was blocked on:** [B77](../bugs-fixed/B77-csv-takes-its-columns-from-the-first-record-only.md),
for the *default* only — **unblocked 2026-12-29** when B77 was fixed. See
*Should selecting CSV enable flattening by default?* for what that changed and what it did not.
**Component:** `formats/csv` — a serializer option. (An earlier draft proposed a stdlib function
instead; see *Recommendation* for the two reasons that was wrong.)
**Raised:** 2026-12-17.

## The gap

CSV is flat; UTL-X's model is a tree. Since B76:

```
$ cat order.xml | utlx --to csv
Error: CSV cannot represent a nested object at column 'order'. Flatten it in the
transformation (select the fields you want as columns), or choose a different output format.
```

That is correct and it is honest, but a user whose job is *"get this nested order into a
spreadsheet"* — a common reason to reach for this product at all — now has to write the mapping
themselves. Many tools flatten for them: pandas `json_normalize`, a dozen ETL products, most
"JSON to CSV" utilities.

## Two shapes this could take

**A — a serializer option.** `output csv { flatten: true }`, dotted column names:

```
customer.name,customer.address.city,total
Acme,Amsterdam,42.50
```

**B — a stdlib function.** `flatten($input)` returns a flat object; the script then writes it to
CSV, or to anything else.

```utlx
%utlx 1.0
input xml
output csv
---
flatten($input.order)
```

They are not variations on one feature: A attaches the reshaping to the **output format**, B to
the **data**.

> **B is not available.** `flatten` already exists in the stdlib and means *array* flattening
> (`flatten`, `flattenDeep`, `flatMap`, `treeFlatten`), and `flatten({a:{b:1}})` is an error
> today. B is kept here because its arguments shaped the decision, not because it is a live
> option — see *Recommendation*.

## For

- **It removes a sharp edge on the most casual path.** `--to csv` and the identity transform are
  where users meet this, and in both the author never chose the shape — the input did.
- **It is what the neighbours do**, so the absence reads as a gap rather than as a position.
- **It is the product's own use case.** Flattening a nested order into rows is integration work,
  which is what UTL-X is for.
- **The error message already points at it**, so the feature is effectively pre-announced.

## Against

- **Arrays have no good answer, and every choice is wrong for someone.** Index suffixes
  (`tags.0`, `tags.1`) make the column set depend on the data, so row 1 and row 2 disagree. Joining
  into one cell is lossy and needs its own escaping. Exploding into several rows is a *different
  operation* — a denormalise — and changes the row count, which no serializer should do silently.
- **A stable header needs the whole document in memory.** CSV has one header row, so the column
  set must be the union of every row's paths — which cannot be known until the last row is read.
  That forfeits streaming, and the engine is explicitly tuned around heap backpressure
  ([EB25](../bugs-fixed/EB25-the-engines-gc-policy-reaches-the-container-and-nothing-else.md)).
  A large document would be fine in the CLI and a problem in a container.

  > Note added 2026-12-23, updated 2026-12-29: this bullet was written as though union-of-paths
  > were simply what CSV output does. It was not — the header came from the first record's keys
  > only, and a key appearing later was dropped in silence
  > ([B77](../bugs-fixed/B77-csv-takes-its-columns-from-the-first-record-only.md), now fixed).
  > The serializer now does take the union, so this cost is **already being paid for flat keys**;
  > flattening would deepen it rather than introduce it. It also means the second pass over the
  > records exists today, so the streaming objection is about document size, not about an extra
  > traversal.
- **Collisions are silent.** `{"a.b": 1}` and `{"a": {"b": 1}}` both produce a column `a.b`. One
  wins; nobody is told. Making it an error brings back a sharp edge in a feature whose purpose was
  to remove one.
- **It breaks round-trip symmetry.** CSV → UDM will not rebuild the nesting unless the reader
  shares the convention, so `flatten` then re-read is not the identity. This project already
  treats round-trip fidelity as a property worth defending (B38, B39, B43).
- **Column explosion.** One deeply nested document becomes hundreds of columns, and a depth limit
  is an arbitrary number that will be wrong for someone.
- **~~It hides the mapping~~ — considered and withdrawn.** The first draft of this document
  called this the decisive objection: that a serializer reshaping data moves part of the mapping
  out of the script. It does not. `output csv { flatten: true }` is written **in the header**,
  which is already where format-specific shaping lives — `delimiter`, `headers`, `bom`,
  `regionalFormat`, `encoding`, and `writeAttributes`, which likewise changes the *shape* of the
  output. The option is as visible as any other line of the script. Left here rather than deleted
  because it was the argument that nearly carried the decision the other way.

## Recommendation

**Option A — the serializer option — revised 2026-12-23.** An earlier draft recommended B, the
stdlib function. Two objections killed it, one factual and one about where the knowledge belongs.

### The name is taken

```
flatten        Flatten nested arrays          $ flatten({a:{b:1}})
flattenDeep    Deep flatten, all levels         Error: flatten requires an array as first
flatMap        Map then flatten                        argument, but got object
treeFlatten    Flatten tree to leaf nodes
```

`flatten` already means *array* flattening. Giving it object-path semantics would be a breaking
change to a shipped function; adding `flattenObject` beside four existing flatten-family names is
the catalogue bloat [B68](../bugs-fixed/B68-working-functions-are-absent-from-the-catalogue.md)
and [B69](../bugs-fixed/B69-one-name-several-signatures-in-the-catalogue.md) were written to end.

### Flattening belongs to the output format, not to the data

This is the stronger argument. Put it in the body and the shaping is attached to the wrong thing:

```utlx
%utlx 1.0
input xml
output csv
---
flattenObject($input)        // correct: CSV needs it flat
```

Change one line of the header and the call is still there, quietly reshaping data nobody asked
to reshape:

```utlx
%utlx 1.0
input xml
output json
---
flattenObject($input)        // now the JSON is flattened too
```

Change the output format and the call stays, silently reshaping data nobody asked to reshape. As
an output option it is scoped to the format that needs it and disappears with it:

```utlx
%utlx 1.0
input xml
output csv { flatten: true }
---
$input
```

Change `output csv { flatten: true }` to `output json` and the flattening goes with it — there is
nothing left behind in the body to remove.

### And the precedent already exists

`output json { writeAttributes: true }` is **already a shape-changing output option** — it is what
turns a value into `{"@sku": "...", "#text": 42.50}`. The header is where format-specific shaping
lives: `delimiter`, `headers`, `bom`, `regionalFormat`, `encoding`. `flatten` is the same kind of
thing.

That also retires the earlier objection that A "hides the mapping". An output option is written in
the script, in the header, where a reader looks for exactly this. It is not hidden machinery.

### What A must still do, because these objections do not disappear

| objection | how A answers it |
|---|---|
| arrays have no good answer | **refuse them** — `flatten: true` flattens objects; an array in a cell stays a B76 error, and the author uses `explode()` or picks fields |
| stable header needs the document in memory | **documented**, and only paid when asked: the option is opt-in, and the default streaming path is unchanged |
| collisions (`{"a.b":1}` vs `{"a":{"b":1}}`) | **error**, naming both paths — never silently pick a winner |
| round trip is asymmetric | **documented as lossy**; CSV → UDM does not rebuild nesting |
| column explosion | `maxDepth` that **errors** rather than truncates |

**The default stays B76's error.** A user who did not ask for flattening must not silently get a
different shape than their data.

## Should selecting CSV enable flattening by default?

**Asked 2026-12-23. Answered: the blocker was
[B77](../bugs-fixed/B77-csv-takes-its-columns-from-the-first-record-only.md), not this feature —
and it was fixed on 2026-12-29. The question is reopened on its remaining merits.**

The question is a fair one and the arguments for it are real: CSV is flat by definition, so anyone
choosing it has already accepted flattening in principle; an error tells them something they
already know; and this project does ship opinionated defaults (`headers: true`,
`writeAttributes: false`). A default with an opt-out would spare every casual user an option name.

What ruled it out was the header derivation, not taste. While the column set came from record 1
only (B77), flattening by default would have turned uneven nesting into silent loss:

```json
[{"id":1,"cust":{"name":"A"}},
 {"id":2,"cust":{"name":"B","vip":true}}]
```

→ `id,cust.name`, with `cust.vip` gone and exit 0, where that input stops with B76's error today.
A flatten-by-default built on first-record-wins would therefore have converted a loud failure into
a quiet one, on exactly the inputs most likely to hit it — uneven JSON and XML.

**That mode is now gone.** The header is the union of every record's keys in first-seen order, so
the same input would flatten to `id,cust.name,cust.vip` whichever record carries the deeper
nesting. A flattened field can no longer be lost by arriving late, and the column set no longer
depends on record order.

Two things follow, and they matter more than the yes/no:

- **The hazard was the default, not the flattening.** An author who writes `flatten: true` has
  opted into whatever the header does; someone who receives it unasked has not. That asymmetry is
  why the opt-in option was never blocked and the default was.
- **An earlier draft of this answer led with "column instability" as the decisive objection,
  implying flattening introduces it.** It did not. CSV headers were already data-derived and
  already first-record-wins; flattening would have made an existing weakness reach deeper. That
  is a narrower claim and a fixable one, which is why it became B77 — a bug with a four-line fix —
  instead of a standing argument against this feature.

**Where that leaves it.** The decisive objection is answered, but it was only ever one of five.
The remaining four are untouched by B77 and none of them is about record order:

| objection | still live? |
|---|---|
| a flattened field lost by arriving late | **no** — B77 fixed it |
| arrays have no good answer | yes |
| `{"a.b":1}` vs `{"a":{"b":1}}` collide silently | yes |
| round trip is asymmetric | yes |
| column explosion on deep documents | yes |

Collisions are the one that should decide it now, because it is the only remaining objection that
loses data **silently** — and silence is what made B76, B77 and B47 worth reporting at all. The
table under *What A must still do* answers it with an error naming both paths. If that is built,
flatten-by-default becomes defensible; until something answers collisions, the default stays
B76's error for the same reason B77 was a bug.

Note this is a narrower claim than the one this section started with. The question is no longer
"should CSV guess at shape" but "is one specific silent-loss case closed" — which is a thing
somebody can go and build.

For the one-liner path that prompted the question, `utlx --to csv` cannot carry options at all —
`--to` takes a bare format name (`TransformCommand.kt:913`) — so the opt-in route needs a CLI
flag (`--flatten`) as well as the header option, and B76's error message should name whichever
exists.

## Open questions, if this is taken

1. Separator: `.` is conventional but collides with keys containing dots; `/` and `_` collide
   with other things. Configurable, with a documented default?
2. Does `flatten()` flatten arrays at all, or only objects — with arrays left to `explode()` as a
   separate, honest operation?
3. Attributes: XML `@id` under a flattened path — `order.@id`, or `order.id`? The first is
   faithful and ugly; the second collides with a real `id` child.
4. Depth: unlimited, or a `maxDepth` that errors rather than truncates?
