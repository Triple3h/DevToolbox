package com.tripleh.devtoolbox.tools.jasypt

/**
 * Configuration for Jasypt PBE string encryption/decryption.
 *
 * Defaults match `jasypt-spring-boot` 3.x: `PBEWITHHMACSHA512ANDAES_256` with
 * `RandomIvGenerator`, `RandomSaltGenerator`, `base64`, `1000` iterations, `ENC(...)`.
 */
data class JasyptConfig(
    val algorithm: String = DEFAULT_ALGORITHM,
    val ivGeneratorClassName: String = DEFAULT_IV_GENERATOR,
    val saltGeneratorClassName: String = DEFAULT_SALT_GENERATOR,
    val stringOutputType: String = DEFAULT_OUTPUT_TYPE,
    val keyObtentionIterations: Int = DEFAULT_ITERATIONS,
    val prefix: String = DEFAULT_PREFIX,
    val suffix: String = DEFAULT_SUFFIX,
) {
    /** Short human-readable summary shown in badges and profile pickers. */
    fun shortPresetLabel(): String {
        val upper = algorithm.uppercase()
        return when {
            upper.contains("MD5ANDDES") -> "2.x · MD5/DES"
            upper.contains("AES_256") -> "3.x · AES-256"
            upper.contains("AES_128") -> "3.x · AES-128"
            upper.contains("AES") -> "3.x · AES"
            else -> algorithm.take(18).ifBlank { "Custom" }
        }
    }

    /** Returns true when any non-preset/advanced parameter diverges from standard 2.x or 3.x presets. */
    fun hasCustomAdvancedOptions(): Boolean {
        val matchesStandard3x = algorithm.equals(DEFAULT_ALGORITHM, ignoreCase = true) &&
            ivGeneratorClassName == IV_RANDOM
        val matchesStandard2x = algorithm.equals(LEGACY_2X_ALGORITHM, ignoreCase = true) &&
            ivGeneratorClassName == IV_NO
        if (!matchesStandard3x && !matchesStandard2x) return true
        return saltGeneratorClassName != DEFAULT_SALT_GENERATOR ||
            stringOutputType != DEFAULT_OUTPUT_TYPE ||
            keyObtentionIterations != DEFAULT_ITERATIONS ||
            prefix != DEFAULT_PREFIX ||
            suffix != DEFAULT_SUFFIX
    }

    companion object {
        const val DEFAULT_ALGORITHM = "PBEWITHHMACSHA512ANDAES_256"
        const val LEGACY_2X_ALGORITHM = "PBEWithMD5AndDES"
        const val DEFAULT_IV_GENERATOR = "org.jasypt.iv.RandomIvGenerator"
        const val DEFAULT_SALT_GENERATOR = "org.jasypt.salt.RandomSaltGenerator"
        const val DEFAULT_OUTPUT_TYPE = "base64"
        const val DEFAULT_ITERATIONS = 1000
        const val DEFAULT_PREFIX = "ENC("
        const val DEFAULT_SUFFIX = ")"

        const val IV_RANDOM = "org.jasypt.iv.RandomIvGenerator"
        const val IV_NO = "org.jasypt.iv.NoIvGenerator"

        const val SALT_RANDOM = "org.jasypt.salt.RandomSaltGenerator"
        const val SALT_ZERO = "org.jasypt.salt.ZeroSaltGenerator"

        val ALGORITHM_PRESETS = listOf(
            DEFAULT_ALGORITHM,
            "PBEWithHMACSHA256AndAES_256",
            "PBEWithHMACSHA512AndAES_128",
            "PBEWithHMACSHA256AndAES_128",
            LEGACY_2X_ALGORITHM,
            "PBEWithSHA1AndDESede",
            "PBEWithMD5AndTripleDES",
        )

        val IV_GENERATOR_PRESETS = listOf(IV_RANDOM, IV_NO)
        val SALT_GENERATOR_PRESETS = listOf(SALT_RANDOM, SALT_ZERO)
        val OUTPUT_TYPE_PRESETS = listOf("base64", "hexadecimal")

        /**
         * Suggests a compatible IV generator for the given algorithm.
         * AES-based PBE algorithms in jasypt-spring-boot 3.x require `RandomIvGenerator`;
         * legacy DES/3DES algorithms (e.g. `PBEWithMD5AndDES`) require `NoIvGenerator`.
         */
        fun suggestedIvGeneratorFor(algorithm: String): String =
            if (algorithm.uppercase().contains("AES")) IV_RANDOM else IV_NO
    }
}
