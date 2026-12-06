// Shared chapter helpers. Typst's `include` gives each chapter its own scope, so helpers
// defined in main.typ are NOT visible here -- every chapter imports what it needs from this
// file instead.

#let red-main = rgb("#CC0000")

// A boxed aside for facts a reader should be able to re-verify themselves. Every count in this
// book is paired with the command that produces it, because counts move and commands do not.
#let verify(cmd, body) = block(
  fill: rgb("#F4F7F4"), inset: 10pt, radius: 4pt, width: 100%,
  stroke: (left: 2pt + rgb("#6B7A3E")),
)[
  #text(size: 8.5pt, weight: "bold", fill: rgb("#4A5529"))[VERIFY] #h(0.4em)
  #text(size: 8.5pt, raw(cmd))

  #text(size: 9pt)[#body]
]

// Marks a section that documents a design which is specified but not yet implemented.
#let planned(body) = block(
  fill: rgb("#FFF8E6"), inset: 10pt, radius: 4pt, width: 100%,
  stroke: (left: 2pt + rgb("#D08700")),
)[#body]

// A single claim the reader should carry out of the chapter.
#let keypoint(body) = block(fill: luma(240), inset: 12pt, radius: 4pt, width: 100%)[#body]
