package com.glomidco.utlx.formats.csv

import com.glomidco.utlx.core.interpreter.RuntimeValue
import com.glomidco.utlx.core.udm.UDM
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * B77 — the header used to be `first.keys()`, so the first record alone decided the columns and
 * every later record was projected onto them. A key that appeared only in a later record was
 * dropped: no error, no warning, exit code 0, and valid CSV. The giveaway was the asymmetry —
 * the same records in the other order kept the key — so RECORD ORDER decided which values
 * survived the write.
 *
 * Both value paths had it and both are tested here. `serializeArray` (UDM) serves the interpreter
 * and the CLI; `serializeRuntimeArray` (RuntimeValue) serves the compiled strategy and the
 * engine. They agreed in being wrong, so fixing one alone would have converted a consistent bug
 * into a strategy-dependent one — the B48 failure mode.
 *
 * The vacuity guard is `the dropped value is actually present in the output`: a test that only
 * counted columns would pass against a serializer that emitted the header and no data at all.
 */
class B77HeaderUnionTest {

    private fun scalar(v: Any?) = UDM.Scalar(v)

    private fun row(vararg pairs: Pair<String, UDM>) =
        UDM.Object(properties = linkedMapOf(*pairs))

    private fun rvRow(vararg pairs: Pair<String, RuntimeValue>) =
        RuntimeValue.ObjectValue(properties = linkedMapOf(*pairs))

    /** The reported shape: the extra key is on record 2, where the old header never looked. */
    private fun unevenUdm() = UDM.Array(listOf(
        row("id" to scalar(1), "a" to scalar("x")),
        row("id" to scalar(2), "a" to scalar("y"), "b" to scalar("EXTRA"))
    ))

    private fun unevenRuntime() = RuntimeValue.ArrayValue(listOf(
        rvRow("id" to RuntimeValue.NumberValue(1.0), "a" to RuntimeValue.StringValue("x")),
        rvRow(
            "id" to RuntimeValue.NumberValue(2.0),
            "a" to RuntimeValue.StringValue("y"),
            "b" to RuntimeValue.StringValue("EXTRA")
        )
    ))

    private fun lines(csv: String) = csv.trim().lines().map { it.trim() }

    // ── the defect itself, on both paths ─────────────────────────────────────

    @Test
    fun `a key appearing only in a later record becomes a column -- UDM path`() {
        val csv = CSVSerializer().serialize(unevenUdm())

        assertTrue(csv.contains("b"), "the late key is missing from the header: $csv")
        // Vacuity guard: the column could exist with the value still dropped.
        assertTrue(csv.contains("EXTRA"), "the late key's VALUE was dropped: $csv")
        assertEquals(listOf("id,a,b", "1,x,", "2,y,EXTRA"), lines(csv))
    }

    @Test
    fun `a key appearing only in a later record becomes a column -- RuntimeValue path`() {
        val csv = CSVSerializer().serialize(unevenRuntime())

        assertTrue(csv.contains("b"), "the late key is missing from the header: $csv")
        assertTrue(csv.contains("EXTRA"), "the late key's VALUE was dropped: $csv")
        assertEquals(listOf("id,a,b", "1,x,", "2,y,EXTRA"), lines(csv))
    }

    /**
     * The two paths must agree. This is the control the B48/B63 history asks for: a divergence
     * here is a strategy-dependent bug, which is worse than a consistent one.
     */
    @Test
    fun `both value paths produce the same CSV for the same records`() {
        assertEquals(
            CSVSerializer().serialize(unevenUdm()),
            CSVSerializer().serialize(unevenRuntime()),
            "UDM and RuntimeValue paths disagree"
        )
    }

    // ── record order must not change the content ─────────────────────────────

    /**
     * The sharpest symptom: before the fix these two produced different DATA, not merely a
     * different column order. Both must now carry every value.
     */
    @Test
    fun `reordering the records does not change which values are written`() {
        val lateKey = CSVSerializer().serialize(unevenUdm())
        val earlyKey = CSVSerializer().serialize(UDM.Array(listOf(
            row("id" to scalar(2), "a" to scalar("y"), "b" to scalar("EXTRA")),
            row("id" to scalar(1), "a" to scalar("x"))
        )))

        assertTrue(lateKey.contains("EXTRA"), "value lost when the key arrives late: $lateKey")
        assertTrue(earlyKey.contains("EXTRA"), "value lost when the key arrives first: $earlyKey")
        assertEquals(
            lines(lateKey).first().split(",").toSet(),
            lines(earlyKey).first().split(",").toSet(),
            "the two orders disagree about the column SET"
        )
    }

    // ── first-seen order, so existing uniform output is byte-identical ───────

    /**
     * Record 1's columns must keep their positions and new ones must follow, otherwise this fix
     * would silently rewrite every CSV the project already produces.
     */
    @Test
    fun `new columns are appended after the first record's, in first-seen order`() {
        val csv = CSVSerializer().serialize(UDM.Array(listOf(
            row("id" to scalar(1)),
            row("id" to scalar(2), "zeta" to scalar("z")),
            row("id" to scalar(3), "alpha" to scalar("a"))
        )))

        // Not sorted, not reordered: discovery order.
        assertEquals("id,zeta,alpha", lines(csv).first())
    }

    @Test
    fun `a uniform array is unchanged by the union`() {
        val csv = CSVSerializer().serialize(UDM.Array(listOf(
            row("id" to scalar(1), "name" to scalar("Acme")),
            row("id" to scalar(2), "name" to scalar("Globex"))
        )))

        assertEquals(listOf("id,name", "1,Acme", "2,Globex"), lines(csv))
    }

    /** A key duplicated across records must not produce the column twice. */
    @Test
    fun `a key shared by several records appears once`() {
        val csv = CSVSerializer().serialize(UDM.Array(listOf(
            row("id" to scalar(1), "a" to scalar("x")),
            row("id" to scalar(2), "a" to scalar("y")),
            row("id" to scalar(3), "a" to scalar("z"))
        )))

        assertEquals("id,a", lines(csv).first())
        assertEquals(4, lines(csv).size, "expected header + 3 rows: $csv")
    }

    // ── the surrounding behaviour the fix must not disturb ───────────────────

    @Test
    fun `headers false still writes no header row`() {
        val csv = CSVSerializer(includeHeaders = false).serialize(unevenUdm())

        assertEquals(listOf("1,x,", "2,y,EXTRA"), lines(csv))
        assertTrue(csv.contains("EXTRA"), "value dropped with headers off: $csv")
    }

    /**
     * A non-object element is skipped by the row loop, so it must not contribute columns either.
     * Before the fix the question could not arise: only `first` was ever inspected.
     */
    @Test
    fun `a non-object element contributes no columns`() {
        val csv = CSVSerializer().serialize(UDM.Array(listOf(
            row("id" to scalar(1)),
            scalar("stray"),
            row("id" to scalar(2), "b" to scalar("EXTRA"))
        )))

        assertEquals("id,b", lines(csv).first())
        assertTrue(csv.contains("EXTRA"), "value dropped: $csv")
    }
}
