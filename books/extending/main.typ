// UTL-X — Adding Formats and Functions
// Compile: typst compile main.typ "UTL-X Adding Formats and Functions.pdf"

#set document(
  title: "UTL-X — Adding Formats and Functions",
  author: "Ir. Marcel A. Grauwen",
  date: datetime.today(),
)

#set text(font: "New Computer Modern", size: 10pt)
#set page(
  paper: "a4",
  margin: (top: 3cm, bottom: 3cm, left: 2.5cm, right: 2.5cm),
  header: context {
    if counter(page).get().first() > 2 {
      let all-headings = query(heading.where(level: 1))
      let current = here().page()
      let name = [UTL-X — Adding Formats and Functions]
      for h in all-headings {
        if h.location().page() <= current { name = h.body }
      }
      set text(size: 9pt, fill: gray)
      [#emph(name) #h(1fr) #counter(page).display()]
    }
  },
)

#set heading(numbering: "1.1")
#set par(justify: true)

#let red-main = rgb("#CC0000")

#show raw.where(block: true): it => block(
  fill: luma(245), inset: 10pt, radius: 4pt, width: 100%, text(size: 8.5pt, it),
)

// ── Title page ──
// Series cover: the shared banner + the 5-formats logo, as used by books/token-reduction
// and books/n-to-one (identical assets, md5 437b349a... and 7edd8e0b...). They are copied into
// this book's pictures/ because that is the current convention -- books/_shared/ is still a
// scaffold. Move all of them together when the template is extracted.
#page(margin: 0pt, fill: luma(242))[
#set par(spacing: 0pt)
#set block(spacing: 0pt)
#image("pictures/coverpage/cover-top-hires.png", width: 100%)

#block(fill: luma(242), width: 100%, inset: (x: 1.5cm, top: 0.15cm, bottom: 0.3cm))[
  #align(center)[
    #text(size: 72pt, weight: "bold", font: "Arial", fill: rgb("#333333"))[UTL]#text(size: 72pt, weight: "bold", font: "Arial", fill: red-main)[X]
    #v(0.38cm)
    #text(size: 13pt, style: "italic", fill: rgb("#333333"))[#text(weight: "bold")[U]niversal #text(weight: "bold")[T]ransformation #text(weight: "bold")[L]anguage e#text(weight: "bold", fill: red-main)[X]tended]
    #v(0.45cm)
    #image("pictures/utlx-logos/utlx-logo-5formats-red.png", width: 12.5cm)
  ]
]

#block(width: 100%, inset: (x: 1.5cm, top: 0.55cm, bottom: 0.3cm))[
  #align(center)[
    #text(size: 24pt, weight: "bold")[Adding Formats and Functions]
    #v(0.35cm)
    #text(size: 11.5pt)[where the boundaries are, and what it costs to cross each one]
  ]
]

#v(1fr)
#align(center)[#text(size: 13pt)[Ir. Marcel A. Grauwen]]
#v(1fr)
#align(center)[#text(size: 10pt, style: "italic", fill: luma(110))[The contributor's book — written against the source tree, not around it]]
#v(0.3cm)
#align(center)[#text(size: 8pt, fill: rgb("#AAAAAA"))[Baseline draft — 2026]]
#v(0.5cm)
]

#pagebreak()

// ── Colophon ──
#set text(size: 9pt)
#v(1fr)

*UTL-X — Adding Formats and Functions*

Copyright \u{00A9} 2026 Ir. Marcel A. Grauwen. All rights reserved.

Published by GLOMIDCO B.V., The Netherlands. Baseline draft, 2026.

UTL-X is open-source software (AGPL-3.0), freely available at `https://github.com/grauwen/utl-x`.
Contributions require a CLA; see `CONTRIBUTING.md` in the repository.

This is the extension companion to _UTL-X: One Language, All Formats_ (the complete language
specification) and _UTL-X — The Mapper_ (the component on-ramp). Where those teach the language
and the component, this one answers a narrower question: *what exactly is a format in UTL-X, and
what does adding one cost?* Its readers are contributors, integrators building a private format
pack, and anyone sizing a lean distribution.

*Status — baseline draft.* Part I describes the system as it is and is accurate against the
source tree at the date of writing. Part II describes a seam that is planned but not yet built,
and is marked as such on every page it appears. Nothing in Part II should be relied on for
production work until the release notes say the seam has landed.

Every count in this book is quoted with the command that produces it. Counts move; the commands
do not.

Typeset with Typst in New Computer Modern.

#set text(size: 10pt)
#pagebreak()

#outline(title: [Table of Contents], indent: 2em, depth: 2)
#pagebreak()

// ── Part-divider helper ──
#let part-divider(num, title, blurb) = {
  pagebreak()
  v(1fr)
  align(center)[
    #text(size: 15pt, fill: luma(130), weight: "bold")[PART #num]
    #v(0.35cm)
    #text(size: 30pt, weight: "bold")[#title]
    #v(0.3cm)
    #line(length: 38%, stroke: 1pt + red-main)
    #v(0.35cm)
    #text(size: 12pt, style: "italic", fill: luma(90))[#blurb]
  ]
  v(1.4fr)
  pagebreak()
}

// ══ PART I — THE SYSTEM AS IT IS ══
#part-divider("I", "The System As It Is",
  "What a format actually is, where the four boundaries run, and what each one costs to cross.")

#include "chapters/01-formats-are-not-special.typ"

#include "chapters/02-the-four-boundaries.typ"

// Planned, not yet written — see devdocs/plans/book-extending-formats-plan.md for the outline:
//   03-anatomy-of-a-format.typ      read formats/csv end to end
//   04-tier-1-and-tier-2.typ        data formats vs schema formats; USDL as UDM
//   05-writing-a-format.typ         worked example (INI or TOML), in-tree
//   06-testing-a-format.typ         the five gates, and why each exists (EB24, B48, B63)
// ══ PART II — BEYOND THE TREE (planned seam; not yet built) ══
//   07-the-codec-seam.typ           FormatCodec, ServiceLoader, the dynamism ladder
//   08-adding-functions.typ         @UTLXFunction, registerFunction, the policy gaps
//   09-editions-and-packaging.typ   modules, BOM, fat jar; the weight that actually matters
//   10-case-study-xlsx.typ          PR #11 as a real contribution
