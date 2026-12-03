package com.glomidco.utlx.daemon.commands

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * IB11: `--log-level` was parsed into `options["logging.level"]` and never read.
 *
 * Root cause, for the record: the value was meant to arrive via
 * `DaemonConfig.logging.level`, but `DaemonConfig.load()` discards its `cliOverrides`
 * (`config = DaemonConfig()`), so that field is permanently the `"INFO"` default -- and its
 * only reader was a commented-out Ktor `CallLogging` block. Every flag that *does* work is
 * read out of the options map at its use site; this one relied on the config merge, and the
 * merge is a stub.
 *
 * So the regression this guards is not "does logback accept a level" but "does the flag reach
 * the root logger at all". The assertions are therefore on `isDebugEnabled` / `isInfoEnabled`
 * -- what a caller actually observes -- not only on the level field.
 */
class IB11LogLevelTest {

    private lateinit var context: LoggerContext
    private var original: Level? = null

    @BeforeEach
    fun captureRootLevel() {
        val factory = LoggerFactory.getILoggerFactory()
        // Vacuity guard. applyLogLevel() takes a guarded `is LoggerContext` branch and only
        // warns otherwise, so if the test JVM were ever bound to another slf4j backend these
        // tests would pass while exercising nothing. Fail loudly instead.
        assertTrue(
            factory is LoggerContext,
            "expected logback-classic to be the bound slf4j backend, got ${factory::class.java.name}"
        )
        context = factory
        original = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).level
    }

    @AfterEach
    fun restoreRootLevel() {
        // The root logger is global to the test JVM; leaving it at DEBUG would flood every
        // later test in this module.
        context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).level = original
    }

    private fun root() = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)

    @Test
    fun `a recognised level reaches the root logger`() {
        root().level = Level.INFO
        // Vacuity guard: the assertion below is only meaningful if DEBUG is off to begin with.
        assertFalse(root().isDebugEnabled, "precondition: DEBUG must be off before the call")

        StartCommand.applyLogLevel("DEBUG")

        assertEquals(Level.DEBUG, root().level)
        assertTrue(root().isDebugEnabled, "a caller must actually see DEBUG enabled")
    }

    @Test
    fun `the level name is case-insensitive`() {
        root().level = Level.DEBUG

        StartCommand.applyLogLevel("warn")

        assertEquals(Level.WARN, root().level)
        assertFalse(root().isInfoEnabled, "WARN must silence INFO -- the point of the flag")
    }

    @Test
    fun `the flag reaches the root logger from real argv`() {
        // The link that was actually broken: --log-level parsed into options["logging.level"]
        // and nothing read that key. Driving the real parser is what guards it; a test calling
        // applyLogLevel() directly would still pass with the flag unwired.
        root().level = Level.INFO
        val options = StartCommand.parseArguments(
            arrayOf("start", "--api", "--api-port", "7779", "--log-level", "WARN")
        )
        assertEquals("WARN", options["logging.level"], "the parser must still use this key")

        StartCommand.applyLogLevelFrom(options)

        assertEquals(Level.WARN, root().level)
        assertFalse(root().isInfoEnabled)
    }

    @Test
    fun `no --log-level leaves the configured level alone`() {
        root().level = Level.INFO
        val options = StartCommand.parseArguments(arrayOf("start", "--api"))

        StartCommand.applyLogLevelFrom(options)

        assertEquals(Level.INFO, root().level, "absence of the flag must not change anything")
    }

    @Test
    fun `an unrecognised level leaves the current level alone`() {
        root().level = Level.INFO

        StartCommand.applyLogLevel("banana")

        assertEquals(Level.INFO, root().level, "a typo must not silently turn logging off")
        assertTrue(root().isInfoEnabled)
    }
}
