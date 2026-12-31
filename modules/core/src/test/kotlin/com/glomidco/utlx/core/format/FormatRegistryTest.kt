package com.glomidco.utlx.core.format

import com.glomidco.utlx.core.udm.UDM
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Step 1 of the format-registry seam: the contract, with no consumers.
 *
 * `modules/core` depends on no format module, so nothing publishes a `META-INF/services` entry on
 * this test classpath. That is exactly the condition worth pinning — **an absent format must be a
 * runtime message, not a compile error and not a silent fallback**, because that is the property
 * that lets a distribution omit a codec at all.
 *
 * These tests use fakes rather than real codecs on purpose. A real one would drag a format module
 * into core's test dependencies and invert the dependency the seam exists to protect.
 */
class FormatRegistryTest {

    /** A minimal codec. Parse and serialize are stubs — Step 1 tests registration, not behaviour. */
    private class FakeCodec(
        override val name: String,
        override val kind: FormatCodec.Kind = FormatCodec.Kind.DATA,
        override val model: FormatCodec.Model = FormatCodec.Model.TREE_JSONLIKE,
        override val aliases: Set<String> = emptySet(),
        override val abi: Int = ABI_CURRENT,
    ) : FormatCodec {
        override fun parse(text: String, options: Map<String, Any>, parseOptions: ParseOptions): UDM =
            UDM.Scalar(text)

        override fun serialize(udm: UDM, options: Map<String, Any>, pretty: Boolean): String = ""
    }

    @BeforeEach
    fun clean() = FormatRegistry.resetForTesting()

    @AfterEach
    fun cleanAfter() = FormatRegistry.resetForTesting()

    // ── an absent format is a message, never an exception from the plumbing ──

    @Test
    fun `an empty registry answers null rather than throwing`() {
        assertNull(FormatRegistry.codec("xlsx"))
        assertEquals(emptySet(), FormatRegistry.names())
    }

    @Test
    fun `require names the format and says build`() {
        val e = assertFailsWith<FormatNotAvailableException> { FormatRegistry.require("xlsx") }

        assertEquals("xlsx", e.format)
        // The wording is part of the contract: under editions the same script works in the IDE
        // and fails on a lean native CLI, so the message must say which format and say *build*.
        assertEquals("format 'xlsx' is not available in this build.", e.message)
    }

    @Test
    fun `require lists what this build does carry`() {
        FormatRegistry.register(FakeCodec("json"))
        FormatRegistry.register(FakeCodec("xml", model = FormatCodec.Model.TREE_XML))

        val e = assertFailsWith<FormatNotAvailableException> { FormatRegistry.require("xlsx") }

        assertEquals("format 'xlsx' is not available in this build. Available: json, xml.", e.message)
    }

    // ── lookup ──

    @Test
    fun `a registered codec is found by name, alias and any casing`() {
        val yaml = FakeCodec("yaml", aliases = setOf("yml"))
        FormatRegistry.register(yaml)

        assertSame(yaml, FormatRegistry.codec("yaml"))
        assertSame(yaml, FormatRegistry.codec("yml"))
        assertSame(yaml, FormatRegistry.codec("YAML"))
        assertSame(yaml, FormatRegistry.require("yml"))
    }

    @Test
    fun `names reports canonical names only, not aliases`() {
        FormatRegistry.register(FakeCodec("yaml", aliases = setOf("yml")))

        assertEquals(setOf("yaml"), FormatRegistry.names())
    }

    // ── the conflict policy: refuse and name both ──

    @Test
    fun `two codecs claiming one name are refused, and the message names both`() {
        FormatRegistry.register(FakeCodec("json"))

        val e = assertFailsWith<FormatConflictException> { FormatRegistry.register(FakeCodec("json")) }

        // Silent last-wins would let a dropped jar shadow `json` — a content-integrity failure,
        // and the first thing an auditor asks about.
        assertContains(e.message!!, "'json'")
        assertContains(e.message!!, "FakeCodec")
        assertContains(e.message!!, "override")
    }

    @Test
    fun `a collision on an alias is refused too`() {
        FormatRegistry.register(FakeCodec("yaml", aliases = setOf("yml")))

        val e = assertFailsWith<FormatConflictException> {
            FormatRegistry.register(FakeCodec("other", aliases = setOf("yml")))
        }

        assertContains(e.message!!, "alias 'yml'")
    }

    @Test
    fun `override replaces deliberately`() {
        FormatRegistry.register(FakeCodec("json"))
        val replacement = FakeCodec("json")

        FormatRegistry.register(replacement, override = true)

        assertSame(replacement, FormatRegistry.codec("json"))
    }

    @Test
    fun `registering the same instance twice is not a conflict`() {
        val json = FakeCodec("json")
        FormatRegistry.register(json)
        FormatRegistry.register(json)

        assertSame(json, FormatRegistry.codec("json"))
    }

    // ── ABI ──

    @Test
    fun `a codec built against another ABI is refused on registration`() {
        val e = assertFailsWith<IllegalArgumentException> {
            FormatRegistry.register(FakeCodec("json", abi = ABI_CURRENT + 1))
        }

        // Refused here, with a message, rather than later as an AbstractMethodError from inside
        // somebody's transformation.
        assertContains(e.message!!, "ABI")
        assertContains(e.message!!, "rebuild")
    }

    @Test
    fun `a non-lowercase codec name is refused`() {
        assertFailsWith<IllegalArgumentException> { FormatRegistry.register(FakeCodec("JSON")) }
    }

    // ── kind and the computed schema pairing ──

    @Test
    fun `of filters by kind`() {
        FormatRegistry.register(FakeCodec("json"))
        FormatRegistry.register(FakeCodec("jsch", kind = FormatCodec.Kind.SCHEMA))

        assertEquals(setOf("json"), FormatRegistry.of(FormatCodec.Kind.DATA))
        assertEquals(setOf("jsch"), FormatRegistry.of(FormatCodec.Kind.SCHEMA))
    }

    /**
     * The pairing is computed from the shared model, never declared. This is the test that would
     * fail if someone reintroduced a hand-maintained `describes`/`describedBy` map — the coupling
     * the seam removes, and which still exists in TypeScript in the Theia extension.
     */
    @Test
    fun `schemasFor pairs on model, with neither side naming the other`() {
        FormatRegistry.register(FakeCodec("json", model = FormatCodec.Model.TREE_JSONLIKE))
        FormatRegistry.register(FakeCodec("yaml", model = FormatCodec.Model.TREE_JSONLIKE))
        FormatRegistry.register(
            FakeCodec("jsch", kind = FormatCodec.Kind.SCHEMA, model = FormatCodec.Model.TREE_JSONLIKE)
        )
        FormatRegistry.register(
            FakeCodec("xsd", kind = FormatCodec.Kind.SCHEMA, model = FormatCodec.Model.TREE_XML)
        )

        // jsch describes both JSON-shaped data formats; xsd describes neither.
        assertEquals(setOf("jsch"), FormatRegistry.schemasFor("json"))
        assertEquals(setOf("jsch"), FormatRegistry.schemasFor("yaml"))
    }

    @Test
    fun `a new JSON-shaped data format pairs with no edit to the schema codec`() {
        FormatRegistry.register(
            FakeCodec("jsch", kind = FormatCodec.Kind.SCHEMA, model = FormatCodec.Model.TREE_JSONLIKE)
        )
        // Added later, by someone else, naming nothing:
        FormatRegistry.register(FakeCodec("ndjson", model = FormatCodec.Model.TREE_JSONLIKE))

        assertEquals(setOf("jsch"), FormatRegistry.schemasFor("ndjson"))
    }

    @Test
    fun `schemasFor is empty for an unknown format and for a schema itself`() {
        FormatRegistry.register(FakeCodec("jsch", kind = FormatCodec.Kind.SCHEMA))

        assertEquals(emptySet(), FormatRegistry.schemasFor("nothing-here"))
        assertEquals(emptySet(), FormatRegistry.schemasFor("jsch"))
    }

    // ── disable: the kill switch, not unloading ──

    @Test
    fun `a disabled format answers exactly like one that was never built`() {
        FormatRegistry.register(FakeCodec("yaml", aliases = setOf("yml")))

        assertTrue(FormatRegistry.disable("yaml"))

        assertNull(FormatRegistry.codec("yaml"))
        assertFalse("yaml" in FormatRegistry.names())
        val e = assertFailsWith<FormatNotAvailableException> { FormatRegistry.require("yaml") }
        assertContains(e.message!!, "not available in this build")
    }

    @Test
    fun `disable is reversible and reports whether it changed anything`() {
        FormatRegistry.register(FakeCodec("yaml"))

        assertTrue(FormatRegistry.disable("yaml"))
        assertFalse(FormatRegistry.disable("yaml"), "already disabled")
        assertEquals(setOf("yaml"), FormatRegistry.disabledNames())

        assertTrue(FormatRegistry.enable("yaml"))
        assertFalse(FormatRegistry.enable("yaml"), "already enabled")
        assertEquals("yaml", FormatRegistry.codec("yaml")?.name)
    }

    @Test
    fun `disabling an unknown format reports false rather than inventing an entry`() {
        assertFalse(FormatRegistry.disable("nothing-here"))
        assertEquals(emptySet(), FormatRegistry.disabledNames())
    }

    @Test
    fun `a disabled format stays out of kind and schema queries`() {
        FormatRegistry.register(FakeCodec("json"))
        FormatRegistry.register(FakeCodec("jsch", kind = FormatCodec.Kind.SCHEMA))

        FormatRegistry.disable("jsch")

        assertEquals(emptySet(), FormatRegistry.of(FormatCodec.Kind.SCHEMA))
        assertEquals(emptySet(), FormatRegistry.schemasFor("json"))
    }

    // ── defaults ──

    @Test
    fun `the defaults describe a text, self-describing, standard format`() {
        val c = FakeCodec("json")

        assertEquals(FormatCodec.Spec.STANDARD, c.spec)
        assertFalse(c.binary, "binary is an encoding and defaults off")
        assertTrue(c.selfDescribing, "most formats carry their own structure")
        assertEquals(ABI_CURRENT, c.abi)
        assertEquals(emptySet(), c.aliases)
    }

    /** The ByteArray entry points must round-trip through UTF-8 for a text codec, unaided. */
    @Test
    fun `a text codec inherits working byte entry points`() {
        val c = FakeCodec("json")
        val options = emptyMap<String, Any>()

        val parsed = c.parse("héllo".toByteArray(Charsets.UTF_8), options, ParseOptions())

        assertEquals("héllo", (parsed as UDM.Scalar).value)
        assertEquals(0, c.serializeToBytes(UDM.Scalar("x"), options, false).size)
    }
}
