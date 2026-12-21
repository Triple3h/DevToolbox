package com.tripleh.devtoolbox.tools.jasypt

import org.jasypt.encryption.pbe.StandardPBEStringEncryptor
import org.jasypt.encryption.pbe.config.SimpleStringPBEConfig
import org.jasypt.exceptions.EncryptionOperationNotPossibleException

/**
 * Stateless wrapper over Jasypt's [StandardPBEStringEncryptor].
 * Compatible with `jasypt-spring-boot` 2.x and 3.x configuration profiles.
 */
object JasyptCrypto {

    fun encrypt(plainText: String, password: String, config: JasyptConfig = JasyptConfig()): String {
        val encryptor = createEncryptor(password, config)
        return runCrypto { encryptor.encrypt(plainText) }
    }

    fun encryptWrapped(plainText: String, password: String, config: JasyptConfig = JasyptConfig()): String {
        val cipher = encrypt(plainText, password, config)
        return wrap(cipher, config)
    }

    fun decrypt(input: String, password: String, config: JasyptConfig = JasyptConfig()): String {
        val encryptor = createEncryptor(password, config)
        val raw = unwrap(input.trim(), config)
        return runCrypto { encryptor.decrypt(raw) }
    }

    fun createEncryptor(password: String, config: JasyptConfig = JasyptConfig()): StandardPBEStringEncryptor {
        require(password.isNotEmpty()) { "Password must not be empty." }
        require(config.algorithm.isNotBlank()) { "Algorithm must not be blank." }
        require(config.keyObtentionIterations > 0) { "Key obtention iterations must be positive." }

        val pbeConfig = SimpleStringPBEConfig().apply {
            this.password = password
            algorithm = config.algorithm.trim()
            setKeyObtentionIterations(config.keyObtentionIterations)
            setPoolSize(1)
            setSaltGeneratorClassName(config.saltGeneratorClassName.ifBlank { JasyptConfig.DEFAULT_SALT_GENERATOR })
            setIvGeneratorClassName(config.ivGeneratorClassName.ifBlank { JasyptConfig.suggestedIvGeneratorFor(config.algorithm) })
            stringOutputType = config.stringOutputType.ifBlank { JasyptConfig.DEFAULT_OUTPUT_TYPE }
        }
        return StandardPBEStringEncryptor().apply {
            setConfig(pbeConfig)
        }
    }

    fun isWrapped(value: String, config: JasyptConfig = JasyptConfig()): Boolean {
        val trimmed = value.trim()
        val prefix = config.prefix
        val suffix = config.suffix
        if (prefix.isEmpty() || suffix.isEmpty()) return false
        return trimmed.startsWith(prefix) && trimmed.endsWith(suffix) && trimmed.length > prefix.length + suffix.length
    }

    fun wrap(cipher: String, config: JasyptConfig = JasyptConfig()): String =
        "${config.prefix}$cipher${config.suffix}"

    fun unwrap(value: String, config: JasyptConfig = JasyptConfig()): String {
        if (!isWrapped(value, config)) return value
        return value.substring(config.prefix.length, value.length - config.suffix.length)
    }

    internal inline fun <T> runCrypto(block: () -> T): T {
        return try {
            block()
        } catch (e: EncryptionOperationNotPossibleException) {
            throw JasyptCryptoException(
                "Operation failed — check password, algorithm, and IV generator.",
                e
            )
        } catch (e: IllegalArgumentException) {
            throw JasyptCryptoException(e.message ?: "Invalid Jasypt configuration.", e)
        } catch (e: Exception) {
            throw JasyptCryptoException(e.message ?: "Jasypt crypto error: ${e.javaClass.simpleName}", e)
        }
    }
}

class JasyptCryptoException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
