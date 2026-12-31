package com.glomidco.utlx.formats.csv

import com.glomidco.utlx.core.udm.UDM
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * B76 — a value CSV cannot express used to be written into the cell as the Kotlin data-class
 * dump (`Object(properties={...}, attributes={}, name=..., metadata={})`), in a file that was
 * valid CSV, with exit code 0. Nothing downstream could tell.
 *
 * These tests pin the two halves that matter together: the nested case now **fails loudly**, and
 * the flat case — which is what CSV is for — is **unchanged**. Asserting only the first would be
 * satisfied by a serializer that rejects everything.
 */
class B76NestedValueTest {

    private fun scalar(v: Any?) = UDM.Scalar(v)

    private fun row(vararg pairs: Pair<String, UDM>) =
        UDM.Object(properties = linkedMapOf(*pairs))

    // ── the flat case must keep working ──────────────────────────────────────
    @Test
    fun `a flat object still serializes`() {
        val csv = CSVSerializer().serialize(
            UDM.Array(listOf(row("id" to scalar(1), "name" to scalar("Acme"))))
        )
        assertTrue(csv.contains("id"), "header row missing: $csv")
        assertTrue(csv.contains("Acme"), "value missing: $csv")
    }

    // ── the nested cases must fail, and say which column ─────────────────────
    @Test
    fun `a nested object in a cell is refused and names the column`() {
        val nested = row("id" to scalar(1), "customer" to row("name" to scalar("Acme")))
        val e = assertFailsWith<CSVSerializeException> {
            CSVSerializer().serialize(UDM.Array(listOf(nested)))
        }
        assertTrue(e.message!!.contains("nested object"), "kind missing: ${e.message}")
        assertTrue(e.message!!.contains("customer"), "column name missing: ${e.message}")
    }

    @Test
    fun `a nested array in a cell is refused and names the column`() {
        val nested = row("id" to scalar(1), "tags" to UDM.Array(listOf(scalar("a"), scalar("b"))))
        val e = assertFailsWith<CSVSerializeException> {
            CSVSerializer().serialize(UDM.Array(listOf(nested)))
        }
        assertTrue(e.message!!.contains("nested array"), "kind missing: ${e.message}")
        assertTrue(e.message!!.contains("tags"), "column name missing: ${e.message}")
    }

    /**
     * The shape that actually reached a user: an identity transform with `output csv`, where the
     * author never chose the shape -- the input did. Before B76 this produced a one-cell file
     * containing the dump.
     */
    @Test
    fun `a bare nested object - the identity-transform shape - is refused`() {
        val doc = row("order" to row("customer" to scalar("Acme"), "total" to scalar("42.50")))
        val e = assertFailsWith<CSVSerializeException> { CSVSerializer().serialize(doc) }
        assertTrue(e.message!!.contains("CSV cannot represent"), "message: ${e.message}")
    }

    /**
     * Vacuity guard: the old behaviour must be impossible to reproduce. If a future refactor
     * reintroduces a `toString()` fallback, the dump reappears and this catches it even if the
     * exception type changes.
     */
    @Test
    fun `no internal representation can reach the output`() {
        val nested = row("id" to scalar(1), "inner" to row("a" to scalar(1)))
        val produced = runCatching { CSVSerializer().serialize(UDM.Array(listOf(nested))) }
            .getOrElse { "" }
        assertEquals(false, produced.contains("properties="), "internal dump leaked: $produced")
        assertEquals(false, produced.contains("Scalar(value="), "internal dump leaked: $produced")
    }
}
