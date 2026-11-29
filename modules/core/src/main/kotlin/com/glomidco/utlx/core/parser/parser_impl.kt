package com.glomidco.utlx.core.parser

import mu.KotlinLogging
import com.glomidco.utlx.core.ast.*
import com.glomidco.utlx.core.lexer.Token
import com.glomidco.utlx.core.lexer.TokenType
import com.glomidco.utlx.core.format.ExactNumber

private val logger = KotlinLogging.logger {}

/**
 * Recursive descent parser for UTL-X
 *
 * Grammar (simplified):
 * program     -> header TRIPLE_DASH expression
 * header      -> PERCENT_DIRECTIVE version input output
 * expression  -> assignment
 * assignment  -> IDENTIFIER ASSIGN assignment | pipe
 * pipe        -> conditional (PIPE conditional)*
 * conditional -> logical_or (IF logical_or ELSE conditional)?
 * logical_or  -> logical_and (OR logical_and)*
 * logical_and -> equality (AND equality)*
 * equality    -> comparison ((EQ | NE) comparison)*
 * comparison  -> term ((LT | LE | GT | GE) term)*
 * term        -> factor ((PLUS | MINUS) factor)*
 * factor      -> unary ((STAR | SLASH | PERCENT) unary)*
 * unary       -> (NOT | MINUS) unary | postfix
 * postfix     -> primary (DOT IDENTIFIER | LBRACKET expression RBRACKET | LPAREN arguments RPAREN)*
 * primary     -> NUMBER | STRING | BOOLEAN | NULL | IDENTIFIER
 *              | LPAREN expression RPAREN
 *              | LBRACE properties RBRACE
 *              | LBRACKET elements RBRACKET
 */
class Parser(
    private val tokens: List<Token>,
    private val source: String = ""  // Optional source for error enhancement
) {
    private var current = 0
    private val errors = mutableListOf<ParseError>()
    private var currentSection = ScriptSection.HEADER  // Track which section we're parsing

    // Symbol table for declared inputs/outputs (built during header parsing)
    private val declaredInputs = mutableSetOf<String>()
    private val declaredOutputs = mutableSetOf<String>()

    /**
     * Parse the token stream into an AST
     */
    fun parse(): ParseResult {
        logger.debug { "Starting parse, ${tokens.size} tokens" }

        return try {
            val program = parseProgram()
            if (errors.isEmpty()) {
                logger.debug { "Parse completed successfully" }
                ParseResult.Success(program)
            } else {
                logger.warn { "Parse completed with ${errors.size} error(s)" }
                ParseResult.Failure(errors)
            }
        } catch (e: ParseException) {
            // B26: a ParseException is an expected user error — it is converted into a
            // ParseResult.Failure below and handled by the caller. Log at debug (without dumping
            // the stack trace to the default console); the trace stays available under --debug.
            logger.debug(e) { "Parse exception: ${e.message}" }

            // Enhance error message with contextual help
            val enhancedError = ParseErrorEnhancer.enhance(e, tokens, current)

            // If we already have errors (from error() calls), don't duplicate
            // Otherwise, add the exception as an error
            if (errors.isEmpty()) {
                ParseResult.Failure(listOf(ParseError(enhancedError.message ?: "Parse error", enhancedError.location, currentSection)))
            } else {
                ParseResult.Failure(errors)
            }
        }
    }
    
    private fun parseProgram(): Program {
        val startToken = peek()

        // PASS 1: Find the separator to establish boundaries
        val separatorIndex = findSeparatorIndex()

        if (separatorIndex == -1) {
            // No separator found - this is a header error
            currentSection = ScriptSection.SEPARATOR
            error("Expected '---' separator after header (not found in script)")
        }

        // PASS 2: Parse header section (tokens before separator)
        currentSection = ScriptSection.HEADER
        // Removed in 1.4.0: `val savedPosition = current`, added with the header/body split
        // (9e2dc4ae) so the parser could restore its position after reading the header. The
        // two-pass design made that unnecessary -- PASS 2 jumps straight to separatorIndex below
        // -- and nothing ever read it.
        val header = parseHeaderWithBoundary(separatorIndex)

        // Move to separator and consume it
        current = separatorIndex
        currentSection = ScriptSection.SEPARATOR
        if (!match(TokenType.TRIPLE_DASH)) {
            error("Internal error: separator not at expected position")
        }

        // PASS 3: Parse content section (tokens after separator)
        currentSection = ScriptSection.CONTENT

        // Parse body: can be multiple let bindings/function definitions followed by a final expression
        val allExpressions = mutableListOf<Expression>()

        // Collect all expressions (let bindings, function definitions, and final expression)
        while (!isAtEnd()) {
            val expr = parseExpression()
            allExpressions.add(expr)

            // B61: accept an explicit `;` or `,` between top-level expressions, as F02 already does
            // inside a block. Newlines work here by being whitespace the parser never sees, so this
            // loop had no separator handling at all and `let x = 1;` — the form F02's own document
            // gives as valid — died with "Expected expression" on the semicolon.
            //
            // Exactly one separator is consumed, not a run of them: `let a = 1;; let b = 2` stays an
            // error, because a doubled separator is a typo, not a style.
            match(TokenType.SEMICOLON) || match(TokenType.COMMA)
        }

        // Separate let bindings (including function definitions) from other expressions
        // This allows function definitions to appear after their use (hoisting)
        val letBindings = allExpressions.filterIsInstance<Expression.LetBinding>()
        val otherExpressions = allExpressions.filter { it !is Expression.LetBinding }

        // B74: the loop above runs to EOF with the separator optional, so a sequence of value
        // expressions was accepted and `Expression.Block` returned only the last. `1 2` answered
        // 2; `"a" "b"` answered "b"; and the form that actually bites, `5-3`, answered -3 — `5`
        // and the negative literal `-3` are two expressions, so the first was discarded. Nothing
        // in that is the hyphen rule: `x-y` is correctly one identifier, and `5 -3` gives the same
        // -3 with a space before the hyphen.
        //
        // A transformation body produces exactly one value — AGENTS.md, "One transformation, one
        // output — by design" — so more than one is a typo the parser should name.
        //
        // But this check CANNOT be unconditional. When a declared input or output is a Tier-2
        // schema format, the body is not a transformation at all: it is USDL, a schema document
        // whose top level is a run of `%namespace:`, `%version:`, `%types:` … directives. Those
        // are parsed by this same loop, so its permissiveness is load-bearing there. Gating on
        // Tier 2 is what makes the check safe; applying it to every body breaks every .utlx whose
        // output is xsd/jsch/avro/proto/tsch/osch.
        val tier2 = setOf(
            FormatType.XSD, FormatType.JSCH, FormatType.AVRO,
            FormatType.PROTO, FormatType.TSCH, FormatType.OSCH
        )
        val isUsdlBody = (header.inputs.map { it.second.type } + header.outputs.map { it.second.type })
            .any { it in tier2 }

        if (!isUsdlBody && otherExpressions.size > 1) {
            val second = otherExpressions[1]
            throw ParseException(
                "Unexpected second expression — a transformation body produces one value. " +
                "If you meant subtraction, write it spaced: `a - b`, not `a-b` " +
                "(a hyphen is an identifier character, so `a-b` is one name).",
                second.location
            )
        }

        // Reorder: let bindings first, then other expressions
        val expressions = letBindings + otherExpressions

        // The body is either all expressions wrapped in a Block, or a single expression
        val body = if (expressions.size == 1) {
            expressions[0]
        } else {
            Expression.Block(expressions, Location.from(startToken))
        }

        return Program(header, body, Location.from(startToken))
    }

    /**
     * Find the index of the TRIPLE_DASH separator token
     * Returns -1 if not found
     */
    private fun findSeparatorIndex(): Int {
        for (i in tokens.indices) {
            if (tokens[i].type == TokenType.TRIPLE_DASH) {
                return i
            }
        }
        return -1
    }

    /**
     * Parse header section with clear boundary at separator
     * Will not consume tokens beyond separatorIndex
     */
    private fun parseHeaderWithBoundary(separatorIndex: Int): Header {
        val startToken = peek()

        // Validate we don't go past separator
        fun checkBoundary() {
            if (current >= separatorIndex) {
                error("Header parsing went past separator - malformed header")
            }
        }

        // %utlx 1.0
        checkBoundary()
        if (!match(TokenType.PERCENT_DIRECTIVE)) {
            error("Expected UTL-X directive (e.g., %utlx 1.0)")
        }
        val version = previous().lexeme.substringAfter(' ').trim()

        // Parse inputs
        checkBoundary()
        if (!match(TokenType.INPUT)) {
            error("Expected 'input' declaration")
        }
        val inputs = parseInputsOrOutputsWithBoundary(isInput = true, separatorIndex)

        // Build symbol table for inputs
        inputs.forEach { (name, _) ->
            declaredInputs.add(name)
        }

        // Parse outputs
        checkBoundary()
        if (!match(TokenType.OUTPUT)) {
            error("Expected 'output' declaration")
        }
        val outputs = parseInputsOrOutputsWithBoundary(isInput = false, separatorIndex)

        // Build symbol table for outputs
        outputs.forEach { (name, _) ->
            declaredOutputs.add(name)
        }

        return Header(version, inputs, outputs, Location.from(startToken))
    }

    /**
     * Try to parse a hyphenated input reference in the BODY section (after ---)
     * Example: After seeing $my, check if "my-input" or "my-data" exists in declared inputs
     * If found, consume the additional tokens and return the full name
     * If not found, return null (leave tokens unconsumed)
     */
    private fun tryParseHyphenatedInputReference(baseName: String): String? {
        val savedPosition = current
        val nameParts = mutableListOf(baseName)

        // Try to consume hyphens and following tokens
        // Note: Lexer may tokenize "-2" as a negative NUMBER
        while (true) {
            val currentToken = peek()

            // Case 1: Negative NUMBER like "-2" in "$input2-2"
            if (currentToken.type == TokenType.NUMBER && currentToken.lexeme.startsWith("-")) {
                // Extract the numeric part (without -)
                val numLexeme = advance().lexeme
                nameParts.add(numLexeme.substring(1))

                val candidateName = nameParts.joinToString("-")
                if (declaredInputs.contains(candidateName)) {
                    return candidateName
                }
                // Continue trying longer names

            // Case 2: Regular MINUS token
            } else if (check(TokenType.MINUS)) {
                advance() // consume MINUS

                if (isAtEnd()) {
                    current = savedPosition
                    return null
                }

                val nextToken = peek()
                val nextLexeme = nextToken.lexeme

                nameParts.add(nextLexeme)
                val candidateName = nameParts.joinToString("-")

                // Check if this candidate exists in declared inputs
                if (declaredInputs.contains(candidateName)) {
                    advance()
                    return candidateName
                }

                // Not found yet, but might be a longer name, so continue
                // However, if the next token is something that can't be part of a name, stop
                if (nextToken.type in listOf(
                    TokenType.LPAREN, TokenType.RPAREN, TokenType.LBRACE, TokenType.RBRACE,
                    TokenType.LBRACKET, TokenType.RBRACKET, TokenType.COMMA, TokenType.SEMICOLON,
                    TokenType.DOT, TokenType.COLON
                )) {
                    current = savedPosition
                    return null
                }

                // Consume the next token and continue
                advance()
            } else {
                // No more hyphens
                break
            }
        }

        // Reached end of potential hyphenated name
        // Check if what we have matches a declared input
        val finalName = nameParts.joinToString("-")
        if (declaredInputs.contains(finalName)) {
            return finalName
        }

        // No match found, restore position
        current = savedPosition
        return null
    }

    /**
     * Parse a name in the HEADER section that may contain hyphens
     * Only called when parsing header (before ---), where we have clear boundaries
     * Examples: "my-input", "order-id", "customer-data", "input2-2"
     *
     * Simple approach: collect all tokens until we hit a format keyword, comma, or separator,
     * then concatenate their lexemes to form the name
     */
    private fun parseHeaderNameWithHyphens(separatorIndex: Int): String {
        val nameTokens = mutableListOf<String>()

        // Collect tokens until we hit a format keyword (not followed by hyphen), comma, or separator
        while (current < separatorIndex) {
            val currentToken = peek()

            // Check if this is a format keyword
            val isFormatKeyword = isFormat(currentToken) && (!isXlsx(currentToken) || !isFollowedByFormat())

            // If it's a format keyword, check if it's followed by a hyphen
            // If yes, it's part of the name (e.g., "input-auto-data")
            // If no, it's the actual format
            if (isFormatKeyword) {
                if (!isFollowedByHyphen(separatorIndex)) {
                    // This is the format, stop here
                    break
                }
                // Otherwise, it's part of the name, continue collecting
            }

            // Stop at delimiters
            if (currentToken.type == TokenType.COMMA || currentToken.type == TokenType.TRIPLE_DASH) {
                break
            }

            // Collect the token's lexeme
            nameTokens.add(advance().lexeme)
        }

        if (nameTokens.isEmpty()) {
            // error() records the ParseError and throws (its return type is Nothing), so the
            // `return ""` that used to follow was unreachable and was removed in 1.4.0. The same
            // applies to the placeholder values removed from the two when-branches below.
            error("Expected input/output name")
        }

        // Concatenate all lexemes to form the name
        val fullName = nameTokens.joinToString("")

        // Validate: no spaces in name
        if (fullName.contains(' ')) {
            error("Input/output names cannot contain spaces: '$fullName'")
        }

        return fullName
    }

    /**
     * Parse inputs/outputs with boundary checking
     */
    private fun parseInputsOrOutputsWithBoundary(isInput: Boolean, separatorIndex: Int): List<Pair<String, FormatSpec>> {
        val defaultName = if (isInput) "input" else "output"

        // Don't go past separator
        if (current >= separatorIndex) {
            return listOf(defaultName to FormatSpec(FormatType.JSON, null, emptyMap(), Location.from(peek())))
        }

        // Check if there's a colon (multiple named inputs/outputs)
        if (match(TokenType.COLON)) {
            val result = mutableListOf<Pair<String, FormatSpec>>()

            do {
                // Stop if we hit the separator
                if (current >= separatorIndex || check(TokenType.TRIPLE_DASH)) {
                    break
                }

                // Parse name - allows hyphens like "my-input", "order-id"
                // Also allows keywords (input, output) as names
                val name = parseHeaderNameWithHyphens(separatorIndex)

                val formatSpec = parseFormatSpec()
                result.add(name to formatSpec)

            } while (match(TokenType.COMMA) && current < separatorIndex)

            if (result.isEmpty()) {
                error("Expected at least one input/output declaration after colon")
            }

            return result
        } else {
            // Single input/output: optionally named
            // Syntax: "input [name] format" or just "input format"

            // Check if there's an optional name before the format
            val name = when {
                check(TokenType.IDENTIFIER) &&
                    (!isXlsx(peek()) || isFollowedByFormat() || isFollowedByHyphen(separatorIndex)) -> {
                    // Has a custom name: "input myname json" or "input my-name json"
                    parseHeaderNameWithHyphens(separatorIndex)
                }
                // Allow "input" keyword as a name for outputs, "output" keyword as a name for inputs
                // BUT only if followed by a format keyword (not starting a new declaration)
                check(TokenType.INPUT) && !isInput && isFollowedByFormat() -> {
                    // "output input json" - using "input" as output name
                    parseHeaderNameWithHyphens(separatorIndex)
                }
                check(TokenType.OUTPUT) && isInput && isFollowedByFormat() -> {
                    // "input output json" - using "output" as input name
                    parseHeaderNameWithHyphens(separatorIndex)
                }
                else -> {
                    // No name, use default: "input json" or "output json"
                    defaultName
                }
            }

            val formatSpec = parseFormatSpec()
            return listOf(name to formatSpec)
        }
    }

    /**
     * Check if current position is followed by a format keyword
     * Used to disambiguate "input output json" (output is name) from "output json" (output is keyword)
     */
    private fun isFollowedByFormat(): Boolean = tokens.getOrNull(current + 1)?.let(::isFormat) == true

    private fun isFollowedByHyphen(separatorIndex: Int): Boolean {
        if (current + 1 >= separatorIndex) return false
        val next = tokens[current + 1]
        return next.type == TokenType.MINUS || (next.type == TokenType.NUMBER && next.lexeme.startsWith("-"))
    }

    private fun isFormat(token: Token): Boolean =
        isXlsx(token) || token.type in listOf(
            TokenType.XML,
            TokenType.JSON,
            TokenType.CSV,
            TokenType.YAML,
            TokenType.AUTO,
            TokenType.XSD,
            TokenType.JSCH,
            TokenType.AVRO,
            TokenType.PROTO,
            TokenType.ODATA,
            TokenType.OSCH,
            TokenType.TSCH
        )
    // XLSX is contextual so scripts can continue using xlsx as an identifier.
    private fun isXlsx(token: Token): Boolean =
        token.type == TokenType.IDENTIFIER && token.lexeme.equals("xlsx", ignoreCase = true)

    private fun parseHeader(): Header {
        val startToken = peek()

        // %utlx 1.0
        if (!match(TokenType.PERCENT_DIRECTIVE)) {
            error("Expected UTL-X directive (e.g., %utlx 1.0)")
        }
        val version = previous().lexeme.substringAfter(' ').trim()

        // Parse inputs: either "input xml" or "input: input1 xml, input2 json"
        if (!match(TokenType.INPUT)) {
            error("Expected 'input' declaration")
        }
        val inputs = parseInputsOrOutputs(isInput = true)

        // Parse outputs: either "output json" or "output: summary json, details xml"
        if (!match(TokenType.OUTPUT)) {
            error("Expected 'output' declaration")
        }
        val outputs = parseInputsOrOutputs(isInput = false)

        return Header(version, inputs, outputs, Location.from(startToken))
    }

    /**
     * Parse input or output declarations.
     * Supports:
     * - Single: "xml" → [("input"/"output", FormatSpec)]
     * - Multiple with colon: ": input1 xml, input2 json" → [(name1, spec1), (name2, spec2)]
     */
    private fun parseInputsOrOutputs(isInput: Boolean): List<Pair<String, FormatSpec>> {
        val defaultName = if (isInput) "input" else "output"

        // Check if there's a colon (multiple named inputs/outputs)
        if (match(TokenType.COLON)) {
            val result = mutableListOf<Pair<String, FormatSpec>>()

            // Parse comma-separated list: input1 xml, input2 json, input3 csv
            do {
                // Stop if we hit the output/--- separator
                if (check(TokenType.TRIPLE_DASH) || isAtEnd()) {
                    break
                }

                // For "output" keyword, only stop if this is an input declaration
                // (allows "output" to be used as an input name)
                if (check(TokenType.OUTPUT) && isInput) {
                    break
                }

                // For "input" keyword, only stop if this is an output declaration
                // (allows "input" to be used as an output name)
                if (check(TokenType.INPUT) && !isInput) {
                    break
                }

                // Parse name - can be IDENTIFIER or keywords used as names (input, output)
                val name = when {
                    check(TokenType.IDENTIFIER) -> advance().lexeme
                    check(TokenType.INPUT) -> advance().lexeme
                    check(TokenType.OUTPUT) -> advance().lexeme
                    // Was: { error(...); "" } -- the trailing "" was an unreachable placeholder.
                    else -> error("Expected input/output name")
                }

                val formatSpec = parseFormatSpec()
                result.add(name to formatSpec)

                // Continue if comma-separated
            } while (match(TokenType.COMMA))

            if (result.isEmpty()) {
                error("Expected at least one input/output declaration after colon")
            }

            return result
        } else {
            // Single input/output: optionally named
            // Syntax: "input [name] format" or just "input format"

            // Check if there's an optional name before the format
            // Name can be IDENTIFIER or keywords (input, output) when used as names
            val name = when {
                check(TokenType.IDENTIFIER) && (!isXlsx(peek()) || isFollowedByFormat()) -> {
                    // Has a custom name: "input myname json"
                    advance().lexeme
                }
                // Allow "input" keyword as a name for outputs, "output" keyword as a name for inputs
                // BUT only if followed by a format keyword (not starting a new declaration)
                check(TokenType.INPUT) && !isInput && isFollowedByFormat() -> {
                    // "output input json" - using "input" as output name
                    advance().lexeme
                }
                check(TokenType.OUTPUT) && isInput && isFollowedByFormat() -> {
                    // "input output json" - using "output" as input name
                    advance().lexeme
                }
                else -> {
                    // No name, use default: "input json" or "output json"
                    defaultName
                }
            }

            val formatSpec = parseFormatSpec()
            return listOf(name to formatSpec)
        }
    }

    private fun parseFormatSpec(): FormatSpec {
        val startToken = peek()

        val formatType = when {
            match(TokenType.AUTO) -> FormatType.AUTO
            match(TokenType.XML) -> FormatType.XML
            match(TokenType.JSON) -> FormatType.JSON
            match(TokenType.CSV) -> FormatType.CSV
            isXlsx(peek()) -> {
                advance()
                FormatType.XLSX
            }
            match(TokenType.YAML) -> FormatType.YAML
            match(TokenType.XSD) -> FormatType.XSD
            match(TokenType.JSCH) -> FormatType.JSCH
            match(TokenType.AVRO) -> FormatType.AVRO
            match(TokenType.PROTO) -> FormatType.PROTO
            match(TokenType.ODATA) -> FormatType.ODATA
            match(TokenType.OSCH) -> FormatType.OSCH
            match(TokenType.TSCH) -> FormatType.TSCH
            // Was: { error(...); FormatType.AUTO } -- AUTO was an unreachable placeholder, not a
            // fallback: error() throws, so no format was ever defaulted here.
            else -> error(
                "Expected format type (auto, xml, json, csv, xlsx, yaml, odata, osch, tsch, xsd, jsch, avro, proto)"
            )
        }

        // Optional dialect: %usdl 1.0
        val dialect = if (match(TokenType.PERCENT)) {
            val dialectName = consume(TokenType.IDENTIFIER, "Expected dialect name after %").lexeme
            val versionToken = consume(TokenType.NUMBER, "Expected version number after dialect name")
            val version = versionToken.literal.toString()
            Dialect(dialectName, version)
        } else {
            null
        }

        // Optional format options: { key: value, ... }
        val options = if (check(TokenType.LBRACE)) {
            parseFormatOptions()
        } else {
            emptyMap()
        }

        return FormatSpec(formatType, dialect, options, Location.from(startToken))
    }
    
    private fun parseFormatOptions(): Map<String, Any> {
        consume(TokenType.LBRACE, "Expected '{'")
        
        val options = mutableMapOf<String, Any>()
        
        if (!check(TokenType.RBRACE)) {
            do {
                val key = consume(TokenType.IDENTIFIER, "Expected option name").lexeme
                consume(TokenType.COLON, "Expected ':'")
                
                val value = when {
                    match(TokenType.STRING) -> previous().literal as String
                    match(TokenType.NUMBER) -> previous().literal as Double
                    match(TokenType.BOOLEAN) -> previous().literal as Boolean
                    match(TokenType.LBRACKET) -> {
                        // Parse array of strings (for now, only string arrays)
                        val arrayItems = mutableListOf<String>()
                        if (!check(TokenType.RBRACKET)) {
                            do {
                                val item = consume(TokenType.STRING, "Expected string in array").literal as String
                                arrayItems.add(item)
                            } while (match(TokenType.COMMA))
                        }
                        consume(TokenType.RBRACKET, "Expected ']'")
                        arrayItems
                    }
                    else -> error("Expected option value")
                }
                
                // Was `value!!`: the assertion became redundant once the when above gained a
                // Nothing-typed else branch, which makes `value` non-null on every path here.
                options[key] = value
            } while (match(TokenType.COMMA))
        }
        
        consume(TokenType.RBRACE, "Expected '}'")
        return options
    }
    
    private fun parseExpression(): Expression {
        return parseLambdaOrExpression()
    }

    /**
     * Parse lambda expression or fall back to regular expression
     * Handles both single-parameter (x => body) and multi-parameter ((x, y) => body) lambdas
     */
    private fun parseLambdaOrExpression(): Expression {
        val checkpoint = current

        // Try to parse multi-parameter lambda: (param1, param2) => body
        if (check(TokenType.LPAREN)) {
            advance() // consume LPAREN
            val parameters = mutableListOf<Parameter>()

            if (!check(TokenType.RPAREN)) {
                do {
                    if (check(TokenType.IDENTIFIER)) {
                        val paramName = advance().lexeme

                        // Parse optional type annotation: paramName: Type
                        val paramType = if (match(TokenType.COLON)) {
                            parseTypeAnnotation()
                        } else {
                            null
                        }

                        parameters.add(Parameter(paramName, paramType, Location.from(previous())))
                    } else {
                        // Not a parameter list, backtrack
                        current = checkpoint
                        return parsePipe()
                    }
                // F30: a comma directly before the closer is a trailing separator, not a
                // missing element -- stop rather than demand another lambda.
                } while (match(TokenType.COMMA) && !check(TokenType.RPAREN))
            }

            if (match(TokenType.RPAREN) && match(TokenType.ARROW)) {
                // This is a multi-parameter lambda: (param1, param2) => body
                val body = parseLambdaOrExpression() // Allow nested lambdas
                return Expression.Lambda(parameters, body, null, Location.from(tokens[checkpoint]))
            } else {
                // Not a lambda, backtrack and parse as normal expression
                current = checkpoint
                return parsePipe()
            }
        }

        // Try to parse single-parameter lambda: param => body
        if (check(TokenType.IDENTIFIER)) {
            val paramName = advance().lexeme

            if (match(TokenType.ARROW)) {
                // This is a single-parameter lambda: param => body
                val parameter = Parameter(paramName, null, Location.from(tokens[checkpoint]))
                val body = parseLambdaOrExpression() // Allow nested lambdas
                return Expression.Lambda(listOf(parameter), body, null, Location.from(tokens[checkpoint]))
            } else {
                // Not a lambda, backtrack and parse as normal expression
                current = checkpoint
                return parsePipe()
            }
        }

        return parsePipe()
    }
    
    private fun parsePipe(): Expression {
        var expr = parseConditional()
        
        while (match(TokenType.PIPE)) {
            val operator = previous()
            val right = parseConditional()
            expr = Expression.Pipe(expr, right, Location.from(operator))
        }
        
        return expr
    }
    
    private fun parseConditional(): Expression {
        var expr = parseTernary()

        if (match(TokenType.IF)) {
            val ifToken = previous()
            val condition = parseTernary()

            val elseBranch = if (match(TokenType.ELSE)) {
                parseConditional()
            } else null

            expr = Expression.Conditional(condition, expr, elseBranch, Location.from(ifToken))
        }

        return expr
    }

    private fun parseTernary(): Expression {
        var expr = parseNullishCoalesce()

        // Ternary operator: condition ? thenExpr : elseExpr
        if (match(TokenType.QUESTION)) {
            val questionToken = previous()
            val thenExpr = parseNullishCoalesce()  // Parse at same level to avoid : ambiguity with object literals
            consume(TokenType.COLON, "Expected ':' after then-expression in ternary operator")
            val elseExpr = parseTernary()  // Right-associative: a ? b : c ? d : e = a ? b : (c ? d : e)
            expr = Expression.Ternary(expr, thenExpr, elseExpr, Location.from(questionToken))
        }

        return expr
    }

    private fun parseNullishCoalesce(): Expression {
        var expr = parseLogicalOr()

        while (match(TokenType.QUESTION_QUESTION)) {
            val operator = previous()
            val right = parseLogicalOr()
            expr = Expression.BinaryOp(expr, BinaryOperator.NULLISH_COALESCE, right, Location.from(operator))
        }

        return expr
    }
    
    private fun parseLogicalOr(): Expression {
        var expr = parseLogicalAnd()
        
        while (match(TokenType.OR)) {
            val operator = previous()
            val right = parseLogicalAnd()
            expr = Expression.BinaryOp(expr, BinaryOperator.OR, right, Location.from(operator))
        }
        
        return expr
    }
    
    private fun parseLogicalAnd(): Expression {
        var expr = parseEquality()
        
        while (match(TokenType.AND)) {
            val operator = previous()
            val right = parseEquality()
            expr = Expression.BinaryOp(expr, BinaryOperator.AND, right, Location.from(operator))
        }
        
        return expr
    }
    
    private fun parseEquality(): Expression {
        var expr = parseComparison()
        
        while (true) {
            val op = when {
                match(TokenType.EQ) -> BinaryOperator.EQUAL
                match(TokenType.NE) -> BinaryOperator.NOT_EQUAL
                else -> break
            }
            val operator = previous()
            val right = parseComparison()
            expr = Expression.BinaryOp(expr, op, right, Location.from(operator))
        }
        
        return expr
    }
    
    private fun parseComparison(): Expression {
        var expr = parseTerm()
        
        while (true) {
            val op = when {
                match(TokenType.LT) -> BinaryOperator.LESS_THAN
                match(TokenType.LE) -> BinaryOperator.LESS_EQUAL
                match(TokenType.GT) -> BinaryOperator.GREATER_THAN
                match(TokenType.GE) -> BinaryOperator.GREATER_EQUAL
                else -> break
            }
            val operator = previous()
            val right = parseTerm()
            expr = Expression.BinaryOp(expr, op, right, Location.from(operator))
        }
        
        return expr
    }
    
    private fun parseTerm(): Expression {
        var expr = parseFactor()
        
        while (true) {
            val op = when {
                match(TokenType.PLUS) -> BinaryOperator.PLUS
                match(TokenType.MINUS) -> BinaryOperator.MINUS
                else -> break
            }
            val operator = previous()
            val right = parseFactor()
            expr = Expression.BinaryOp(expr, op, right, Location.from(operator))
        }
        
        return expr
    }
    
    private fun parseFactor(): Expression {
        var expr = parseExponentiation()

        while (true) {
            val op = when {
                match(TokenType.STAR) -> BinaryOperator.MULTIPLY
                match(TokenType.SLASH) -> BinaryOperator.DIVIDE
                match(TokenType.PERCENT) -> BinaryOperator.MODULO
                else -> break
            }
            val operator = previous()
            val right = parseExponentiation()
            expr = Expression.BinaryOp(expr, op, right, Location.from(operator))
        }

        return expr
    }

    private fun parseExponentiation(): Expression {
        var expr = parseUnary()

        // Right-associative: 2^3^2 = 2^(3^2) = 512, not (2^3)^2 = 64
        if (match(TokenType.STAR_STAR)) {
            val operator = previous()
            val right = parseExponentiation()  // Right-recursive for right-associativity
            expr = Expression.BinaryOp(expr, BinaryOperator.EXPONENT, right, Location.from(operator))
        }

        return expr
    }
    
    private fun parseUnary(): Expression {
        return when {
            match(TokenType.NOT) -> {
                val operator = previous()
                val operand = parseUnary()
                Expression.UnaryOp(UnaryOperator.NOT, operand, Location.from(operator))
            }
            match(TokenType.MINUS) -> {
                val operator = previous()
                val operand = parseUnary()
                Expression.UnaryOp(UnaryOperator.MINUS, operand, Location.from(operator))
            }
            else -> parsePostfix()
        }
    }
    
    /**
     * B56: a property name may be a reserved word.
     *
     * The object-literal parser has always allowed this — `{ template: v, match: v, input: v }`
     * emits those keys — but the path steps did not, so a document could be *written* with an
     * `input` element and then not *read* back: `{ input: 1 }` worked while `$input.input` was
     * `Expected property name`. 23 words were affected, among them `input`, `output`, `map`,
     * `filter`, `json`, `xml` and `as` — ordinary element names in documents UTL-X does not
     * define, which is the whole point of a format-agnostic language.
     *
     * Accepting them here is unambiguous: after `.` or `?.` the grammar expects exactly one
     * thing, and the other continuations (`*`, `@`, `^`) are distinct tokens matched before this
     * is reached. It is also strictly additive — every program that parsed before parses the
     * same way; only previously-rejected ones become valid. JavaScript made the same change in
     * ES5.
     *
     * Scope is deliberately the same set the object literal accepts, [Token.isKeyword]. The
     * literals `true`, `false` and `null` are rejected in *both* positions, so they stay
     * rejected: there is no asymmetry to fix there, and widening to them would be a separate
     * decision.
     */
    private fun consumePropertyName(message: String): String =
        if (peek().isKeyword()) advance().lexeme
        else consume(TokenType.IDENTIFIER, message).lexeme

    private fun parsePostfix(): Expression {
        var expr = parsePrimary()

        while (true) {
            expr = when {
                match(TokenType.QUESTION_DOT) -> {
                    // Safe navigation: obj?.property
                    val property = consumePropertyName("Expected property name after '?.'")
                    Expression.SafeNavigation(expr, property, Location.from(previous()))
                }
                // B49: `..` lexes to its own token and has never had a parser branch, so a
                // recursive-descent path failed as a bare "Expected expression" — a missing
                // feature wearing the costume of a syntax error, at a column that explains
                // nothing. The token is kept and answered here instead: if we are going to say
                // no, say what to do instead.
                check(TokenType.DOTDOT) -> {
                    error(
                        "Recursive descent ('..') is not supported in UTL-X. " +
                        "To reach a value at a known depth, name the steps: " +
                        "\$input.order.lines.line.sku — a step over repeated elements already " +
                        "projects across them. To build nested data from flat records linked " +
                        "by a key (SAP IDoc segments, EDI, CSV exports), use nestBy()."
                    )
                }
                match(TokenType.DOT) -> {
                    val isAttribute = match(TokenType.AT)
                    val isMetadata = match(TokenType.CARET)
                    // Allow wildcard selector: .* or .@* or .^*
                    val property = if (match(TokenType.STAR)) {
                        "*"
                    } else {
                        consumePropertyName("Expected property name")
                    }
                    Expression.MemberAccess(expr, property, isAttribute, isMetadata, Location.from(previous()))
                }
                // F02: [ on same line = index access; [ on new line = stop (array literal)
                check(TokenType.LBRACKET) && !hasNewlineBefore() -> {
                    advance() // consume [
                    // B49: `items[*]` is the bracket spelling of `items.*`. Emit the same
                    // node so both forms share one evaluation path (and B48's projection).
                    if (match(TokenType.STAR)) {
                        consume(TokenType.RBRACKET, "Expected ']'")
                        Expression.MemberAccess(expr, "*", false, false, Location.from(previous()))
                    } else {
                        val index = parseExpression()
                        consume(TokenType.RBRACKET, "Expected ']'")
                        Expression.IndexAccess(expr, index, Location.from(previous()))
                    }
                }
                match(TokenType.LPAREN) -> {
                    val args = parseArguments()
                    consume(TokenType.RPAREN, "Expected ')'")
                    Expression.FunctionCall(expr, args, Location.from(previous()))
                }
                else -> break
            }
        }
        
        return expr
    }
    
    private fun parsePrimary(): Expression {
        val token = peek()
        
        return when {
            match(TokenType.NUMBER) -> {
                // B35: keep the exact value of the written form alongside the Double reading, so a
                // literal that Double cannot hold (an int64 above 2^53, a decimal such as 100.10)
                // can still be compared as written. ofOrNull returns null for exponent forms,
                // which stay on the Double path.
                val numberToken = previous()
                Expression.NumberLiteral(
                    numberToken.literal as Double,
                    Location.from(numberToken),
                    ExactNumber.ofOrNull(numberToken.lexeme)
                )
            }
            match(TokenType.STRING) -> {
                Expression.StringLiteral(previous().literal as String, Location.from(previous()))
            }
            match(TokenType.BOOLEAN) -> {
                Expression.BooleanLiteral(previous().literal as Boolean, Location.from(previous()))
            }
            match(TokenType.NULL) -> {
                Expression.NullLiteral(Location.from(previous()))
            }
            match(TokenType.IDENTIFIER) -> {
                val lexeme = previous().lexeme
                // Handle $identifier syntax (e.g., $input, $input1, etc.)
                // Strip the $ prefix to get the actual variable name
                val name = if (lexeme.startsWith('$')) {
                    val baseName = lexeme.substring(1)

                    // Check if this might be a hyphenated input name (e.g., $my-input, $input2-2)
                    // Look ahead for MINUS or negative NUMBER, and check if the full name exists
                    if (currentSection == ScriptSection.CONTENT) {
                        val nextToken = peek()
                        val mightBeHyphenated = check(TokenType.MINUS) ||
                            (nextToken.type == TokenType.NUMBER && nextToken.lexeme.startsWith("-"))

                        if (mightBeHyphenated) {
                            val fullName = tryParseHyphenatedInputReference(baseName)
                            fullName ?: baseName  // Use full name if found, otherwise just base
                        } else {
                            baseName
                        }
                    } else {
                        baseName
                    }
                } else {
                    lexeme
                }
                Expression.Identifier(name, Location.from(previous()))
            }
            // Allow certain keywords to be used as identifiers in expressions
            match(TokenType.INPUT, TokenType.OUTPUT, TokenType.MAP, TokenType.FILTER, TokenType.REDUCE) -> {
                Expression.Identifier(previous().lexeme, Location.from(previous()))
            }
            match(TokenType.LPAREN) -> {
                val expr = parseExpression()
                consume(TokenType.RPAREN, "Expected ')' after expression")
                expr
            }
            match(TokenType.LBRACE) -> {
                parseObjectLiteral()
            }
            match(TokenType.LBRACKET) -> {
                parseArrayLiteral()
            }
            match(TokenType.LET) -> {
                parseLetBinding()
            }
            match(TokenType.DEF, TokenType.FUNCTION) -> {
                parseFunctionDefinition()
            }
            match(TokenType.IF) -> {
                parsePrefixIfExpression()
            }
            match(TokenType.MATCH) -> {
                parseMatchExpression()
            }
            match(TokenType.TRY) -> {
                parseTryCatchExpression()
            }
            match(TokenType.AT) -> {
                // Handle @input or @variable
                val atToken = previous()
                val name = when {
                    check(TokenType.IDENTIFIER) -> {
                        advance().lexeme
                    }
                    check(TokenType.INPUT) -> {
                        advance().lexeme
                    }
                    check(TokenType.OUTPUT) -> {
                        advance().lexeme
                    }
                    else -> {
                        error("Expected variable name after '@'")
                    }
                }
                Expression.Identifier(name, Location.from(atToken))
            }
            else -> {
                throw ParseException("Expected expression", Location.from(token))
            }
        }
    }
    
    private fun parseObjectLiteral(): Expression {
        val startToken = previous() // LBRACE
        val properties = mutableListOf<Property>()
        val letBindings = mutableListOf<Expression.LetBinding>()

        logger.trace { "parseObjectLiteral: start, current=${peek().type}" }

        if (!check(TokenType.RBRACE)) {
            // First, parse all let bindings and function definitions (they come before properties)
            while (match(TokenType.LET) || match(TokenType.FUNCTION) || match(TokenType.DEF)) {
                val tokenType = previous().type
                logger.trace { "parseObjectLiteral: parsing ${tokenType}" }

                val letExpr = when (tokenType) {
                    TokenType.LET -> parseLetBinding()
                    TokenType.FUNCTION, TokenType.DEF -> parseFunctionDefinition()
                    else -> error("Unexpected token: $tokenType")
                }

                // Handle the result based on type:
                // - LetBinding: a scoped binding (let x = value)
                // - FunctionCall: a desugared let...in expression (let x = value in body)
                //   which is self-contained and should be returned as a block expression
                when (letExpr) {
                    is Expression.LetBinding -> letBindings.add(letExpr)
                    is Expression.FunctionCall -> {
                        // This is a "let x = value in body" expression, desugared to a lambda application.
                        // It's self-contained (body is already parsed), so return it as the block's content.
                        // Any prior let bindings scope over this expression.
                        consume(TokenType.RBRACE, "Expected '}' after let...in expression")
                        val allExpressions: List<Expression> = letBindings + letExpr
                        return Expression.Block(allExpressions, Location.from(startToken))
                    }
                    else -> error("Unexpected expression type from let/function: ${letExpr::class.simpleName}")
                }

                // F02: Accept newline, semicolon, or comma as separator after let/function in blocks
                if (!check(TokenType.RBRACE) &&
                    !check(TokenType.LET) &&
                    !check(TokenType.FUNCTION) &&
                    !check(TokenType.DEF)) {
                    // More content follows that's not another let/function
                    // Accept newline as implicit separator (F02), or explicit ; or ,
                    if (!hasNewlineBefore() && !match(TokenType.SEMICOLON) && !match(TokenType.COMMA)) {
                        error("Expected newline, ';' or ',' after let binding or function definition in block expression")
                    } else {
                        // Consume optional explicit separator even if newline already separated
                        match(TokenType.COMMA) || match(TokenType.SEMICOLON)
                    }
                } else {
                    // Optional separator between let bindings/functions or before closing brace
                    match(TokenType.COMMA) || match(TokenType.SEMICOLON)
                }
            }

            logger.trace { "parseObjectLiteral: parsed ${letBindings.size} let bindings, current=${peek().type}" }

            // Check if this is a block expression (let bindings + expression) or object literal
            // Block expression: { let x = ...; expression } or { expression }
            // Object literal: { let x = ...; prop: value } or { prop: value }

            // Special case: if no let bindings and first token is LBRACE, this is a block with single expression
            // Example: { { prop: value } } is a block containing an object literal
            if (letBindings.isEmpty() && check(TokenType.LBRACE)) {
                logger.trace { "parseObjectLiteral: detected block expression (no let bindings, starts with LBRACE)" }
                val finalExpression = parseExpression()
                consume(TokenType.RBRACE, "Expected '}' after block expression")
                return Expression.Block(listOf(finalExpression), Location.from(startToken))
            }

            if (letBindings.isNotEmpty() && !check(TokenType.RBRACE)) {
                // Lookahead to check if next token pattern is "identifier :"
                // If so, it's an object literal property. Otherwise, it's a block expression.
                val isObjectLiteral = when {
                    check(TokenType.AT) -> true  // @attr: value
                    check(TokenType.STRING) -> {
                        // Could be "prop": value (object) or just a string expression (block)
                        // Need to look ahead for colon
                        val checkpoint = current
                        advance() // consume string
                        val hasColon = check(TokenType.COLON)
                        current = checkpoint // backtrack
                        hasColon
                    }
                    check(TokenType.IDENTIFIER) -> {
                        // Could be prop: value (object) or identifier expression (block)
                        val checkpoint = current
                        advance() // consume identifier
                        val hasColon = check(TokenType.COLON)
                        current = checkpoint // backtrack
                        hasColon
                    }
                    else -> false  // Anything else (array, number, etc.) is a block expression
                }

                if (!isObjectLiteral) {
                    // This is a block expression: { let x = ...; expression }
                    logger.trace { "parseObjectLiteral: detected block expression, parsing final expression" }
                    val finalExpression = parseExpression()
                    consume(TokenType.RBRACE, "Expected '}' after block expression")

                    // Return a Block expression with let bindings + final expression
                    val allExpressions = letBindings + finalExpression
                    logger.debug { "parseObjectLiteral: created block with ${letBindings.size} let bindings + ${finalExpression::class.simpleName}" }
                    return Expression.Block(allExpressions, Location.from(startToken))
                }
            }

            // Then parse properties (if any)
            if (!check(TokenType.RBRACE)) {
                do {
                    // Check for spread syntax: ...expression
                    if (match(TokenType.SPREAD)) {
                        val spreadToken = previous()
                        val spreadExpr = parseExpression()
                        properties.add(Property(null, spreadExpr, Location.from(spreadToken), isAttribute = false, isSpread = true))
                        continue
                    }

                    // Check for attribute syntax (@key or "@key") or directive syntax (%key)
                    var isAttribute = match(TokenType.AT)
                    var key: String
                    // F29: only a plain, unprefixed identifier may use the `{ name }` shorthand.
                    // Keywords, quoted names, @attributes and %directives all keep requiring a
                    // colon -- see the shorthand branch below for why each is excluded.
                    var keyIsPlainIdentifier = false

                    if (match(TokenType.PERCENT)) {
                        // USDL directive: %namespace, %types, %kind, etc.
                        // A local `isDirective = true` was set here (and in the quoted-name branch
                        // below) by the USDL work in 2c9cd917. Nothing ever read it, so it was
                        // removed in 1.4.0; see the note in the quoted branch for what carries the
                        // information instead.
                        val directiveName = consume(TokenType.IDENTIFIER, "Expected directive name after %").lexeme
                        key = "%" + directiveName
                    } else if (check(TokenType.IDENTIFIER)) {
                        key = advance().lexeme
                        keyIsPlainIdentifier = true
                    } else if (check(TokenType.STRING)) {
                        // Handle quoted property names like "@id", "%namespace", or "name"
                        val token = advance()
                        // Use the literal value (which has escape sequences interpreted) instead of lexeme
                        key = (token.literal as? String) ?: token.lexeme.let { lex ->
                            // Fallback: manually remove quotes if literal is not available
                            if (lex.startsWith("\"") && lex.endsWith("\"")) {
                                lex.substring(1, lex.length - 1)
                            } else {
                                lex
                            }
                        }
                        // Check if it's an attribute (starts with @)
                        if (key.startsWith("@")) {
                            isAttribute = true
                            key = key.substring(1)  // Remove @ prefix
                        }
                        // Was: `if (key.startsWith("%")) { isDirective = true }`. The flag went
                        // unread, because a directive keeps its leading % in the key and consumers
                        // test for that directly -- DirectiveValidator, JSONSchemaParser, EDMXParser
                        // and AvroSchemaParser all filter on key.startsWith("%"). Nothing to strip
                        // or flag here, which is why the branch is now empty of logic.
                    } else if (peek().isKeyword()) {
                        // Allow keywords as property names in object literals
                        // e.g., { template: value, match: value, input: value }
                        key = advance().lexeme
                    } else if (match(TokenType.LBRACKET)) {
                        // Computed property name: [expr]: value
                        val computedKeyExpr = parseExpression()
                        consume(TokenType.RBRACKET, "Expected ']' after computed property name")
                        consume(TokenType.COLON, "Expected ':' after computed property name")
                        val value = parseExpression()
                        properties.add(Property(null, value, Location.from(previous()), isAttribute = false, isSpread = false, computedKey = computedKeyExpr))
                        continue
                    } else {
                        error("Expected property name or spread operator")
                    }

                    // F29: shorthand property. `{ name }` means `{ name: name }`, and is desugared
                    // here so everything downstream — interpreter, ASTCompiler, RuntimeOps — sees
                    // the node the explicit form already produces. No engine change is involved.
                    //
                    // It applies only to a plain identifier that is immediately followed by the end
                    // of the property position (',', '}' or a newline, matching F02's separators).
                    // Deliberate exclusions:
                    //   - keywords (B56 allows `{ input: v }` as a NAME): `{ input }` would mean
                    //     `input: input`, and bare `input` still resolves to the whole document, so
                    //     it would silently emit the entire input under the key "input".
                    //   - `@attr` and `%directive`: `@id: id` reads as coincidence, and a directive's
                    //     value is never a same-named variable.
                    //   - quoted names: `{ "name" }` has no implied variable to read.
                    // Anything else falls through and still requires its colon, which also keeps the
                    // existing error message for a genuine mistake like `{ name 5 }`.
                    val isShorthand = keyIsPlainIdentifier && !isAttribute && !check(TokenType.COLON) &&
                        (check(TokenType.COMMA) || check(TokenType.RBRACE) || hasNewlineBefore())

                    val value = if (isShorthand) {
                        Expression.Identifier(key, Location.from(previous()))
                    } else {
                        consume(TokenType.COLON, "Expected ':' after property name")
                        parseExpression()
                    }

                    properties.add(Property(key, value, Location.from(previous()), isAttribute))
                // F02: accept newline or comma between properties
                // F30: the newline arm already stops at the closer; the comma arm now does too, so a
                // trailing comma before '}' ends the object literal instead of demanding another entry.
                } while ((match(TokenType.COMMA) && !check(TokenType.RBRACE)) ||
                          (hasNewlineBefore() && !check(TokenType.RBRACE)))
            }
        }

        consume(TokenType.RBRACE, "Expected '}' after object properties")

        return Expression.ObjectLiteral(properties, letBindings, Location.from(startToken))
    }
    
    private fun parseArrayLiteral(): Expression {
        val startToken = previous() // LBRACKET
        val elements = mutableListOf<Expression>()

        if (!check(TokenType.RBRACKET)) {
            do {
                // Check for spread syntax: ...expression
                if (match(TokenType.SPREAD)) {
                    val spreadToken = previous()
                    val spreadExpr = parseExpression()
                    elements.add(Expression.SpreadElement(spreadExpr, Location.from(spreadToken)))
                } else {
                    elements.add(parseExpression())
                }
            // F30: a comma directly before the closer is a trailing separator, not a
            // missing element -- stop rather than demand another array.
            } while (match(TokenType.COMMA) && !check(TokenType.RBRACKET))
        }

        consume(TokenType.RBRACKET, "Expected ']' after array elements")

        return Expression.ArrayLiteral(elements, Location.from(startToken))
    }
    
    private fun parseLetBinding(): Expression {
        val startToken = previous() // LET
        val name = consume(TokenType.IDENTIFIER, "Expected variable name").lexeme

        // Parse optional type annotation: let x: Type = value
        val typeAnnotation = if (match(TokenType.COLON)) {
            parseTypeAnnotation()
        } else {
            null
        }

        consume(TokenType.ASSIGN, "Expected '=' after variable name")
        val value = parseExpression()

        // Check for "in" keyword for scoped let binding: let x = value in body
        if (match(TokenType.IN)) {
            // Parse the body expression
            val body = parseExpression()

            // Desugar to lambda application: ((x) => body)(value)
            val parameter = Parameter(name, typeAnnotation, Location.from(startToken))
            val lambda = Expression.Lambda(listOf(parameter), body, null, Location.from(startToken))
            return Expression.FunctionCall(lambda, listOf(value), Location.from(startToken))
        }

        return Expression.LetBinding(name, value, typeAnnotation, Location.from(startToken))
    }

    private fun parseFunctionDefinition(): Expression {
        val startToken = previous() // DEF or FUNCTION
        val nameToken = consume(TokenType.IDENTIFIER, "Expected function name")
        val name = nameToken.lexeme

        // Validate user-defined function naming: must start with uppercase letter (PascalCase)
        // This prevents collisions with stdlib functions (which all use lowercase/camelCase)
        if (name.isEmpty() || !name[0].isUpperCase()) {
            val suggestion = if (name.isNotEmpty()) {
                name.replaceFirstChar { it.uppercase() }
            } else {
                "MyFunction"
            }
            error(
                "User-defined functions must start with uppercase letter (PascalCase). " +
                "Got: '$name'. Try: '$suggestion'. " +
                "This prevents collisions with stdlib functions which use lowercase/camelCase."
            )
        }

        // Parse parameter list
        consume(TokenType.LPAREN, "Expected '(' after function name")
        val parameters = mutableListOf<Parameter>()

        if (!check(TokenType.RPAREN)) {
            do {
                val paramName = consume(TokenType.IDENTIFIER, "Expected parameter name").lexeme

                // Parse optional type annotation: paramName: Type
                val paramType = if (match(TokenType.COLON)) {
                    parseTypeAnnotation()
                } else {
                    null
                }

                parameters.add(Parameter(paramName, paramType, Location.from(previous())))
            // F30: a comma directly before the closer is a trailing separator, not a
            // missing element -- stop rather than demand another function.
            } while (match(TokenType.COMMA) && !check(TokenType.RPAREN))
        }

        consume(TokenType.RPAREN, "Expected ')' after parameters")

        // Parse optional return type annotation: function Foo(): ReturnType
        val returnType = if (match(TokenType.COLON)) {
            parseTypeAnnotation()
        } else {
            null
        }

        // Parse body - expect { expressions... }
        consume(TokenType.LBRACE, "Expected '{' before function body")

        // Parse multiple expressions in the function body
        val bodyExpressions = mutableListOf<Expression>()
        while (!check(TokenType.RBRACE) && !isAtEnd()) {
            bodyExpressions.add(parseExpression())
        }

        consume(TokenType.RBRACE, "Expected '}' after function body")

        // If multiple expressions, wrap in Block; otherwise use single expression
        val body = if (bodyExpressions.size == 1) {
            bodyExpressions[0]
        } else {
            Expression.Block(bodyExpressions, Location.from(startToken))
        }

        // Desugar to: let name = (parameters) => body
        val lambda = Expression.Lambda(parameters, body, returnType, Location.from(startToken))

        return Expression.LetBinding(name, lambda, returnType, Location.from(startToken))
    }

    private fun parsePrefixIfExpression(): Expression {
        val startToken = previous() // IF
        consume(TokenType.LPAREN, "Expected '(' after 'if'")
        val condition = parseExpression()
        consume(TokenType.RPAREN, "Expected ')' after condition")
        // Parse then branch - use parseTernary to allow all expressions except nested if/ternary
        val thenBranch = parseTernary()
        val elseBranch = if (match(TokenType.ELSE)) {
            parsePrefixIfOrTernary()
        } else {
            null
        }

        return Expression.Conditional(condition, thenBranch, elseBranch, Location.from(startToken))
    }

    private fun parsePrefixIfOrTernary(): Expression {
        return if (check(TokenType.IF)) {
            advance()
            parsePrefixIfExpression()
        } else {
            parseTernary()
        }
    }

    private fun parseMatchExpression(): Expression {
        val startToken = previous() // MATCH

        // Parse match value: match (expression) { ... } or match identifier { ... }
        val value = if (match(TokenType.LPAREN)) {
            // Parenthesized expression: match (expr) { ... }
            val expr = parseExpression()
            consume(TokenType.RPAREN, "Expected ')' after match value")
            expr
        } else if (check(TokenType.IDENTIFIER)) {
            // Simple identifier: match x { ... }
            val identifier = advance()
            Expression.Identifier(identifier.lexeme, Location.from(identifier))
        } else {
            throw ParseException("Expected '(' or identifier after 'match'", Location.from(previous()))
        }

        // Parse match cases: { pattern [if guard] => expression, ... }
        consume(TokenType.LBRACE, "Expected '{' before match cases")

        val cases = mutableListOf<MatchCase>()

        if (!check(TokenType.RBRACE)) {
            do {
                val caseStartToken = peek()

                // Parse pattern
                val pattern = parsePattern()

                // Parse optional guard: if expression
                val guard = if (match(TokenType.IF)) {
                    parseExpression()
                } else {
                    null
                }

                // Parse arrow: =>
                consume(TokenType.ARROW, "Expected '=>' after match pattern")

                // Parse result expression
                val expression = parseExpression()

                cases.add(MatchCase(pattern, guard, expression, Location.from(caseStartToken)))

            // F02: accept newline or comma between match cases
            // F30: the newline arm already stops at the closer; the comma arm now does too, so a
            // trailing comma before '}' ends the match cases instead of demanding another entry.
            } while ((match(TokenType.COMMA) && !check(TokenType.RBRACE)) ||
                      (hasNewlineBefore() && !check(TokenType.RBRACE)))
        }

        consume(TokenType.RBRACE, "Expected '}' after match cases")

        return Expression.Match(value, cases, Location.from(startToken))
    }

    private fun parsePattern(): Pattern {
        val token = peek()

        return when {
            match(TokenType.NUMBER) -> {
                val numberToken = previous()
                // B35: same treatment as an expression literal. Without it, `match` against an
                // int64 above 2^53 compared the Double reading of the arm, so the arm the author
                // wrote never matched and a neighbouring arm could match instead.
                val value: Any = ExactNumber.ofOrNull(numberToken.lexeme) ?: (numberToken.literal as Double)
                Pattern.Literal(value, Location.from(numberToken))
            }
            match(TokenType.STRING) -> {
                val value = previous().literal as String
                Pattern.Literal(value, Location.from(previous()))
            }
            match(TokenType.BOOLEAN) -> {
                val value = previous().literal as Boolean
                Pattern.Literal(value, Location.from(previous()))
            }
            match(TokenType.NULL) -> {
                Pattern.Literal(null, Location.from(previous()))
            }
            match(TokenType.IDENTIFIER) -> {
                val name = previous().lexeme
                // Check if it's a wildcard pattern
                if (name == "_") {
                    Pattern.Wildcard(Location.from(previous()))
                } else {
                    Pattern.Variable(name, Location.from(previous()))
                }
            }
            else -> {
                throw ParseException("Expected pattern (literal, identifier, or '_')", Location.from(token))
            }
        }
    }

    private fun parseTryCatchExpression(): Expression {
        val startToken = previous() // TRY

        // Parse try block: try { expression }
        consume(TokenType.LBRACE, "Expected '{' after 'try'")
        val tryBlock = parseExpression()
        consume(TokenType.RBRACE, "Expected '}' after try block")

        // Parse catch: catch (errorVar) { expression } or catch { expression }
        consume(TokenType.CATCH, "Expected 'catch' after try block")

        // Optional error variable: catch (e) or just catch
        var errorVariable: String? = null
        if (match(TokenType.LPAREN)) {
            errorVariable = consume(TokenType.IDENTIFIER, "Expected error variable name").lexeme
            consume(TokenType.RPAREN, "Expected ')' after error variable")
        }

        // Parse catch block
        consume(TokenType.LBRACE, "Expected '{' before catch block")
        val catchBlock = parseExpression()
        consume(TokenType.RBRACE, "Expected '}' after catch block")

        return Expression.TryCatch(tryBlock, errorVariable, catchBlock, Location.from(startToken))
    }

    /**
     * Parse type annotation
     *
     * Grammar:
     *   type ::= union-type
     *   union-type ::= nullable-type ('|' nullable-type)*
     *   nullable-type ::= primary-type '?'?
     *   primary-type ::= 'String' | 'Number' | 'Boolean' | 'Null' | 'Date' | 'Any'
     *                 | 'Array' '<' type '>'
     */
    private fun parseTypeAnnotation(): Type {
        return parseUnionType()
    }

    private fun parseUnionType(): Type {
        var left = parseNullableType()

        while (match(TokenType.PIPE)) {
            val right = parseNullableType()
            // Flatten unions: Type.Union(List(left, right))
            val types = mutableListOf<Type>()
            if (left is Type.Union) {
                types.addAll(left.types)
            } else {
                types.add(left)
            }
            if (right is Type.Union) {
                types.addAll(right.types)
            } else {
                types.add(right)
            }
            left = Type.Union(types)
        }

        return left
    }

    private fun parseNullableType(): Type {
        val baseType = parsePrimaryType()

        return if (match(TokenType.QUESTION)) {
            Type.Nullable(baseType)
        } else {
            baseType
        }
    }

    private fun parsePrimaryType(): Type {
        if (!check(TokenType.IDENTIFIER)) {
            throw ParseException("Expected type name", Location.from(peek()))
        }

        val typeName = advance().lexeme

        return when (typeName) {
            "String" -> Type.String
            "Number" -> Type.Number
            "Boolean" -> Type.Boolean
            "Null" -> Type.Null
            "Date" -> Type.Date
            "Any" -> Type.Any
            "Array" -> {
                // Array<ElementType>
                consume(TokenType.LT, "Expected '<' after 'Array'")
                val elementType = parseTypeAnnotation()
                consume(TokenType.GT, "Expected '>' after array element type")
                Type.Array(elementType)
            }
            else -> throw ParseException("Unknown type: $typeName", Location.from(previous()))
        }
    }

    private fun parseArguments(): List<Expression> {
        val args = mutableListOf<Expression>()
        
        if (!check(TokenType.RPAREN)) {
            do {
                args.add(parseArgument())
            // F30: a comma directly before the closer is a trailing separator, not a
            // missing element -- stop rather than demand another call.
            } while (match(TokenType.COMMA) && !check(TokenType.RPAREN))
        }
        
        return args
    }
    
    private fun parseArgument(): Expression {
        // Check for multi-parameter lambda: (param1, param2) -> body
        if (check(TokenType.LPAREN)) {
            val checkpoint = current
            advance() // consume '('
            
            // Try to parse parameter list
            val parameters = mutableListOf<Parameter>()
            if (!check(TokenType.RPAREN)) {
                do {
                    if (check(TokenType.IDENTIFIER)) {
                        val paramName = advance().lexeme

                        // Parse optional type annotation: paramName: Type
                        val paramType = if (match(TokenType.COLON)) {
                            parseTypeAnnotation()
                        } else {
                            null
                        }

                        parameters.add(Parameter(paramName, paramType, Location.from(previous())))
                    } else {
                        // Not a parameter list, backtrack
                        current = checkpoint
                        return parseExpression()
                    }
                // F30: a comma directly before the closer is a trailing separator, not a
                // missing element -- stop rather than demand another lambda.
                } while (match(TokenType.COMMA) && !check(TokenType.RPAREN))
            }
            
            if (match(TokenType.RPAREN) && match(TokenType.ARROW)) {
                // This is a multi-parameter lambda: (param1, param2) -> body
                val body = parseExpression()
                return Expression.Lambda(parameters, body, null, Location.from(tokens[checkpoint]))
            } else {
                // Not a lambda, backtrack and parse as normal expression
                current = checkpoint
                return parseExpression()
            }
        }
        
        // Check if this could be a single-parameter lambda: param -> body
        if (check(TokenType.IDENTIFIER)) {
            val checkpoint = current
            val paramName = advance().lexeme
            
            if (match(TokenType.ARROW)) {
                // This is a single-parameter lambda: param -> body
                val parameter = Parameter(paramName, null, Location.from(tokens[checkpoint]))
                val body = parseExpression()
                return Expression.Lambda(listOf(parameter), body, null, Location.from(tokens[checkpoint]))
            } else {
                // Not a lambda, backtrack and parse as normal expression
                current = checkpoint
                return parseExpression()
            }
        }
        
        return parseExpression()
    }
    
    // Utility functions
    
    private fun match(vararg types: TokenType): Boolean {
        for (type in types) {
            if (check(type)) {
                advance()
                return true
            }
        }
        return false
    }
    
    private fun check(type: TokenType): Boolean {
        if (isAtEnd()) return false
        return peek().type == type
    }
    
    private fun advance(): Token {
        if (!isAtEnd()) current++
        return previous()
    }
    
    private fun isAtEnd(): Boolean {
        return peek().type == TokenType.EOF
    }
    
    private fun peek(): Token {
        return tokens[current]
    }
    
    private fun previous(): Token {
        return tokens[current - 1]
    }

    /**
     * F02: Check if the current token is on a different line than the previous token.
     * Used for newline-sensitive parsing — newlines act as implicit separators.
     */
    private fun hasNewlineBefore(): Boolean {
        if (current == 0) return false
        return peek().line > previous().line
    }
    
    private fun consume(type: TokenType, message: String): Token {
        if (check(type)) return advance()
        throw ParseException(message, Location.from(peek()))
    }
    
    private fun error(message: String): Nothing {
        errors.add(ParseError(message, Location.from(peek()), currentSection))
        throw ParseException(message, Location.from(peek()))
    }
}

/**
 * Parse results
 */
sealed class ParseResult {
    data class Success(val program: Program) : ParseResult()
    data class Failure(val errors: List<ParseError>) : ParseResult()
}

/**
 * Section of the UTL-X script
 */
enum class ScriptSection {
    HEADER,      // Lines before ---
    SEPARATOR,   // The --- line itself
    CONTENT;     // Lines after ---

    fun displayName(): String = when (this) {
        HEADER -> "Header"
        SEPARATOR -> "Separator"
        CONTENT -> "Transformation"
    }
}

/**
 * Parse error with location and section context
 */
data class ParseError(
    val message: String,
    val location: Location,
    val section: ScriptSection = ScriptSection.CONTENT  // Default for backward compatibility
)

/**
 * Exception thrown during parsing
 */
class ParseException(message: String, val location: Location) : Exception(message)
