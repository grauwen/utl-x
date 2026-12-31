package com.glomidco.utlx.core.format

import com.glomidco.utlx.core.udm.UDM

/**
 * The ABI a codec is built against. Bumped only when [FormatCodec] changes in a way that an
 * out-of-tree codec compiled against an older core could not satisfy — a new abstract member, a
 * changed signature, a changed meaning. Adding a member *with a default* does not bump it.
 *
 * Checked on registration so that a stale third-party jar is refused with a message naming the
 * mismatch, rather than failing later as an `AbstractMethodError` from inside a transformation.
 */
const val ABI_CURRENT: Int = 1

/**
 * One data format, behind one interface, so that adding a format touches no existing dispatch
 * site and omitting one is a runtime message rather than a compile error.
 *
 * Implementations live in `formats/<name>` next to the parser and serializer they adapt; core
 * depends on no format module and this interface does not change that. See
 * `devdocs/plans/format-registry-seam-plan.md` for the design and the four binding times.
 *
 * ### Reading the axes
 *
 * The three metadata axes are deliberately orthogonal and are easy to conflate:
 *
 * | axis | question it answers |
 * |---|---|
 * | [kind] | is this *data*, or a *schema describing* data? — the only meaning of "tier" |
 * | [model] | what *shape* does it carry? — drives schema↔data pairing |
 * | [binary] | is it *bytes* on the wire? — an encoding, never a shape |
 *
 * So `xlsx` is `binary = true` **and** `model = TABULAR`; Avro data is `binary = true` **and**
 * `model = RECORD`. Binary is a route to the model, not a model.
 *
 * ### What a codec must not do
 *
 * **No I/O.** The host resolves every reference — a file, a URL, a provisioned form-class — to
 * bytes before calling [parse]. A codec receives bytes and returns UDM. This is what keeps the
 * same codec usable from the CLI, the daemon and a container with no filesystem.
 *
 * **No registry access.** A codec never asks what else is registered, and neither the lexer nor
 * the parser may consult the registry: if they did, the same script would tokenise differently in
 * different distributions, and the grammar would vary per edition. The language is the union; a
 * distribution is a subset of the codecs.
 */
interface FormatCodec {

    /** Canonical name as written in a header: `"xml"`, `"jsch"`. Lower-case, unique. */
    val name: String

    /** Accepted spellings that are not the canonical one, e.g. `"yml"`, `"json-schema"`. */
    val aliases: Set<String> get() = emptySet()

    /**
     * What the format IS. [Kind.DATA] = a Tier-1 data format; [Kind.SCHEMA] = Tier-2, the UDM
     * carries USDL. This is the axis the word "tier" is reserved for — do not reuse it elsewhere.
     */
    val kind: Kind

    /**
     * Whether the LANGUAGE includes it. [Spec.STANDARD] = part of the specification: covered by
     * the conformance suite and present in every distribution. [Spec.EXTENSION] = available but
     * not guaranteed. Says what the label obliges, which packaging cannot.
     */
    val spec: Spec get() = Spec.STANDARD

    /**
     * The shape of data the codec works with. Pairing a SCHEMA codec to the DATA codecs it can
     * describe is **computed** from this, never declared: `jsch` (TREE_JSONLIKE, SCHEMA)
     * describes `json` and `yaml` (TREE_JSONLIKE, DATA) without either side naming the other, so
     * a new JSON-shaped data format pairs automatically.
     *
     * Declaring it on either side would recreate the coupling the seam removes — the relation is
     * many-to-many.
     */
    val model: Model

    /**
     * ENCODING, not shape: true when the format is bytes in both directions (xlsx). Text codecs
     * ignore the ByteArray entry points and get the UTF-8 default. Orthogonal to [model].
     */
    val binary: Boolean get() = false

    /**
     * False when the bytes cannot be split into fields at all without an external definition — a
     * BINF form-class, a COBOL copybook.
     *
     * **Not** merely "a schema would add names": headerless CSV still has delimiters and parses
     * to positional arrays, so it stays `true` (verified, not assumed). Orthogonal to [binary].
     *
     * A `false` here obliges the host in three ways: auto-detection must never guess the format,
     * the CLI must refuse it with no contract rather than emit garbage, and Message Contract mode
     * must *require* a contract rather than merely offer one.
     */
    val selfDescribing: Boolean get() = true

    /** Rejects a codec built against an incompatible core. Checked on registration. */
    val abi: Int get() = ABI_CURRENT

    /**
     * Parse [text] into UDM.
     *
     * @param options the format's own keys from the header — `FormatSpec.options`, untyped on
     *   purpose: typing it per format would put format knowledge back in core. The codec
     *   validates its own keys and should warn on one it does not recognise.
     * @param parseOptions cross-format strictness and resource bounds, enforced per format.
     */
    fun parse(text: String, options: Map<String, Any>, parseOptions: ParseOptions): UDM

    /**
     * Parse [bytes]. Text codecs inherit the UTF-8 default; a [binary] codec overrides this and
     * treats the String entry point as unsupported.
     */
    fun parse(bytes: ByteArray, options: Map<String, Any>, parseOptions: ParseOptions): UDM =
        parse(bytes.toString(Charsets.UTF_8), options, parseOptions)

    /** Serialize [udm] to text. */
    fun serialize(udm: UDM, options: Map<String, Any>, pretty: Boolean): String

    /** Serialize [udm] to bytes. Text codecs inherit the UTF-8 default. */
    fun serializeToBytes(udm: UDM, options: Map<String, Any>, pretty: Boolean): ByteArray =
        serialize(udm, options, pretty).toByteArray(Charsets.UTF_8)

    /** DATA = a Tier-1 data format. SCHEMA = Tier-2; the UDM carries USDL. */
    enum class Kind { DATA, SCHEMA }

    /** Whether the language specification covers the format, independent of who packages it. */
    enum class Spec { STANDARD, EXTENSION }

    /** The shape carried, from which schema↔data pairing is computed. */
    enum class Model { TREE_JSONLIKE, TREE_XML, TABULAR, RECORD }
}
