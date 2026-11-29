package com.glomidco.utlx.engine.strategy

import com.glomidco.utlx.engine.config.TransformConfig
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * EB24 — **an XML element with attributes AND text content lost its attributes on the compiled
 * paths**, so `$input.doc.item.@id` answered `null` on COPY and COMPILED while TEMPLATE answered
 * the attribute.
 *
 * `RuntimeOps.getProperty` finishes every step through `unwrapXmlTextNode`, which collapses the
 * `UDM.Object({_text: …})` wrapper that an XML parser builds for `<item>text</item>` so that
 * downstream stdlib functions receive the scalar. The interpreter does the same thing in
 * `unwrapTextNode` — but with one more condition:
 *
 * ```kotlin
 * val nonXmlnsAttributes = udm.attributes.filterKeys { !it.startsWith("xmlns") && it != "xmlns" }
 * if (udm.properties.size == 1 && udm.properties.containsKey("_text") && nonXmlnsAttributes.isEmpty())
 * ```
 *
 * The engine's copy omitted `nonXmlnsAttributes.isEmpty()` while its comment asserted "same
 * behavior as the interpreter's unwrapTextNode()". So `<item id="A1">v</item>` was unwrapped to
 * the bare scalar `"v"`, the attribute map went with the discarded wrapper, and the following
 * `.@id` step hit a `UDM.Scalar` where `getAttribute` returns null for anything that is not an
 * object. The `@` handling was never at fault — the attributes were already gone.
 *
 * ## Why it stayed hidden
 *
 * Depth matters, which is what makes this easy to miss. `$input.doc.@attr` works, because `doc`
 * has element children and so is never a text node. The defect needs an attribute read from an
 * element that holds **only text** — which in practice means one element step deeper.
 *
 * At the time of the fix the conformance corpus contained **eight** attribute accesses and every
 * one of them was `$input.<root>.@attr` — depth 1, the shape that works. There was not a single
 * `$a.b.c.@attr` anywhere in 592 fixtures, so `ConformanceStrategyParityTest` had nothing to
 * disagree about. It was found by a fixture added for an unrelated reason (B74, hyphenated
 * names), which is the parity suite working as intended: the fixture's purpose did not matter,
 * only that it walked a path nothing else walked.
 *
 * `b74_hyphenated_names.yaml` keeps a depth-2 attribute read for exactly this reason, so the
 * corpus no longer has the hole even if this test is someday deleted.
 */
class EB24AttributeOnTextElementTest {

    private val xml = """
        <doc top="T">
          <item id="A1" kind="first">v</item>
          <nested><deep id="D1">x</deep></nested>
          <ns-item xmlns="urn:example">plain</ns-item>
        </doc>
    """.trimIndent()

    /** Runs [body] on all three strategies and asserts they agree, returning the shared answer. */
    private fun allStrategies(body: String): String {
        val src = "%utlx 1.0\ninput xml\noutput json\n---\n$body"
        fun via(name: String, make: () -> ExecutionStrategy): String {
            val s = make()
            return try {
                s.initialize(src, TransformConfig(strategy = name))
                s.execute(xml).output.replace(Regex("\\s+"), " ").trim()
            } finally {
                runCatching { s.shutdown() }
            }
        }
        val template = via("TEMPLATE") { TemplateStrategy() }
        val copy = via("COPY") { CopyStrategy() }
        val compiled = via("COMPILED") { CompiledStrategy() }
        assertEquals(template, copy, "COPY disagrees with TEMPLATE on: $body")
        assertEquals(template, compiled, "COMPILED disagrees with TEMPLATE on: $body")
        return template
    }

    // ── the defect ──

    @Test
    fun `an attribute on a text-only element is readable one step down`() {
        // The exact failing shape. Before the fix: TEMPLATE "A1", COPY and COMPILED null.
        assertEquals("""{ "r": "A1" }""", allStrategies("{ r: \$input.doc.item.@id }"))
    }

    @Test
    fun `a second attribute on the same element is readable`() {
        assertEquals("""{ "r": "first" }""", allStrategies("{ r: \$input.doc.item.@kind }"))
    }

    @Test
    fun `an attribute two element steps down is readable`() {
        assertEquals("""{ "r": "D1" }""", allStrategies("{ r: \$input.doc.nested.deep.@id }"))
    }

    // ── what must not regress: the unwrapping itself ──

    @Test
    fun `the depth-1 attribute that always worked still works`() {
        // `doc` has element children, so it was never a text node and never unwrapped.
        assertEquals("""{ "r": "T" }""", allStrategies("{ r: \$input.doc.@top }"))
    }

    @Test
    fun `text content still reads as a scalar, attributes or not`() {
        // The whole point of unwrapXmlTextNode. Keeping the wrapper for an element WITH
        // attributes must not turn its text into an object in the output.
        assertEquals("""{ "r": "v" }""", allStrategies("{ r: \$input.doc.item }"))
        assertEquals("""{ "r": "x" }""", allStrategies("{ r: \$input.doc.nested.deep }"))
    }

    @Test
    fun `an xmlns declaration does not count as an attribute`() {
        // `xmlns` is a namespace declaration, not data. If it kept an element wrapped, every
        // namespaced text element would change shape -- which is why the interpreter filters it
        // and why the port had to filter it too rather than test `attributes.isEmpty()`.
        assertEquals("""{ "r": "plain" }""", allStrategies("{ r: \$input.doc.ns-item }"))
    }

    @Test
    fun `a missing attribute is still null rather than an error`() {
        assertEquals("""{ "r": null }""", allStrategies("{ r: \$input.doc.item.@nosuch }"))
    }
}
