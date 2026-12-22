package com.tripleh.devtoolbox.tools.jasypt

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope

/**
 * Scans the project's Spring Boot config files (`application*.yml/yaml/properties`,
 * `bootstrap*.yml/yaml/properties`) and build descriptors (`pom.xml`, `build.gradle*`)
 * to detect `jasypt.encryptor.*` settings and infer the `jasypt-spring-boot` version default.
 */
object JasyptConfigDetector {

    data class ProjectDetectionResult(
        val config: JasyptConfig,
        val password: String?,
        val skippedPlaceholderPassword: Boolean,
        val sourceFileName: String?,
        val detectedSpringBootMajor: Int?,
        val summary: String,
    )

    private val CONFIG_FILE_NAME = Regex("""^(application|bootstrap)(-[a-zA-Z0-9._-]+)?\.(yml|yaml|properties)$""")
    private val CONFIG_ENV_NAME = Regex("""^(?:application|bootstrap)-([a-zA-Z0-9._-]+)\.(?:yml|yaml|properties)$""")
    private val JASYPT_VERSION_POM = Regex("""<jasypt[-.]spring[-.]boot(?:\.version)?[^>]*>\s*([0-9]+)\.[0-9.]+\s*</""")
    private val JASYPT_STARTER_POM = Regex(
        """<artifactId>\s*jasypt-spring-boot(?:-starter)?\s*</artifactId>[\s\S]{0,200}?<version>\s*([0-9]+)\.[0-9.]+\s*</version>"""
    )
    private val JASYPT_VERSION_GRADLE = Regex("""jasypt-spring-boot(?:-starter)?[:'"\s]+([0-9]+)\.[0-9.]+""")

    /**
     * Extracts the Spring profile suffix from config filenames like `application-prod.yml`
     * (`"prod"`) or `bootstrap-dev.properties` (`"dev"`). Returns `null` when absent.
     */
    fun extractSpringProfileName(fileName: String?): String? =
        fileName?.let { CONFIG_ENV_NAME.matchEntire(it)?.groupValues?.getOrNull(1) }

    fun detect(
        project: Project,
        baseConfig: JasyptConfig = JasyptConfig(),
        preferredProfileName: String? = null,
    ): ProjectDetectionResult? {
        return ReadAction.compute<ProjectDetectionResult?, RuntimeException> {
            val activeFile = FileEditorManager.getInstance(project).selectedFiles.firstOrNull()
            val fileIndex = ProjectRootManager.getInstance(project).fileIndex
            val activeModule = activeFile?.let { fileIndex.getModuleForFile(it) }
            val scope = GlobalSearchScope.projectScope(project)
            val targetEnv = preferredProfileName?.trim()?.takeIf { it.isNotEmpty() }

            val majorVersion = detectJasyptSpringBootMajor(project, scope)

            val candidates = collectConfigFiles(project, scope)
                .sortedWith(
                    compareByDescending<VirtualFile> {
                        targetEnv != null && extractSpringProfileName(it.name).equals(targetEnv, ignoreCase = true)
                    }
                        .thenByDescending { it == activeFile }
                        .thenByDescending { activeModule != null && fileIndex.getModuleForFile(it) == activeModule }
                        .thenBy { priorityOf(it.name) }
                        .thenBy { it.path }
                )

            var foundFile: VirtualFile? = null
            var detected: JasyptConfigFileProcessor.DetectedConfig? = null

            for (file in candidates) {
                val text = runCatching { VfsUtilCore.loadText(file) }.getOrNull() ?: continue
                val format = if (file.extension.equals("properties", ignoreCase = true)) {
                    JasyptConfigFileProcessor.Format.PROPERTIES
                } else {
                    JasyptConfigFileProcessor.Format.YAML
                }
                val parsed = JasyptConfigFileProcessor.detectConfig(text, format)
                if (parsed != null) {
                    foundFile = file
                    detected = parsed
                    break
                }
            }

            if (detected == null && majorVersion == null) return@compute null

            val merged = mergeConfig(baseConfig, detected, majorVersion)
            val parts = mutableListOf<String>()
            if (foundFile != null) parts += "Config: ${foundFile.name}"
            if (majorVersion != null) parts += "jasypt-spring-boot ${majorVersion}.x (${merged.algorithm})"
            if (detected?.password != null) parts += "password found"
            else if (detected?.skippedPlaceholderPassword == true) parts += "password is \${...} placeholder (skipped)"

            ProjectDetectionResult(
                config = merged,
                password = detected?.password,
                skippedPlaceholderPassword = detected?.skippedPlaceholderPassword ?: false,
                sourceFileName = foundFile?.name,
                detectedSpringBootMajor = majorVersion,
                summary = parts.joinToString(" | ").ifBlank { "No jasypt config detected" },
            )
        }
    }

    private fun mergeConfig(
        base: JasyptConfig,
        detected: JasyptConfigFileProcessor.DetectedConfig?,
        majorVersion: Int?,
    ): JasyptConfig {
        val defaultAlgo = when (majorVersion) {
            1, 2 -> "PBEWithMD5AndDES"
            3 -> JasyptConfig.DEFAULT_ALGORITHM
            else -> base.algorithm
        }
        val algorithm = if (detected?.hasExplicitAlgorithm == true) detected.config.algorithm else defaultAlgo
        val ivGen = when {
            detected?.hasExplicitIvGenerator == true -> detected.config.ivGeneratorClassName
            majorVersion == 1 || majorVersion == 2 -> JasyptConfig.IV_NO
            majorVersion == 3 -> JasyptConfig.suggestedIvGeneratorFor(algorithm)
            detected?.hasExplicitAlgorithm == true -> JasyptConfig.suggestedIvGeneratorFor(algorithm)
            else -> base.ivGeneratorClassName
        }
        return JasyptConfig(
            algorithm = algorithm,
            ivGeneratorClassName = ivGen,
            saltGeneratorClassName = if (detected?.hasExplicitSaltGenerator == true) detected.config.saltGeneratorClassName else base.saltGeneratorClassName,
            stringOutputType = if (detected?.hasExplicitOutputType == true) detected.config.stringOutputType else base.stringOutputType,
            keyObtentionIterations = if (detected?.hasExplicitIterations == true) detected.config.keyObtentionIterations else base.keyObtentionIterations,
            prefix = if (detected?.hasExplicitPrefix == true) detected.config.prefix else base.prefix,
            suffix = if (detected?.hasExplicitSuffix == true) detected.config.suffix else base.suffix,
        )
    }

    private fun collectConfigFiles(project: Project, scope: GlobalSearchScope): List<VirtualFile> {
        val result = linkedSetOf<VirtualFile>()
        for (ext in listOf("yml", "yaml", "properties")) {
            for (file in FilenameIndex.getAllFilesByExt(project, ext, scope)) {
                if (CONFIG_FILE_NAME.matches(file.name)) result += file
            }
        }
        return result.toList()
    }

    private fun priorityOf(name: String): Int = when {
        name.startsWith("application.") -> 0
        name.startsWith("bootstrap.") -> 1
        name.contains("-dev.") -> 2
        name.contains("-local.") -> 3
        name.contains("-test.") -> 4
        name.contains("-prod.") -> 5
        else -> 6
    }

    private fun detectJasyptSpringBootMajor(project: Project, scope: GlobalSearchScope): Int? {
        for (name in listOf("pom.xml", "build.gradle", "build.gradle.kts")) {
            for (file in FilenameIndex.getVirtualFilesByName(name, scope)) {
                val text = runCatching { VfsUtilCore.loadText(file) }.getOrNull() ?: continue
                if (!text.contains("jasypt-spring-boot")) continue
                val match = JASYPT_VERSION_POM.find(text)
                    ?: JASYPT_STARTER_POM.find(text)
                    ?: JASYPT_VERSION_GRADLE.find(text)
                val major = match?.groupValues?.getOrNull(1)?.toIntOrNull()
                if (major != null) return major
            }
        }
        return null
    }
}
