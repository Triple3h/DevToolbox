package com.tripleh.devtoolbox.tools.jasypt

/**
 * Pure text processors for Spring Boot `.yml`/`.yaml`/`.properties` config files:
 * - Batch decrypt all `ENC(...)` (or custom prefix/suffix) tokens while preserving structure/comments.
 * - Batch encrypt unencrypted scalar leaf values while preserving keys, indentation, quotes, and comments.
 * - Detect `jasypt.encryptor.*` properties from YAML or `.properties` content.
 */
object JasyptConfigFileProcessor {

    data class BatchResult(
        val text: String,
        val processedCount: Int,
        val skippedCount: Int,
        val errors: List<String>,
    )

    data class DetectedConfig(
        val config: JasyptConfig,
        val password: String?,
        val skippedPlaceholderPassword: Boolean,
        val foundKeys: Set<String>,
        val hasExplicitAlgorithm: Boolean = false,
        val hasExplicitIvGenerator: Boolean = false,
        val hasExplicitSaltGenerator: Boolean = false,
        val hasExplicitOutputType: Boolean = false,
        val hasExplicitIterations: Boolean = false,
        val hasExplicitPrefix: Boolean = false,
        val hasExplicitSuffix: Boolean = false,
    )

    enum class Format { YAML, PROPERTIES, AUTO }

    /**
     * Replaces every `<prefix>...<suffix>` occurrence inside [text] with its decrypted plaintext.
     * Leaves surrounding quotes, comments, keys, and line endings intact.
     */
    fun decryptAll(
        text: String,
        password: String,
        config: JasyptConfig = JasyptConfig(),
    ): BatchResult {
        if (text.isEmpty()) return BatchResult(text, 0, 0, emptyList())
        val prefix = config.prefix
        val suffix = config.suffix
        if (prefix.isEmpty() || suffix.isEmpty()) {
            return BatchResult(text, 0, 0, listOf("Prefix and suffix must not be empty."))
        }
        val encryptor = JasyptCrypto.createEncryptor(password, config)
        val regex = Regex("${Regex.escape(prefix)}([^\\r\\n]*?)${Regex.escape(suffix)}")
        var processed = 0
        var skipped = 0
        val errors = mutableListOf<String>()

        val result = regex.replace(text) { match ->
            val cipher = match.groupValues[1]
            if (cipher.isBlank()) {
                skipped++
                return@replace match.value
            }
            try {
                val plain = JasyptCrypto.runCrypto { encryptor.decrypt(cipher) }
                processed++
                plain
            } catch (e: JasyptCryptoException) {
                errors += "Failed to decrypt '${cipher.take(18)}...': ${e.message}"
                match.value
            }
        }
        return BatchResult(result, processed, skipped, errors)
    }

    /**
     * Encrypts unencrypted scalar values in YAML or `.properties` content.
     * Skips blank lines, comments, already-wrapped values, YAML block scalars (`|`, `>`),
     * YAML section headers (`key:`), and Spring placeholder-only values (`${...}`).
     */
    fun encryptConfigValues(
        text: String,
        password: String,
        config: JasyptConfig = JasyptConfig(),
        format: Format = Format.AUTO,
    ): BatchResult {
        if (text.isEmpty()) return BatchResult(text, 0, 0, emptyList())
        val resolvedFormat = when (format) {
            Format.AUTO -> detectFormat(text)
            else -> format
        }
        val encryptor = JasyptCrypto.createEncryptor(password, config)
        val lineEnding = if (text.contains("\r\n")) "\r\n" else "\n"
        val lines = text.split(Regex("\\r?\\n"))

        var processed = 0
        var skipped = 0
        val errors = mutableListOf<String>()
        var inYamlBlockScalarIndent: Int? = null

        val outLines = lines.mapIndexed { index, line ->
            if (resolvedFormat == Format.YAML) {
                val trimmed = line.trimStart()
                val indent = line.length - trimmed.length
                if (inYamlBlockScalarIndent != null) {
                    if (trimmed.isEmpty() || indent > inYamlBlockScalarIndent!!) {
                        return@mapIndexed line
                    } else {
                        inYamlBlockScalarIndent = null
                    }
                }
                val updated = encryptYamlLine(line, indent, encryptor, config, onBlockScalar = {
                    inYamlBlockScalarIndent = indent
                })
                when (updated.status) {
                    LineStatus.ENCRYPTED -> processed++
                    LineStatus.SKIPPED_WRAPPED -> skipped++
                    LineStatus.UNCHANGED -> Unit
                    LineStatus.ERROR -> errors += "Line ${index + 1}: ${updated.error}"
                }
                updated.line
            } else {
                val updated = encryptPropertiesLine(line, encryptor, config)
                when (updated.status) {
                    LineStatus.ENCRYPTED -> processed++
                    LineStatus.SKIPPED_WRAPPED -> skipped++
                    LineStatus.UNCHANGED -> Unit
                    LineStatus.ERROR -> errors += "Line ${index + 1}: ${updated.error}"
                }
                updated.line
            }
        }

        return BatchResult(outLines.joinToString(lineEnding), processed, skipped, errors)
    }

    enum class SingleLineOutcome { ENCRYPTED, ALREADY_WRAPPED, NOT_APPLICABLE, ERROR }
    data class SingleLineResult(val line: String, val outcome: SingleLineOutcome, val error: String? = null)

    /**
     * Encrypts the value portion of a single config line (YAML or `.properties`) and reports
     * the exact outcome (encrypted, already wrapped, not applicable, or crypto error).
     */
    fun encryptSingleLine(
        line: String,
        password: String,
        config: JasyptConfig = JasyptConfig(),
        format: Format = Format.AUTO,
    ): SingleLineResult {
        val resolved = if (format == Format.AUTO) detectFormat(line) else format
        val encryptor = JasyptCrypto.createEncryptor(password, config)
        val result = when (resolved) {
            Format.YAML -> encryptYamlLine(line, line.length - line.trimStart().length, encryptor, config) {}
            Format.PROPERTIES -> encryptPropertiesLine(line, encryptor, config)
            Format.AUTO -> encryptPropertiesLine(line, encryptor, config)
        }
        val outcome = when (result.status) {
            LineStatus.ENCRYPTED -> SingleLineOutcome.ENCRYPTED
            LineStatus.SKIPPED_WRAPPED -> SingleLineOutcome.ALREADY_WRAPPED
            LineStatus.UNCHANGED -> SingleLineOutcome.NOT_APPLICABLE
            LineStatus.ERROR -> SingleLineOutcome.ERROR
        }
        return SingleLineResult(result.line, outcome, result.error)
    }

    /**
     * Encrypts the value portion of a single config line (YAML or `.properties`) if present;
     * returns `null` when unchanged, already wrapped, or failed.
     */
    fun encryptSingleLineOrValue(
        line: String,
        password: String,
        config: JasyptConfig = JasyptConfig(),
        format: Format = Format.AUTO,
    ): String? {
        val result = encryptSingleLine(line, password, config, format)
        return if (result.outcome == SingleLineOutcome.ENCRYPTED) result.line else null
    }

    /**
     * Detects `jasypt.encryptor.*` configuration keys from YAML or `.properties` text.
     * Returns `null` if no `jasypt.encryptor.*` key was found.
     */
    fun detectConfig(text: String, format: Format = Format.AUTO): DetectedConfig? {
        val entries = when (if (format == Format.AUTO) detectFormat(text) else format) {
            Format.PROPERTIES -> parsePropertiesEntries(text)
            Format.YAML, Format.AUTO -> parseYamlJasyptEntries(text)
        }
        val normalized = entries.mapKeys { normalizeKey(it.key) }
        val prefixKey = "jasypt.encryptor."
        val relevant = normalized.filterKeys { it.startsWith(prefixKey) }
        if (relevant.isEmpty()) return null

        val foundKeys = relevant.keys.toSet()
        val rawPassword = relevant["jasypt.encryptor.password"]?.let(::stripQuotes)?.trim()
        val isPlaceholder = rawPassword != null && isSpringPlaceholder(rawPassword)
        val password = rawPassword?.takeIf { it.isNotEmpty() && !isPlaceholder }

        val explicitAlgorithm = relevant["jasypt.encryptor.algorithm"]?.let(::stripQuotes)?.trim()
            ?.takeIf { it.isNotEmpty() }
        val explicitIvGen = relevant["jasypt.encryptor.ivgeneratorclassname"]?.let(::stripQuotes)?.trim()
            ?.takeIf { it.isNotEmpty() }
        val explicitSaltGen = relevant["jasypt.encryptor.saltgeneratorclassname"]?.let(::stripQuotes)?.trim()
            ?.takeIf { it.isNotEmpty() }
        val explicitOutputType = relevant["jasypt.encryptor.stringoutputtype"]?.let(::stripQuotes)?.trim()
            ?.takeIf { it.isNotEmpty() }
        val explicitIterations = relevant["jasypt.encryptor.keyobtentioniterations"]?.let(::stripQuotes)?.trim()
            ?.toIntOrNull()?.takeIf { it > 0 }
        val explicitPrefix = relevant["jasypt.encryptor.property.prefix"]?.let(::stripQuotes)
            ?.takeIf { it.isNotEmpty() }
        val explicitSuffix = relevant["jasypt.encryptor.property.suffix"]?.let(::stripQuotes)
            ?.takeIf { it.isNotEmpty() }

        val algorithm = explicitAlgorithm ?: JasyptConfig.DEFAULT_ALGORITHM
        val ivGen = explicitIvGen ?: JasyptConfig.suggestedIvGeneratorFor(algorithm)
        val saltGen = explicitSaltGen ?: JasyptConfig.DEFAULT_SALT_GENERATOR
        val outputType = explicitOutputType ?: JasyptConfig.DEFAULT_OUTPUT_TYPE
        val iterations = explicitIterations ?: JasyptConfig.DEFAULT_ITERATIONS
        val propPrefix = explicitPrefix ?: JasyptConfig.DEFAULT_PREFIX
        val propSuffix = explicitSuffix ?: JasyptConfig.DEFAULT_SUFFIX

        return DetectedConfig(
            config = JasyptConfig(
                algorithm = algorithm,
                ivGeneratorClassName = ivGen,
                saltGeneratorClassName = saltGen,
                stringOutputType = outputType,
                keyObtentionIterations = iterations,
                prefix = propPrefix,
                suffix = propSuffix,
            ),
            password = password,
            skippedPlaceholderPassword = isPlaceholder,
            foundKeys = foundKeys,
            hasExplicitAlgorithm = explicitAlgorithm != null,
            hasExplicitIvGenerator = explicitIvGen != null,
            hasExplicitSaltGenerator = explicitSaltGen != null,
            hasExplicitOutputType = explicitOutputType != null,
            hasExplicitIterations = explicitIterations != null,
            hasExplicitPrefix = explicitPrefix != null,
            hasExplicitSuffix = explicitSuffix != null,
        )
    }

    fun detectFormat(text: String): Format {
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) continue
            if (line.startsWith("---")) return Format.YAML
            val eqIdx = line.indexOf('=')
            val colonIdx = findYamlColonIndex(line)
            if (eqIdx > 0 && (colonIdx < 0 || eqIdx < colonIdx)) return Format.PROPERTIES
            if (colonIdx > 0) return Format.YAML
        }
        return Format.PROPERTIES
    }

    private enum class LineStatus { ENCRYPTED, SKIPPED_WRAPPED, UNCHANGED, ERROR }
    private data class LineUpdate(val line: String, val status: LineStatus, val error: String? = null)

    private fun encryptPropertiesLine(
        line: String,
        encryptor: org.jasypt.encryption.pbe.StandardPBEStringEncryptor,
        config: JasyptConfig,
    ): LineUpdate {
        val trimmed = line.trimStart()
        if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) {
            return LineUpdate(line, LineStatus.UNCHANGED)
        }
        val sepIndex = findPropertiesSeparator(line)
        if (sepIndex < 0) return LineUpdate(line, LineStatus.UNCHANGED)

        val head = line.substring(0, sepIndex + 1)
        val afterSep = line.substring(sepIndex + 1)
        val leadingWs = afterSep.takeWhile { it == ' ' || it == '\t' }
        val rest = afterSep.substring(leadingWs.length)
        val trailingWs = rest.takeLastWhile { it == ' ' || it == '\t' }
        val rawValue = rest.substring(0, rest.length - trailingWs.length)

        if (rawValue.isEmpty()) return LineUpdate(line, LineStatus.UNCHANGED)
        val (quote, unquoted) = extractQuotes(rawValue)
        if (unquoted.isEmpty() || isSpringPlaceholder(unquoted)) return LineUpdate(line, LineStatus.UNCHANGED)
        if (JasyptCrypto.isWrapped(unquoted, config)) return LineUpdate(line, LineStatus.SKIPPED_WRAPPED)

        return try {
            val wrapped = JasyptCrypto.wrap(JasyptCrypto.runCrypto { encryptor.encrypt(unquoted) }, config)
            val formatted = if (quote != null) "$quote$wrapped$quote" else wrapped
            LineUpdate("$head$leadingWs$formatted$trailingWs", LineStatus.ENCRYPTED)
        } catch (e: JasyptCryptoException) {
            LineUpdate(line, LineStatus.ERROR, e.message)
        }
    }

    private fun encryptYamlLine(
        line: String,
        indent: Int,
        encryptor: org.jasypt.encryption.pbe.StandardPBEStringEncryptor,
        config: JasyptConfig,
        onBlockScalar: () -> Unit,
    ): LineUpdate {
        val trimmed = line.trimStart()
        if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("---") || trimmed.startsWith("...")) {
            return LineUpdate(line, LineStatus.UNCHANGED)
        }
        if (trimmed.startsWith("- ") && findYamlColonIndex(trimmed.substring(2)) < 0) {
            return LineUpdate(line, LineStatus.UNCHANGED)
        }
        val colonIndex = findYamlColonIndex(line)
        if (colonIndex < 0) return LineUpdate(line, LineStatus.UNCHANGED)

        val head = line.substring(0, colonIndex + 1)
        val afterColon = line.substring(colonIndex + 1)
        val leadingWs = afterColon.takeWhile { it == ' ' || it == '\t' }
        val rest = afterColon.substring(leadingWs.length)

        val (valueAndTrailing, comment) = splitYamlComment(rest)
        val trailingWs = valueAndTrailing.takeLastWhile { it == ' ' || it == '\t' }
        val rawValue = valueAndTrailing.substring(0, valueAndTrailing.length - trailingWs.length)

        if (rawValue.isEmpty()) return LineUpdate(line, LineStatus.UNCHANGED)
        if (rawValue == "|" || rawValue == "|-" || rawValue == "|+" ||
            rawValue == ">" || rawValue == ">-" || rawValue == ">+"
        ) {
            onBlockScalar()
            return LineUpdate(line, LineStatus.UNCHANGED)
        }
        if (rawValue.startsWith("[") || rawValue.startsWith("{") ||
            rawValue.startsWith("*") || rawValue.startsWith("&")
        ) {
            return LineUpdate(line, LineStatus.UNCHANGED)
        }
        val (quote, unquoted) = extractQuotes(rawValue)
        if (unquoted.isEmpty() || isSpringPlaceholder(unquoted)) return LineUpdate(line, LineStatus.UNCHANGED)
        if (JasyptCrypto.isWrapped(unquoted, config)) return LineUpdate(line, LineStatus.SKIPPED_WRAPPED)

        return try {
            val wrapped = JasyptCrypto.wrap(JasyptCrypto.runCrypto { encryptor.encrypt(unquoted) }, config)
            // Quote wrapped ENC(...) only when already quoted or if caller had quotes.
            val formatted = if (quote != null) "$quote$wrapped$quote" else wrapped
            LineUpdate("$head$leadingWs$formatted$trailingWs$comment", LineStatus.ENCRYPTED)
        } catch (e: JasyptCryptoException) {
            LineUpdate(line, LineStatus.ERROR, e.message)
        }
    }

    private fun parsePropertiesEntries(text: String): Map<String, String> {
        val map = linkedMapOf<String, String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) continue
            val sep = findPropertiesSeparator(line)
            if (sep <= 0) continue
            val key = line.substring(0, sep).trim()
            val value = line.substring(sep + 1).trim()
            map[key] = value
        }
        return map
    }

    private fun parseYamlJasyptEntries(text: String): Map<String, String> {
        val map = linkedMapOf<String, String>()
        val stack = ArrayDeque<Pair<Int, String>>()
        for (raw in text.lineSequence()) {
            val trimmed = raw.trimStart()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            if (trimmed.startsWith("---")) {
                stack.clear()
                continue
            }
            if (trimmed.startsWith("- ")) continue
            val colonIdx = findYamlColonIndex(raw)
            if (colonIdx < 0) continue
            val indent = raw.length - trimmed.length
            val key = raw.substring(indent, colonIdx).trim()
            val rawValue = splitYamlComment(raw.substring(colonIdx + 1)).first.trim()

            while (stack.isNotEmpty() && stack.last().first >= indent) {
                stack.removeLast()
            }
            if (rawValue.isEmpty()) {
                stack.addLast(indent to key)
            } else {
                val fullKey = (stack.map { it.second } + key).joinToString(".")
                map[fullKey] = rawValue
            }
        }
        return map
    }

    private fun normalizeKey(key: String): String =
        key.lowercase().replace("-", "").replace("_", "")

    private fun findPropertiesSeparator(line: String): Int {
        var escaped = false
        for (i in line.indices) {
            val c = line[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\') {
                escaped = true
                continue
            }
            if (c == '=' || c == ':') return i
        }
        return -1
    }

    /**
     * Finds the key/value `:` separator in a YAML line, ignoring colons inside quotes and
     * requiring whitespace or EOL immediately after `:`.
     */
    private fun findYamlColonIndex(line: String): Int {
        var inSingle = false
        var inDouble = false
        for (i in line.indices) {
            val c = line[i]
            when {
                c == '\'' && !inDouble -> inSingle = !inSingle
                c == '"' && !inSingle && (i == 0 || line[i - 1] != '\\') -> inDouble = !inDouble
                c == '#' && !inSingle && !inDouble -> return -1
                c == ':' && !inSingle && !inDouble -> {
                    val next = line.getOrNull(i + 1)
                    if (next == null || next == ' ' || next == '\t') return i
                }
            }
        }
        return -1
    }

    private fun splitYamlComment(valuePart: String): Pair<String, String> {
        var inSingle = false
        var inDouble = false
        for (i in valuePart.indices) {
            val c = valuePart[i]
            when {
                c == '\'' && !inDouble -> inSingle = !inSingle
                c == '"' && !inSingle && (i == 0 || valuePart[i - 1] != '\\') -> inDouble = !inDouble
                c == '#' && !inSingle && !inDouble && (i == 0 || valuePart[i - 1].isWhitespace()) -> {
                    return valuePart.substring(0, i) to valuePart.substring(i)
                }
            }
        }
        return valuePart to ""
    }

    private fun extractQuotes(value: String): Pair<Char?, String> {
        if (value.length >= 2) {
            val first = value.first()
            val last = value.last()
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return first to value.substring(1, value.length - 1)
            }
        }
        return null to value
    }

    private fun stripQuotes(value: String): String = extractQuotes(value).second

    private fun isSpringPlaceholder(value: String): Boolean =
        value.startsWith("\${") && value.endsWith("}")
}
