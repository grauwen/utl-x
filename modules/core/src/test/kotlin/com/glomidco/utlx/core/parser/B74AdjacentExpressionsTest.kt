package com.glomidco.utlx.core.parser

import com.glomidco.utlx.core.lexer.Lexer
import org.junit.jupiter.api.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * B74 — **two adjacent top-level expressions were accepted and all but the last discarded.**
 *
 * `parseProgram()`'s body loop ran to EOF appending whatever it parsed, so a body holding more
 * than one expression was legal and answered the *last* one. `1 2` answered `2`; `"a" "b"`
 * answered `"b"`. AGENTS.md states the rule the loop broke: **one transformation, one output**.
 *
 * The expensive case is `5-3`, which answers `-3`. That is not an arithmetic bug — the lexer's
 * `-` dispatch is context-free, so `-` followed by a digit is *always* a negative number, and
 * `5-3` is therefore the two tokens `5` and `-3`, exactly as `5 -3` is. Spaced subtraction
 * `5 - 3` is a different token stream and has always answered `2`. The defect was that the
 * unspaced form was accepted *silently* and produced a plausible number.
 *
 * ## Why the check cannot be unconditional
 *
 * When a declared input or output is a **Tier-2** schema format (XSD, JSCH, AVRO, PROTO, TSCH,
 * OSCH) the body is not a transformation at all: it is USDL, a schema document whose many
 * top-level `%directive:` constructs are legitimately a sequence. So the check is gated on the
 * body not being USDL, and `a Tier-2 body keeps its sequence` below pins that gate open. The
 * cost is honest: Tier-2 bodies keep the old last-wins behaviour, because there the sequence is
 * the point.
 *
 * ## The hyphen is a legal identifier character, and must stay one
 *
 * `-` is legal inside an identifier because JSON keys, XML element and attribute names and YAML
 * keys all permit hyphens, and `$input.content-type` has to mean that key. The whole second half
 * of this test exists so the B74 refusal cannot start rejecting a legitimate hyphenated name.
 * Every position a hyphen may legally occupy is covered: input and output declarations, `let`
 * bindings, JSON keys, XML elements and attributes, and a hyphenated *numeric suffix*.
 *
 * Note what `$s2-1` does when `s2` is declared and `s2-1` is not: the lexer's identifier loop
 * has already claimed the hyphen, so the token is the single name `$s2-1` and the answer is
 * `Undefined variable: s2-1`. There is no dangling `-1` and B74 never fires on it — the
 * malformed reference was already named rather than silently given a value. Both directions are
 * pinned below, because this is the one hyphen case where a reader might expect arithmetic.
 *
 * Sibling coverage: [com.glomidco.utlx.core.types.B54SubtractionHintTest] handles the *member
 * access* half of the hyphen trap (`$input.total-discount` reading a key nobody defined) in the
 * type checker, where a schema makes a hint possible. B74 is the top-level juxtaposition half.
 * Juxtaposition *inside* an object value (`{ r: 1 2 }`) was always a parse error.
 */
class B74AdjacentExpressionsTest {

    private fun parse(body: String, header: String = "input json\noutput json"): ParseResult {
        val source = "%utlx 1.0\n$header\n---\n$body"
        return Parser(Lexer(source).tokenize(), source).parse()
    }

    private fun assertParses(body: String, why: String, header: String = "input json\noutput json") {
        val r = parse(body, header)
        assertIs<ParseResult.Success>(
            r, "$why — expected a parse, got: ${(r as? ParseResult.Failure)?.errors}"
        )
    }

    private fun errorsOf(body: String, header: String = "input json\noutput json"): List<String> {
        val r = parse(body, header)
        assertIs<ParseResult.Failure>(r, "expected a parse error, but it parsed: $body")
        return r.errors.map { it.message }
    }

    private fun assertRejects(body: String, why: String) {
        val messages = errorsOf(body)
        assertTrue(
            messages.any { "Unexpected second expression" in it },
            "$why — expected the B74 diagnostic, got: $messages"
        )
    }

    // ── vacuity guard: the harness must really be parsing ──

    @Test
    fun `the harness parses a plain script and rejects obvious nonsense`() {
        assertParses("{ v: 1 }", "a bare object literal is valid")
        assertIs<ParseResult.Failure>(parse("{ v: "), "an unclosed object is not")
    }

    // ── what B74 refuses ──

    @Test
    fun `two adjacent literals are refused`() {
        assertRejects("1 2", "two numbers are two expressions")
        assertRejects("\"a\" \"b\"", "two strings are two expressions")
        assertRejects("true false", "two booleans are two expressions")
    }

    @Test
    fun `two adjacent object literals are refused`() {
        assertRejects("{ a: 1 }\n{ b: 2 }", "the shape a real script hits — a stray second body")
    }

    @Test
    fun `unspaced subtraction is refused rather than silently answering the negative`() {
        // Both of these lex identically: NUMBER(5), NUMBER(-3). Before B74 both answered -3.
        assertRejects("5-3", "the form an author writes believing it is arithmetic")
        assertRejects("5 -3", "the same token stream, written with a space")
        assertRejects("10-4", "not specific to 5 and 3")
    }

    @Test
    fun `the diagnostic names the spacing fix`() {
        val message = errorsOf("5-3").first { "Unexpected second expression" in it }
        assertTrue(
            "`a - b`" in message,
            "an author who wrote `5-3` needs to be told to space it: $message"
        )
        assertTrue(
            "identifier character" in message,
            "and told why, or the advice looks arbitrary: $message"
        )
    }

    // ── the Tier-2 gate: a USDL body is legitimately a sequence ──

    @Test
    fun `a Tier-2 output keeps its sequence`() {
        // A USDL body is a schema document, not a transformation. Many top-level constructs are
        // correct there, so B74 must not fire. If this starts failing, USDL has been broken.
        assertParses(
            "{ a: 1 }\n{ b: 2 }",
            "a Tier-2 output means the body is USDL",
            header = "input json\noutput xsd"
        )
        assertParses(
            "{ a: 1 }\n{ b: 2 }",
            "a Tier-2 input means the same",
            header = "input xsd\noutput json"
        )
    }

    @Test
    fun `a Tier-1 body with the same text is still refused`() {
        // The pair above and this one differ only in the declared format, which is what proves
        // the gate is reading the header rather than always allowing or always refusing.
        assertRejects("{ a: 1 }\n{ b: 2 }", "json in, json out, so the one-output rule applies")
    }

    // ── a hyphen in every position where it is legal ──

    @Test
    fun `spaced subtraction still parses`() {
        assertParses("5 - 3", "the correct spelling of arithmetic")
        assertParses("\$input.total - \$input.discount", "and over member access")
    }

    @Test
    fun `a hyphenated input declaration and reference parse`() {
        assertParses(
            "{ r: \$my-input.my-key }",
            "a hyphenated input name is declarable and referenceable",
            header = "input: my-input json\noutput json"
        )
    }

    @Test
    fun `a hyphenated output declaration parses`() {
        assertParses(
            "{ r: 1 }",
            "a hyphenated output name is declarable",
            header = "input json\noutput: my-out json"
        )
    }

    @Test
    fun `several hyphenated inputs parse together`() {
        assertParses(
            "{ a: \$order-header.id, b: \$line-items.rows }",
            "two hyphenated names, each with its own format",
            header = "input: order-header xml, line-items json\noutput json"
        )
    }

    @Test
    fun `a hyphenated let binding parses`() {
        assertParses("let my-var = 10\n{ r: my-var }", "`-` is legal in a variable name")
        assertParses("let my-var = 10; { r: my-var }", "including with B61's `;` separator")
    }

    @Test
    fun `hyphenated keys and XML names parse`() {
        assertParses("{ r: \$input.my-key }", "a hyphenated JSON key")
        assertParses("{ r: \$input.doc.@content-type }", "a hyphenated XML attribute")
        assertParses("{ r: \$input.doc.my-elem.@order-id }", "a hyphenated XML element and attribute")
        assertParses("{ \"out-key\": 1 }", "a hyphenated key being written, quoted")
        assertParses("{ out-key: 1 }", "and unquoted")
    }

    @Test
    fun `a multi-hyphen name parses`() {
        assertParses("{ r: \$input.a-b-c }", "nothing caps the number of hyphens in a name")
        assertParses(
            "{ r: \$a-b-c.v }",
            "including in an input name",
            header = "input: a-b-c json\noutput json"
        )
    }

    // ── the hyphenated numeric suffix, both directions ──

    @Test
    fun `a hyphenated numeric suffix resolves when it is declared`() {
        assertParses(
            "{ a: \$s2.total, b: \$s2-1.total }",
            "`s2-1` is a name like any other when the header declares it, and `\$s2` still works",
            header = "input: s2 json, s2-1 json\noutput json"
        )
    }

    @Test
    fun `an undeclared hyphenated numeric suffix is one undefined name, not a subtraction`() {
        // The user's question: `$s2-1` where `s2` exists and `s2-1` does not. The lexer's
        // identifier loop claims the hyphen, so this is the single token `$s2-1` -- it parses,
        // and resolution later reports `Undefined variable: s2-1`. It is NOT split into `$s2`
        // and `-1`, so B74 does not fire and no number is silently produced. A malformed
        // reference is named, which is the right answer.
        assertParses(
            "{ r: \$s2-1 }",
            "it parses as one name; the undefined-variable error comes from resolution",
            header = "input: s2 json\noutput json"
        )
        val messages = errorsOf("{ r: \$s2-1 }\n{ r2: 1 }", header = "input: s2 json\noutput json")
        assertTrue(
            messages.any { "Unexpected second expression" in it },
            "and a genuine second expression after it is still caught: $messages"
        )
    }
}
