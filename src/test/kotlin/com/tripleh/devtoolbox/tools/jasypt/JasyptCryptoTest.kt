package com.tripleh.devtoolbox.tools.jasypt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JasyptCryptoTest {

    @Test
    fun roundTripsWhenThreadContextClassLoaderCannotSeeJasypt() {
        val thread = Thread.currentThread()
        val original = thread.contextClassLoader
        val isolated = object : ClassLoader(null) {}
        thread.contextClassLoader = isolated
        try {
            val config2x = JasyptConfig(
                algorithm = "PBEWithMD5AndDES",
                ivGeneratorClassName = JasyptConfig.IV_NO,
                saltGeneratorClassName = JasyptConfig.SALT_RANDOM,
            )
            val wrapped2x = JasyptCrypto.encryptWrapped("hello-2x", "unit-test-key", config2x)
            assertEquals("hello-2x", JasyptCrypto.decrypt(wrapped2x, "unit-test-key", config2x))

            val config3x = JasyptConfig()
            val wrapped3x = JasyptCrypto.encryptWrapped("hello-3x", "unit-test-key", config3x)
            assertEquals("hello-3x", JasyptCrypto.decrypt(wrapped3x, "unit-test-key", config3x))
        } finally {
            thread.contextClassLoader = original
        }
    }

    @Test
    fun invalidGeneratorClassNameThrowsJasyptCryptoException() {
        val badConfig = JasyptConfig(saltGeneratorClassName = "com.example.NoSuchGenerator")
        assertThrows(JasyptCryptoException::class.java) {
            JasyptCrypto.encrypt("secret", "unit-test-key", badConfig)
        }
        assertThrows(JasyptCryptoException::class.java) {
            JasyptConfigFileProcessor.decryptAll("k: ENC(abc)", "unit-test-key", badConfig)
        }
    }
}
