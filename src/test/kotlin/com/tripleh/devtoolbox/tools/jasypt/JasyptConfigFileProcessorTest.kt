package com.tripleh.devtoolbox.tools.jasypt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JasyptConfigFileProcessorTest {

    private val password = "test-secret-password"
    private val config3x = JasyptConfig()
    private val config2x = JasyptConfig(
        algorithm = "PBEWithMD5AndDES",
        ivGeneratorClassName = JasyptConfig.IV_NO,
    )

    @Test
    fun roundTrip3xDefault() {
        val plain = "s3cr3t!@#"
        val wrapped = JasyptCrypto.encryptWrapped(plain, password, config3x)
        assertTrue(wrapped.startsWith("ENC(") && wrapped.endsWith(")"))
        assertEquals(plain, JasyptCrypto.decrypt(wrapped, password, config3x))
        assertEquals(plain, JasyptCrypto.decrypt(JasyptCrypto.unwrap(wrapped, config3x), password, config3x))
    }

    @Test
    fun roundTrip2xLegacyPreset() {
        val plain = "db-pass-2026"
        val wrapped = JasyptCrypto.encryptWrapped(plain, password, config2x)
        assertTrue(JasyptCrypto.isWrapped(wrapped, config2x))
        assertEquals(plain, JasyptCrypto.decrypt(wrapped, password, config2x))
    }

    @Test(expected = JasyptCryptoException::class)
    fun decryptWithWrongPasswordThrowsHelpfulException() {
        val wrapped = JasyptCrypto.encryptWrapped("hello", password, config2x)
        JasyptCrypto.decrypt(wrapped, "wrong-password", config2x)
    }

    @Test
    fun batchDecryptYamlIncludingBlockScalar() {
        val encDb = JasyptCrypto.encryptWrapped("dbSecret", password, config2x)
        val encRedis = JasyptCrypto.encryptWrapped("redisSecret", password, config2x)
        val yaml = """
            spring:
              datasource:
                password: $encDb
                url: jdbc:mysql://localhost:3306/app # keep comment
            hita:
              redis:
                redisson:
                  config: |
                    clusterServersConfig:
                      password: $encRedis
                      timeout: 10000
        """.trimIndent()

        val result = JasyptConfigFileProcessor.decryptAll(yaml, password, config2x)
        assertEquals(2, result.processedCount)
        assertEquals(0, result.errors.size)
        assertTrue(result.text.contains("password: dbSecret"))
        assertTrue(result.text.contains("    password: redisSecret"))
        assertTrue(result.text.contains("# keep comment"))
        assertFalse(result.text.contains("ENC("))
    }

    @Test
    fun batchEncryptYamlPreservesCommentsQuotesPlaceholdersAndBlockScalars() {
        val existingEnc = JasyptCrypto.encryptWrapped("already", password, config2x)
        val yaml = """
            # top comment
            app:
              plain: hello-world # inline comment
              quoted: "my-secret"
              wrapped: $existingEnc
              placeholder: ${'$'}{APP_SECRET}
              nested:
                config: |
                  inner: value
        """.trimIndent()

        val encrypted = JasyptConfigFileProcessor.encryptConfigValues(yaml, password, config2x, JasyptConfigFileProcessor.Format.YAML)
        assertEquals(2, encrypted.processedCount)
        assertEquals(1, encrypted.skippedCount)
        assertEquals(0, encrypted.errors.size)
        assertTrue(encrypted.text.contains("# top comment"))
        assertTrue(encrypted.text.contains("# inline comment"))
        assertTrue(encrypted.text.contains("wrapped: $existingEnc"))
        assertTrue(encrypted.text.contains("placeholder: \${APP_SECRET}"))
        assertTrue(encrypted.text.contains("    inner: value"))
        assertTrue(encrypted.text.contains("quoted: \"ENC("))
        assertNotEquals(yaml, encrypted.text)

        val decrypted = JasyptConfigFileProcessor.decryptAll(encrypted.text, password, config2x)
        assertEquals(3, decrypted.processedCount)
        assertTrue(decrypted.text.contains("plain: hello-world # inline comment"))
        assertTrue(decrypted.text.contains("quoted: \"my-secret\""))
        assertTrue(decrypted.text.contains("wrapped: already"))
    }

    @Test
    fun batchEncryptAndDecryptProperties() {
        val props = """
            # database config
            db.password=myDbPass
            db.url=jdbc:mysql://localhost:3306/test
            env.token=${'$'}{ENV_TOKEN}
        """.trimIndent()

        val encrypted = JasyptConfigFileProcessor.encryptConfigValues(props, password, config2x, JasyptConfigFileProcessor.Format.PROPERTIES)
        assertEquals(2, encrypted.processedCount)
        assertTrue(encrypted.text.contains("# database config"))
        assertTrue(encrypted.text.contains("env.token=\${ENV_TOKEN}"))
        assertTrue(encrypted.text.contains("db.password=ENC("))

        val decrypted = JasyptConfigFileProcessor.decryptAll(encrypted.text, password, config2x)
        assertEquals(props, decrypted.text)
    }

    @Test
    fun encryptSingleLineValueWorksForYamlAndProperties() {
        val yamlLine = "      password: my-raw-password # prod"
        val updatedYaml = JasyptConfigFileProcessor.encryptSingleLineOrValue(yamlLine, password, config2x, JasyptConfigFileProcessor.Format.YAML)
        assertNotNull(updatedYaml)
        assertTrue(updatedYaml!!.startsWith("      password: ENC("))
        assertTrue(updatedYaml.endsWith(") # prod"))

        val propsLine = "spring.redis.password=redis-pass"
        val updatedProps = JasyptConfigFileProcessor.encryptSingleLineOrValue(propsLine, password, config2x, JasyptConfigFileProcessor.Format.PROPERTIES)
        assertNotNull(updatedProps)
        assertTrue(updatedProps!!.startsWith("spring.redis.password=ENC("))
    }

    @Test
    fun detectConfigFromYamlWithPasswordOnly() {
        val yaml = """
            jasypt:
              encryptor:
                password: demo-password
        """.trimIndent()
        val detected = JasyptConfigFileProcessor.detectConfig(yaml, JasyptConfigFileProcessor.Format.YAML)
        assertNotNull(detected)
        assertEquals("demo-password", detected!!.password)
        assertFalse(detected.hasExplicitAlgorithm)
        assertFalse(detected.skippedPlaceholderPassword)
    }

    @Test
    fun detectConfigSkipsPlaceholderPasswordAndReadsExplicitFields() {
        val yaml = """
            jasypt:
              encryptor:
                password: ${'$'}{JASYPT_ENCRYPTOR_PASSWORD}
                algorithm: PBEWithMD5AndDES
                iv-generator-classname: org.jasypt.iv.NoIvGenerator
                key-obtention-iterations: 2000
                property:
                  prefix: "MYENC("
                  suffix: ")"
        """.trimIndent()
        val detected = JasyptConfigFileProcessor.detectConfig(yaml, JasyptConfigFileProcessor.Format.YAML)
        assertNotNull(detected)
        assertNull(detected!!.password)
        assertTrue(detected.skippedPlaceholderPassword)
        assertTrue(detected.hasExplicitAlgorithm)
        assertEquals("PBEWithMD5AndDES", detected.config.algorithm)
        assertEquals(JasyptConfig.IV_NO, detected.config.ivGeneratorClassName)
        assertEquals(2000, detected.config.keyObtentionIterations)
        assertEquals("MYENC(", detected.config.prefix)
        assertEquals(")", detected.config.suffix)
    }

    @Test
    fun extractsSpringProfileNameFromConfigFileNames() {
        assertEquals("prod", JasyptConfigDetector.extractSpringProfileName("application-prod.yml"))
        assertEquals("dev", JasyptConfigDetector.extractSpringProfileName("bootstrap-dev.properties"))
        assertEquals("test", JasyptConfigDetector.extractSpringProfileName("application-test.yaml"))
        assertNull(JasyptConfigDetector.extractSpringProfileName("application.yml"))
        assertNull(JasyptConfigDetector.extractSpringProfileName("HealthController.java"))
        assertNull(JasyptConfigDetector.extractSpringProfileName(null))
    }

    @Test
    fun envProfileRoundTripsConfig() {
        val profile = JasyptSettings.EnvProfile(id = "p1", name = "prod")
        profile.applyConfig(config2x)
        assertEquals(config2x, profile.toConfig())
        assertEquals("prod", profile.toString())
    }
}
