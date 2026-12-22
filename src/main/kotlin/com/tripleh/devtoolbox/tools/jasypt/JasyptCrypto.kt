package com.tripleh.devtoolbox.tools.jasypt

import org.jasypt.encryption.pbe.StandardPBEStringEncryptor
import org.jasypt.encryption.pbe.config.SimpleStringPBEConfig
import org.jasypt.exceptions.EncryptionOperationNotPossibleException
import org.jasypt.iv.IvGenerator
import org.jasypt.iv.NoIvGenerator
import org.jasypt.iv.RandomIvGenerator
import org.jasypt.salt.RandomSaltGenerator
import org.jasypt.salt.SaltGenerator
import org.jasypt.salt.ZeroSaltGenerator

/**
 * Stateless wrapper over Jasypt's [StandardPBEStringEncryptor].
 * Compatible with `jasypt-spring-boot` 2.x and 3.x configuration profiles.
 */
object JasyptCrypto {

    fun encrypt(plainText: String, password: String, config: JasyptConfig = JasyptConfig()): String =
        runCrypto {
            val encryptor = createEncryptor(password, config)
            encryptor.encrypt(plainText)
        }

    fun encryptWrapped(plainText: String, password: String, config: JasyptConfig = JasyptConfig()): String {
        val cipher = encrypt(plainText, password, config)
        return wrap(cipher, config)
    }

    fun decrypt(input: String, password: String, config: JasyptConfig = JasyptConfig()): String =
        runCrypto {
            val encryptor = createEncryptor(password, config)
            val raw = unwrap(input.trim(), config)
            encryptor.decrypt(raw)
        }

    fun createEncryptor(password: String, config: JasyptConfig = JasyptConfig()): StandardPBEStringEncryptor =
        runCrypto {
            require(password.isNotEmpty()) { "Password must not be empty." }
            require(config.algorithm.isNotBlank()) { "Algorithm must not be blank." }
            require(config.keyObtentionIterations > 0) { "Key obtention iterations must be positive." }

            val saltClassName = config.saltGeneratorClassName.ifBlank { JasyptConfig.DEFAULT_SALT_GENERATOR }
            val ivClassName = config.ivGeneratorClassName.ifBlank { JasyptConfig.suggestedIvGeneratorFor(config.algorithm) }

            val pbeConfig = SimpleStringPBEConfig().apply {
                this.password = password
                algorithm = config.algorithm.trim()
                setKeyObtentionIterations(config.keyObtentionIterations)
                setPoolSize(1)
                // Instantiate with the plugin classloader directly instead of *ClassName(),
                // because IntelliJ's EDT contextClassLoader does not see plugin dependencies.
                saltGenerator = instantiateSaltGenerator(saltClassName)
                ivGenerator = instantiateIvGenerator(ivClassName)
                stringOutputType = config.stringOutputType.ifBlank { JasyptConfig.DEFAULT_OUTPUT_TYPE }
            }
            StandardPBEStringEncryptor().apply {
                setConfig(pbeConfig)
            }
        }

    private fun instantiateSaltGenerator(className: String): SaltGenerator = when (className.trim()) {
        JasyptConfig.SALT_RANDOM -> RandomSaltGenerator()
        JasyptConfig.SALT_ZERO -> ZeroSaltGenerator()
        else -> instantiateWithPluginClassLoader(className.trim(), SaltGenerator::class.java)
    }

    private fun instantiateIvGenerator(className: String): IvGenerator = when (className.trim()) {
        JasyptConfig.IV_RANDOM -> RandomIvGenerator()
        JasyptConfig.IV_NO -> NoIvGenerator()
        else -> instantiateWithPluginClassLoader(className.trim(), IvGenerator::class.java)
    }

    private fun <T> instantiateWithPluginClassLoader(className: String, expectedType: Class<T>): T {
        val loader = JasyptCrypto::class.java.classLoader
        val clazz = Class.forName(className, true, loader)
        val instance = clazz.getDeclaredConstructor().newInstance()
        require(expectedType.isInstance(instance)) {
            "Class '$className' does not implement ${expectedType.name}."
        }
        return expectedType.cast(instance)
    }

    private inline fun <T> withPluginClassLoader(block: () -> T): T {
        val thread = Thread.currentThread()
        val previous = thread.contextClassLoader
        thread.contextClassLoader = JasyptCrypto::class.java.classLoader
        return try {
            block()
        } finally {
            thread.contextClassLoader = previous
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
            withPluginClassLoader(block)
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
