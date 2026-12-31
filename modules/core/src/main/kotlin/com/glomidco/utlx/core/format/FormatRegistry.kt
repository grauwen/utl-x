package com.glomidco.utlx.core.format

import java.util.ServiceLoader
import java.util.concurrent.ConcurrentHashMap

/**
 * Raised when a format is named that this build does not carry, or carries but has disabled.
 *
 * The message is part of the contract: it must name the format and say *build*, because under
 * editions the same script will work in the IDE and fail on a lean native CLI. Never a
 * `ClassNotFoundException`, never a silent fallback to JSON.
 */
class FormatNotAvailableException(val format: String, message: String) : Exception(message)

/**
 * Raised when two codecs claim the same name. Silent last-wins is a supply-chain hazard — a
 * dropped jar quietly shadowing `json` is a content-integrity failure — so the default is to
 * refuse and name both.
 */
class FormatConflictException(message: String) : Exception(message)

/**
 * The formats this build carries.
 *
 * Populated three ways, which is the asymmetry the deployment model already has (see
 * `devdocs/plans/format-registry-seam-plan.md`, *Alternatives* → F):
 *
 * | artifact | mechanism |
 * |---|---|
 * | `utlx` (native CLI) | explicit [register] from a generated file — closed world by construction |
 * | `utlxe` (engine) | the same, plus [ServiceLoader] discovery when a deployment adds a jar |
 * | `utlxd` (daemon) | both, plus a plugin directory |
 *
 * The interface is identical in all three; only *who populates the registry* differs.
 *
 * **Discovery is lazy and happens once.** [ServiceLoader] resolves at JVM startup and, in a
 * GraalVM native image, during the image build — verified by spike on 2026-12-15, with no extra
 * configuration, because `cli/.../resource-config.json` already preserves `META-INF/services/.*`.
 *
 * Thread-safe: `utlxe` is long-running and serves concurrent requests.
 */
object FormatRegistry {

    private val codecs = ConcurrentHashMap<String, FormatCodec>()
    private val disabled = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var discovered = false
    private val discoveryLock = Any()

    /**
     * Discover codecs published through `META-INF/services`. Idempotent and lazy — called by
     * every lookup, does work only once.
     *
     * Explicit [register] calls made before the first lookup are *not* overwritten: a generated
     * floor wins over discovery, so a native build's closed set cannot be shadowed by a jar that
     * happens to be on the classpath.
     */
    private fun ensureDiscovered() {
        if (discovered) return
        synchronized(discoveryLock) {
            if (discovered) return
            ServiceLoader.load(FormatCodec::class.java, FormatCodec::class.java.classLoader)
                .forEach { register(it) }
            discovered = true
        }
    }

    /**
     * Add [codec] under its canonical name and every alias.
     *
     * @param override replace an existing registration instead of refusing. Reserved for a host
     *   that means it — the default refuses, per the supply-chain reasoning on
     *   [FormatConflictException].
     * @throws FormatConflictException if the name or an alias is already claimed by a different
     *   codec and [override] is false.
     * @throws IllegalArgumentException if the codec's [FormatCodec.abi] does not match
     *   [ABI_CURRENT], or its name is not lower-case.
     */
    fun register(codec: FormatCodec, override: Boolean = false) {
        require(codec.abi == ABI_CURRENT) {
            "codec '${codec.name}' was built against UTL-X format ABI ${codec.abi}, " +
                "this core provides ABI $ABI_CURRENT — rebuild the codec against this release"
        }
        require(codec.name == codec.name.lowercase() && codec.name.isNotBlank()) {
            "codec name '${codec.name}' must be lower-case and non-blank"
        }

        for (key in listOf(codec.name) + codec.aliases) {
            val existing = codecs[key]
            if (existing != null && existing !== codec && !override) {
                val how = if (key == codec.name) "name" else "alias"
                throw FormatConflictException(
                    "two codecs claim the format $how '$key': " +
                        "${existing::class.qualifiedName} and ${codec::class.qualifiedName}. " +
                        "Remove one from the build, or register with override = true if this is deliberate."
                )
            }
            codecs[key] = codec
        }
    }

    /** The codec for [name] or an alias of it, or `null` when this build does not carry it. */
    fun codec(name: String): FormatCodec? {
        ensureDiscovered()
        val key = name.lowercase()
        if (key in disabled) return null
        return codecs[key]
    }

    /**
     * The codec for [name], or [FormatNotAvailableException] naming the format and what this
     * build does carry.
     */
    fun require(name: String): FormatCodec {
        codec(name)?.let { return it }
        val available = names().sorted()
        val suffix = if (available.isEmpty()) "" else " Available: ${available.joinToString(", ")}."
        throw FormatNotAvailableException(
            name,
            "format '$name' is not available in this build.$suffix"
        )
    }

    /** Canonical names of every enabled codec — for help text and allow-lists. Aliases excluded. */
    fun names(): Set<String> {
        ensureDiscovered()
        return codecs.values
            .asSequence()
            .map { it.name }
            .filter { it !in disabled }
            .toSortedSet()
    }

    /** Canonical names of every enabled codec of [kind]. */
    fun of(kind: FormatCodec.Kind): Set<String> {
        ensureDiscovered()
        return codecs.values
            .asSequence()
            .filter { it.kind == kind && it.name !in disabled }
            .map { it.name }
            .toSortedSet()
    }

    /**
     * SCHEMA codecs whose [FormatCodec.model] matches that of [dataFormat] — "what can describe
     * my chosen input?", which is Message Contract mode's question.
     *
     * Computed from the shared model, never a hand-maintained map: `jsch` describes `json` and
     * `yaml` because all three declare TREE_JSONLIKE, so a new JSON-shaped data format pairs with
     * no edit to either side. Empty when [dataFormat] is unknown or is itself a schema.
     */
    fun schemasFor(dataFormat: String): Set<String> {
        val data = codec(dataFormat) ?: return emptySet()
        if (data.kind != FormatCodec.Kind.DATA) return emptySet()
        return codecs.values
            .asSequence()
            .filter { it.kind == FormatCodec.Kind.SCHEMA && it.model == data.model }
            .filter { it.name !in disabled }
            .map { it.name }
            .toSortedSet()
    }

    /**
     * Make [name] unavailable without unloading anything — the kill switch.
     *
     * New work gets the same message as a format that was never built, while transformations not
     * using it keep running. Works on the JVM *and* in a native image, because it is a map
     * mutation and nothing more.
     *
     * This is **disable**, not unload: the class stays loaded and no memory is reclaimed. The
     * vocabulary matters — see the plan's *Dynamic registration and deregistration*, which
     * explains why genuine unloading is out of scope.
     *
     * @return true if the format existed and was enabled.
     */
    fun disable(name: String): Boolean {
        ensureDiscovered()
        val key = name.lowercase()
        if (codecs[key] == null) return false
        return disabled.add(codecs[key]!!.name)
    }

    /** Reverse [disable]. Returns true if the format was disabled. */
    fun enable(name: String): Boolean {
        ensureDiscovered()
        val key = name.lowercase()
        val canonical = codecs[key]?.name ?: name.lowercase()
        return disabled.remove(canonical)
    }

    /** Canonical names currently disabled. */
    fun disabledNames(): Set<String> = disabled.toSortedSet()

    /**
     * Drop every registration and re-arm discovery.
     *
     * For tests only: the registry is a process-wide singleton, so a test that registers a codec
     * would otherwise leak into the next one.
     */
    internal fun resetForTesting() {
        codecs.clear()
        disabled.clear()
        discovered = false
    }
}
