package com.glomidco.utlx.formats.csv

import com.glomidco.utlx.core.udm.UDM
import com.glomidco.utlx.core.format.ExactNumber
import com.glomidco.utlx.core.interpreter.RuntimeValue
import java.io.Writer
import java.io.StringWriter

/**
 * Regional number format for CSV output
 */
enum class RegionalFormat {
    NONE,      // No regional formatting (standard period decimal)
    USA,       // USA/UK/Asia: comma thousands, period decimal (1,234.56)
    EUROPEAN,  // European: period thousands, comma decimal (1.234,56)
    FRENCH,    // French: space thousands, comma decimal (1 234,56)
    SWISS      // Swiss: apostrophe thousands, period decimal (1'234.56)
}

/**
 * CSV Serializer - Converts UDM or RuntimeValue to CSV
 *
 * Expected input structure (with headers):
 * UDM.Array([
 *   UDM.Object({"Name": "Alice", "Age": 30}),
 *   UDM.Object({"Name": "Bob", "Age": 25})
 * ])
 *
 * Output:
 * Name,Age
 * Alice,30
 * Bob,25
 *
 * Without headers:
 * UDM.Array([
 *   UDM.Array([Scalar("Alice"), Scalar(30)]),
 *   UDM.Array([Scalar("Bob"), Scalar(25)])
 * ])
 *
 * Output:
 * Alice,30
 * Bob,25
 *
 * Regional Number Formatting:
 * When regionalFormat is specified, all numeric values are automatically
 * formatted according to regional conventions:
 * - USA: renderUSNumber() - 1,234.56
 * - EUROPEAN: renderEUNumber() - 1.234,56
 * - FRENCH: renderFrenchNumber() - 1 234,56
 * - SWISS: renderSwissNumber() - 1'234.56
 */
class CSVSerializer(
    private val dialect: CSVDialect = CSVDialect.DEFAULT,
    private val includeHeaders: Boolean = true,
    private val includeBOM: Boolean = false,
    private val regionalFormat: RegionalFormat = RegionalFormat.NONE,
    private val decimals: Int = 2,
    private val useThousands: Boolean = true
) {
    /**
     * Serialize UDM to CSV string
     */
    /**
     * B20: Serialize UDM to CSV bytes with optional charset.
     * Defaults to UTF-8. For ISO-8859-1 or other legacy encodings, pass the charset.
     */
    fun serializeToBytes(udm: UDM, charset: java.nio.charset.Charset = Charsets.UTF_8): ByteArray =
        serialize(udm).toByteArray(charset)

    fun serialize(udm: UDM): String {
        val writer = StringWriter()
        // Add BOM if requested (useful for Excel UTF-8 compatibility)
        if (includeBOM) {
            writer.write("\uFEFF")
        }
        serialize(udm, writer)
        return writer.toString()
    }
    
    /**
     * Serialize RuntimeValue to CSV string
     */
    fun serialize(value: RuntimeValue): String {
        val writer = StringWriter()
        // Add BOM if requested (useful for Excel UTF-8 compatibility)
        if (includeBOM) {
            writer.write("\uFEFF")
        }
        serialize(value, writer)
        return writer.toString()
    }
    
    /**
     * Serialize UDM to Writer
     */
    fun serialize(udm: UDM, writer: Writer) {
        when (udm) {
            is UDM.Array -> serializeArray(udm, writer)
            is UDM.Object -> {
                // Check for special {headers: [...], rows: [...]} pattern
                if (udm.properties.containsKey("headers") && udm.properties.containsKey("rows")) {
                    val headersValue = udm.properties["headers"]
                    val rowsValue = udm.properties["rows"]

                    if (headersValue is UDM.Array && rowsValue is UDM.Array) {
                        // Write headers
                        if (includeHeaders) {
                            val headers = headersValue.elements.map { extractValue(it) }
                            writeRow(writer, headers)
                        }

                        // Write rows
                        rowsValue.elements.forEach { row ->
                            if (row is UDM.Array) {
                                val values = row.elements.map { extractValue(it) }
                                writeRow(writer, values)
                            }
                        }
                        return
                    }
                }

                // Single object - treat as one-row table
                val headers = udm.keys().toList()
                if (includeHeaders) {
                    writeRow(writer, headers)
                }
                val values = headers.map { extractValue(udm.get(it), it) }
                writeRow(writer, values)
            }
            else -> {
                // Single value - one cell
                writer.write(escapeField(extractValue(udm)))
            }
        }
    }
    
    /**
     * Serialize RuntimeValue to Writer
     */
    fun serialize(value: RuntimeValue, writer: Writer) {
        when (value) {
            is RuntimeValue.ArrayValue -> serializeRuntimeArray(value, writer)
            is RuntimeValue.ObjectValue -> {
                // Check for special {headers: [...], rows: [...]} pattern
                if (value.properties.containsKey("headers") && value.properties.containsKey("rows")) {
                    val headersValue = value.properties["headers"]
                    val rowsValue = value.properties["rows"]

                    if (headersValue is RuntimeValue.ArrayValue && rowsValue is RuntimeValue.ArrayValue) {
                        // Write headers
                        if (includeHeaders) {
                            val headers = headersValue.elements.map { extractRuntimeValue(it) }
                            writeRow(writer, headers)
                        }

                        // Write rows
                        rowsValue.elements.forEach { row ->
                            if (row is RuntimeValue.ArrayValue) {
                                val values = row.elements.map { extractRuntimeValue(it) }
                                writeRow(writer, values)
                            }
                        }
                        return
                    }
                }

                // Single object - treat as one-row table
                val headers = value.properties.keys.toList()
                if (includeHeaders) {
                    writeRow(writer, headers)
                }
                val values = headers.map { extractRuntimeValue(value.properties[it], it) }
                writeRow(writer, values)
            }
            is RuntimeValue.UDMValue -> serialize(value.udm, writer)
            else -> writer.write(escapeField(extractRuntimeValue(value)))
        }
    }
    
    private fun serializeArray(array: UDM.Array, writer: Writer) {
        if (array.isEmpty()) return
        
        val first = array.elements.first()
        
        when (first) {
            is UDM.Object -> {
                // Array of objects - treat as table with headers
                // B77: this was `first.keys()`, so the first record alone decided the columns and
                // a key appearing only in a later record was dropped with no error and exit 0 --
                // which meant record ORDER decided which values survived. The union in first-seen
                // order keeps record 1's columns in their existing positions and appends anything
                // new after them, so output that was already uniform is byte-identical. A record
                // missing a column still yields an empty cell via extractValue's `null -> ""`.
                val headers = array.elements
                    .filterIsInstance<UDM.Object>()
                    .flatMap { it.keys() }
                    .distinct()
                
                if (includeHeaders) {
                    writeRow(writer, headers)
                }
                
                array.elements.forEach { element ->
                    if (element is UDM.Object) {
                        val values = headers.map { extractValue(element.get(it), it) }
                        writeRow(writer, values)
                    }
                }
            }
            
            is UDM.Array -> {
                // Array of arrays - just write rows
                array.elements.forEach { element ->
                    if (element is UDM.Array) {
                        val values = element.elements.map { extractValue(it) }
                        writeRow(writer, values)
                    }
                }
            }
            
            else -> {
                // Array of scalars - single column
                if (includeHeaders) {
                    writer.write("value")
                    writer.write(dialect.lineTerminator)
                }
                array.elements.forEach { element ->
                    writer.write(escapeField(extractValue(element)))
                    writer.write(dialect.lineTerminator)
                }
            }
        }
    }
    
    private fun serializeRuntimeArray(array: RuntimeValue.ArrayValue, writer: Writer) {
        if (array.elements.isEmpty()) return
        
        val first = array.elements.first()
        
        when (first) {
            is RuntimeValue.ObjectValue -> {
                // Array of objects
                // B77: same defect as serializeArray above, and it must be fixed in both -- this
                // path serves the compiled strategy and the engine, the UDM one the interpreter
                // and the CLI. Fixing one alone would turn a consistent bug into a
                // strategy-dependent one, which is the B48 failure mode.
                val headers = array.elements
                    .filterIsInstance<RuntimeValue.ObjectValue>()
                    .flatMap { it.properties.keys }
                    .distinct()
                
                if (includeHeaders) {
                    writeRow(writer, headers)
                }
                
                array.elements.forEach { element ->
                    if (element is RuntimeValue.ObjectValue) {
                        val values = headers.map { extractRuntimeValue(element.properties[it], it) }
                        writeRow(writer, values)
                    }
                }
            }
            
            is RuntimeValue.ArrayValue -> {
                // Array of arrays
                array.elements.forEach { element ->
                    if (element is RuntimeValue.ArrayValue) {
                        val values = element.elements.map { extractRuntimeValue(it) }
                        writeRow(writer, values)
                    }
                }
            }
            
            else -> {
                // Array of scalars
                if (includeHeaders) {
                    writer.write("value")
                    writer.write(dialect.lineTerminator)
                }
                array.elements.forEach { element ->
                    writer.write(escapeField(extractRuntimeValue(element)))
                    writer.write(dialect.lineTerminator)
                }
            }
        }
    }
    
    private fun writeRow(writer: Writer, values: List<String>) {
        values.forEachIndexed { index, value ->
            writer.write(escapeField(value))
            if (index < values.size - 1) {
                writer.write(dialect.delimiter.toString())
            }
        }
        writer.write(dialect.lineTerminator)
    }
    
    private fun escapeField(value: String): String {
        // Check if field needs quoting
        val needsQuoting = value.contains(dialect.delimiter) ||
                          value.contains(dialect.quote) ||
                          value.contains('\n') ||
                          value.contains('\r') ||
                          value.startsWith(" ") ||
                          value.endsWith(" ")
        
        if (!needsQuoting) {
            return value
        }
        
        // Quote and escape internal quotes
        val escaped = value.replace(
            dialect.quote.toString(),
            "${dialect.quote}${dialect.quote}"
        )
        
        return "${dialect.quote}$escaped${dialect.quote}"
    }
    
    private fun extractValue(udm: UDM?, column: String? = null): String {
        return when (udm) {
            null -> ""
            is UDM.Scalar -> {
                when (val v = udm.value) {
                    null -> ""
                    is Boolean -> v.toString()
                    is Number -> formatNumber(v)
                    else -> v.toString()
                }
            }
            is UDM.DateTime -> udm.toISOString()
            // B76: this was `else -> udm.toString()`, which wrote the Kotlin data-class dump
            // -- `Object(properties={...}, attributes={}, name=..., metadata={})` -- into the
            // cell and returned exit 0. The file was valid CSV, so nothing downstream noticed.
            // CSV is flat by definition: a nested value has no representation in it, and saying
            // so is the only answer that cannot mislead. Flattening would be a feature with its
            // own design (collisions, arrays, depth) -- not this fix.
            else -> throw CSVSerializeException(nestedValueMessage(udm, column))
        }
    }

    /** B76: one message for both extract paths, so they cannot drift. */
    private fun nestedValueMessage(value: Any?, column: String?): String {
        val kind = when (value) {
            is UDM.Object -> "object"
            is UDM.Array -> "array"
            else -> value?.let { it::class.simpleName } ?: "value"
        }
        val at = column?.let { " at column '$it'" } ?: ""
        return "CSV cannot represent a nested $kind$at. Flatten it in the transformation " +
            "(select the fields you want as columns), or choose a different output format."
    }

    /**
     * Format a number according to the configured regional format
     * Uses Java's DecimalFormat with locale-specific symbols (same approach as stdlib)
     */
    private fun formatNumber(value: Number): String {
        if (regionalFormat == RegionalFormat.NONE) {
            // B35: exact types render as written; the Double path below is unchanged.
            ExactNumber.renderExactOrNull(value)?.let { return it }
            // No regional formatting - standard output.
            // B37: integrality is a Long round-trip, not `% 1.0 == 0.0` — see ExactNumber.
            val d = value.toDouble()
            return ExactNumber.integralLongOrNull(d)?.toString() ?: d.toString()
        }

        // Regional formatting is DecimalFormat-based and so inherently Double-based: it rounds to a
        // fixed number of decimals by design, which is a presentation choice rather than a loss of
        // the parsed value.
        val d = value.toDouble()

        // Apply regional formatting using Java's DecimalFormat (same as stdlib)
        return when (regionalFormat) {
            RegionalFormat.USA -> formatUSNumber(d, decimals, useThousands)
            RegionalFormat.EUROPEAN -> formatEUNumber(d, decimals, useThousands)
            RegionalFormat.FRENCH -> formatFrenchNumber(d, decimals, useThousands)
            RegionalFormat.SWISS -> formatSwissNumber(d, decimals, useThousands)
            RegionalFormat.NONE -> d.toString()
        }
    }

    /**
     * Format number in USA/UK/Asia style: comma thousands, period decimal
     * Example: 1234.56 -> "1,234.56"
     * (Same implementation as stdlib RegionalNumberFunctions.formatUSNumber)
     */
    private fun formatUSNumber(value: Double, decimals: Int, useThousands: Boolean): String {
        val decimalFormat = if (decimals > 0) {
            "0.${"0".repeat(decimals)}"
        } else {
            "0"
        }

        val pattern = if (useThousands) {
            "#,##$decimalFormat"
        } else {
            "#$decimalFormat"
        }

        val formatter = java.text.DecimalFormat(pattern, java.text.DecimalFormatSymbols.getInstance(java.util.Locale.US))
        return formatter.format(value)
    }

    /**
     * Format number in European style: period thousands, comma decimal
     * Example: 1234.56 -> "1.234,56"
     * (Same implementation as stdlib RegionalNumberFunctions.formatEUNumber)
     */
    private fun formatEUNumber(value: Double, decimals: Int, useThousands: Boolean): String {
        val decimalFormat = if (decimals > 0) {
            "0.${"0".repeat(decimals)}"
        } else {
            "0"
        }

        val pattern = if (useThousands) {
            "#,##$decimalFormat"
        } else {
            "#$decimalFormat"
        }

        // Locale-independent (like formatSwissNumber): format with the always-available US locale,
        // then swap separators -> period thousands, comma decimal. Avoids depending on Locale.GERMANY,
        // which is absent in the GraalVM native image (would silently fall back to US). See B33.
        val formatter = java.text.DecimalFormat(pattern, java.text.DecimalFormatSymbols.getInstance(java.util.Locale.US))
        val usFormatted = formatter.format(value) // e.g. "1,234.56"
        return buildString(usFormatted.length) {
            for (c in usFormatted) append(when (c) { ',' -> '.'; '.' -> ','; else -> c })
        }
    }

    /**
     * Format number in Swiss style: apostrophe thousands, period decimal
     * Example: 1234.56 -> "1'234.56"
     * (Same implementation as stdlib RegionalNumberFunctions.formatSwissNumber)
     */
    private fun formatSwissNumber(value: Double, decimals: Int, useThousands: Boolean): String {
        val decimalFormat = if (decimals > 0) {
            "0.${"0".repeat(decimals)}"
        } else {
            "0"
        }

        val pattern = if (useThousands) {
            "#,##$decimalFormat"
        } else {
            "#$decimalFormat"
        }

        // Use US locale as base and then replace comma with apostrophe
        val formatter = java.text.DecimalFormat(pattern, java.text.DecimalFormatSymbols.getInstance(java.util.Locale.US))
        val usFormatted = formatter.format(value)
        return usFormatted.replace(',', '\'')
    }

    /**
     * Format number in French style: space thousands, comma decimal
     * Example: 1234.56 -> "1 234,56" (with U+202F narrow no-break space)
     * (Same implementation as stdlib RegionalNumberFunctions.formatFrenchNumber)
     */
    private fun formatFrenchNumber(value: Double, decimals: Int, useThousands: Boolean): String {
        val decimalFormat = if (decimals > 0) {
            "0.${"0".repeat(decimals)}"
        } else {
            "0"
        }

        val pattern = if (useThousands) {
            "#,##$decimalFormat"
        } else {
            "#$decimalFormat"
        }

        // Locale-independent (like formatSwissNumber): format with the always-available US locale,
        // then swap separators -> U+202F narrow-no-break-space thousands, comma decimal. Avoids
        // depending on Locale.FRANCE (absent in the native image). U+202F exactly reproduces the old
        // Locale.FRANCE output on both JVM and native, matching the conformance fixtures. See B33.
        val formatter = java.text.DecimalFormat(pattern, java.text.DecimalFormatSymbols.getInstance(java.util.Locale.US))
        val usFormatted = formatter.format(value) // e.g. "1,234.56"
        return buildString(usFormatted.length) {
            for (c in usFormatted) append(when (c) { ',' -> '\u202F'; '.' -> ','; else -> c })
        }
    }

    private fun extractRuntimeValue(value: RuntimeValue?, column: String? = null): String {
        return when (value) {
            null -> ""
            is RuntimeValue.StringValue -> value.value
            is RuntimeValue.NumberValue -> formatNumber(value.value)
            is RuntimeValue.BooleanValue -> value.value.toString()
            is RuntimeValue.NullValue -> ""
            is RuntimeValue.UDMValue -> extractValue(value.udm, column)
            // B76: the twin of the branch above. Fixing only one moves the defect to whichever
            // path the caller happens to take.
            else -> throw CSVSerializeException(nestedValueMessage(value, column))
        }
    }
}

/**
 * Convenience extension for CSV serialization
 */
object CSVFormat {
    /**
     * Serialize to CSV with headers
     */
    fun stringify(
        udm: UDM,
        dialect: CSVDialect = CSVDialect.DEFAULT,
        regionalFormat: RegionalFormat = RegionalFormat.NONE,
        decimals: Int = 2,
        useThousands: Boolean = true
    ): String {
        return CSVSerializer(
            dialect = dialect,
            includeHeaders = true,
            regionalFormat = regionalFormat,
            decimals = decimals,
            useThousands = useThousands
        ).serialize(udm)
    }

    fun stringify(
        value: RuntimeValue,
        dialect: CSVDialect = CSVDialect.DEFAULT,
        regionalFormat: RegionalFormat = RegionalFormat.NONE,
        decimals: Int = 2,
        useThousands: Boolean = true
    ): String {
        return CSVSerializer(
            dialect = dialect,
            includeHeaders = true,
            regionalFormat = regionalFormat,
            decimals = decimals,
            useThousands = useThousands
        ).serialize(value)
    }

    /**
     * Serialize to CSV without headers
     */
    fun stringifyWithoutHeaders(
        udm: UDM,
        dialect: CSVDialect = CSVDialect.DEFAULT,
        regionalFormat: RegionalFormat = RegionalFormat.NONE,
        decimals: Int = 2,
        useThousands: Boolean = true
    ): String {
        return CSVSerializer(
            dialect = dialect,
            includeHeaders = false,
            regionalFormat = regionalFormat,
            decimals = decimals,
            useThousands = useThousands
        ).serialize(udm)
    }

    fun stringifyWithoutHeaders(
        value: RuntimeValue,
        dialect: CSVDialect = CSVDialect.DEFAULT,
        regionalFormat: RegionalFormat = RegionalFormat.NONE,
        decimals: Int = 2,
        useThousands: Boolean = true
    ): String {
        return CSVSerializer(
            dialect = dialect,
            includeHeaders = false,
            regionalFormat = regionalFormat,
            decimals = decimals,
            useThousands = useThousands
        ).serialize(value)
    }

    /**
     * Serialize to TSV (tab-separated values)
     */
    fun stringifyTSV(
        udm: UDM,
        regionalFormat: RegionalFormat = RegionalFormat.NONE,
        decimals: Int = 2,
        useThousands: Boolean = true
    ): String {
        return CSVSerializer(
            dialect = CSVDialect.TSV,
            includeHeaders = true,
            regionalFormat = regionalFormat,
            decimals = decimals,
            useThousands = useThousands
        ).serialize(udm)
    }

    /**
     * Serialize to CSV with BOM (for Excel UTF-8 compatibility)
     * BOM (Byte Order Mark) helps Excel recognize UTF-8 encoded CSV files
     */
    fun stringifyWithBOM(
        udm: UDM,
        dialect: CSVDialect = CSVDialect.DEFAULT,
        regionalFormat: RegionalFormat = RegionalFormat.NONE,
        decimals: Int = 2,
        useThousands: Boolean = true
    ): String {
        return CSVSerializer(
            dialect = dialect,
            includeHeaders = true,
            includeBOM = true,
            regionalFormat = regionalFormat,
            decimals = decimals,
            useThousands = useThousands
        ).serialize(udm)
    }

    fun stringifyWithBOM(
        value: RuntimeValue,
        dialect: CSVDialect = CSVDialect.DEFAULT,
        regionalFormat: RegionalFormat = RegionalFormat.NONE,
        decimals: Int = 2,
        useThousands: Boolean = true
    ): String {
        return CSVSerializer(
            dialect = dialect,
            includeHeaders = true,
            includeBOM = true,
            regionalFormat = regionalFormat,
            decimals = decimals,
            useThousands = useThousands
        ).serialize(value)
    }

    /**
     * Parse CSV string to UDM
     */
    fun parse(csv: String, hasHeaders: Boolean = true, dialect: CSVDialect = CSVDialect.DEFAULT): UDM {
        return CSV.parse(csv, hasHeaders, dialect)
    }
}

/**
 * B76: raised when a value that CSV cannot express reaches a cell.
 *
 * Mirrors `YAMLSerializeException`. Before B76 the serializer had no serialize-side error at
 * all: anything non-scalar fell through to `toString()` and was written into the file.
 */
class CSVSerializeException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)
