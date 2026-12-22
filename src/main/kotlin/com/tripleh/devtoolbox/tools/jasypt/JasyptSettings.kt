package com.tripleh.devtoolbox.tools.jasypt

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Per-project, locally persisted Jasypt environment profiles (`dev`, `test`, `prod`, etc.).
 *
 * Storage follows IntelliJ Platform security conventions:
 * - Non-secret profile metadata (name, algorithm, IV/salt generators, iterations, prefix/suffix,
 *   active profile id, last editor action profile id) is stored locally in `.idea/workspace.xml`
 *   (`WORKSPACE_FILE`, gitignored by default).
 * - Secret passwords are stored **encrypted** via the IDE's [PasswordSafe] (macOS Keychain /
 *   Windows Credential Manager / Linux Secret Service), keyed per project and profile id.
 *   No plaintext password is ever written to XML.
 */
@Service(Service.Level.PROJECT)
@State(
    name = "DevToolboxJasyptSettings",
    storages = [Storage(StoragePathMacros.WORKSPACE_FILE)]
)
class JasyptSettings(private val project: Project) : PersistentStateComponent<JasyptSettings.State> {

    data class EnvProfile(
        var id: String = newId(),
        var name: String = DEFAULT_PROFILE_NAME,
        var algorithm: String = JasyptConfig.DEFAULT_ALGORITHM,
        var ivGeneratorClassName: String = JasyptConfig.DEFAULT_IV_GENERATOR,
        var saltGeneratorClassName: String = JasyptConfig.DEFAULT_SALT_GENERATOR,
        var stringOutputType: String = JasyptConfig.DEFAULT_OUTPUT_TYPE,
        var keyObtentionIterations: Int = JasyptConfig.DEFAULT_ITERATIONS,
        var prefix: String = JasyptConfig.DEFAULT_PREFIX,
        var suffix: String = JasyptConfig.DEFAULT_SUFFIX,
    ) {
        fun toConfig(): JasyptConfig = JasyptConfig(
            algorithm = algorithm,
            ivGeneratorClassName = ivGeneratorClassName,
            saltGeneratorClassName = saltGeneratorClassName,
            stringOutputType = stringOutputType,
            keyObtentionIterations = keyObtentionIterations,
            prefix = prefix,
            suffix = suffix,
        )

        fun applyConfig(config: JasyptConfig) {
            algorithm = config.algorithm
            ivGeneratorClassName = config.ivGeneratorClassName
            saltGeneratorClassName = config.saltGeneratorClassName
            stringOutputType = config.stringOutputType
            keyObtentionIterations = config.keyObtentionIterations
            prefix = config.prefix
            suffix = config.suffix
        }

        override fun toString(): String = name
    }

    data class State(
        // Multi-profile state
        var profiles: MutableList<EnvProfile> = mutableListOf(),
        var activeProfileId: String = "",
        var lastActionProfileId: String = "",
        var rememberPassword: Boolean = true,
        // Legacy single-profile fields (kept solely for seamless migration from older builds)
        var algorithm: String = "",
        var ivGeneratorClassName: String = "",
        var saltGeneratorClassName: String = "",
        var stringOutputType: String = "",
        var keyObtentionIterations: Int = 0,
        var prefix: String = "",
        var suffix: String = "",
    )

    data class DefaultProfileSelection(
        val profile: EnvProfile,
        val matchedFile: Boolean,
        val isLastAction: Boolean,
    )

    private var state = State()
    private val sessionPasswords = ConcurrentHashMap<String, String>()
    private val changeListeners = CopyOnWriteArrayList<() -> Unit>()

    init {
        ensureDefaultProfile()
    }

    fun addChangeListener(parentDisposable: Disposable, listener: () -> Unit) {
        changeListeners.add(listener)
        Disposer.register(parentDisposable) { changeListeners.remove(listener) }
    }

    private fun notifyChanged() {
        for (listener in changeListeners) {
            listener()
        }
    }

    override fun getState(): State {
        ensureDefaultProfile()
        return state
    }

    override fun loadState(loaded: State) {
        state = loaded
        migrateLegacyIfNeeded()
        ensureDefaultProfile()
        notifyChanged()
    }

    fun getProfiles(): List<EnvProfile> {
        ensureDefaultProfile()
        return state.profiles.toList()
    }

    fun getActiveProfile(): EnvProfile {
        ensureDefaultProfile()
        return state.profiles.firstOrNull { it.id == state.activeProfileId }
            ?: state.profiles.first().also { state.activeProfileId = it.id }
    }

    fun getLastActionProfileId(): String = state.lastActionProfileId

    fun setLastActionProfile(profileId: String) {
        ensureDefaultProfile()
        if (state.profiles.any { it.id == profileId }) {
            state.lastActionProfileId = profileId
        }
    }

    fun findProfileById(profileId: String): EnvProfile? {
        ensureDefaultProfile()
        return state.profiles.firstOrNull { it.id == profileId }
    }

    fun findProfileByName(name: String): EnvProfile? {
        ensureDefaultProfile()
        return state.profiles.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
    }

    fun selectProfile(profileId: String): EnvProfile {
        ensureDefaultProfile()
        val target = state.profiles.firstOrNull { it.id == profileId } ?: state.profiles.first()
        if (state.activeProfileId != target.id) {
            state.activeProfileId = target.id
            notifyChanged()
        }
        return target
    }

    fun addProfile(
        name: String,
        config: JasyptConfig,
        password: String = "",
        rememberPassword: Boolean = state.rememberPassword,
        selectActive: Boolean = true,
    ): EnvProfile {
        ensureDefaultProfile()
        applyRememberPasswordInternal(rememberPassword)
        val profile = EnvProfile(
            id = newId(),
            name = name.trim().ifEmpty { DEFAULT_PROFILE_NAME },
        ).apply { applyConfig(config) }
        state.profiles.add(profile)
        if (selectActive) {
            state.activeProfileId = profile.id
        }
        setPasswordInternal(password, profile.id)
        notifyChanged()
        return profile
    }

    fun updateProfile(
        profileId: String,
        name: String,
        config: JasyptConfig,
        password: String,
        rememberPassword: Boolean = state.rememberPassword,
    ): EnvProfile? {
        ensureDefaultProfile()
        val profile = state.profiles.firstOrNull { it.id == profileId } ?: return null
        val clean = name.trim()
        if (clean.isNotEmpty()) {
            profile.name = clean
        }
        profile.applyConfig(config)
        applyRememberPasswordInternal(rememberPassword)
        setPasswordInternal(password, profile.id)
        notifyChanged()
        return profile
    }

    fun renameProfile(profileId: String, newName: String): Boolean {
        val clean = newName.trim()
        if (clean.isEmpty()) return false
        val profile = state.profiles.firstOrNull { it.id == profileId } ?: return false
        profile.name = clean
        notifyChanged()
        return true
    }

    fun deleteProfile(profileId: String): Boolean {
        ensureDefaultProfile()
        if (state.profiles.size <= 1) return false
        val removed = state.profiles.removeIf { it.id == profileId }
        if (!removed) return false
        sessionPasswords.remove(profileId)
        PasswordSafe.instance.set(credentialAttributes(profileId), null)
        if (state.activeProfileId == profileId) {
            state.activeProfileId = state.profiles.first().id
        }
        if (state.lastActionProfileId == profileId) {
            state.lastActionProfileId = ""
        }
        notifyChanged()
        return true
    }

    fun toConfig(): JasyptConfig = getActiveProfile().toConfig()

    fun updateConfig(config: JasyptConfig, profileId: String = getActiveProfile().id) {
        val profile = state.profiles.firstOrNull { it.id == profileId } ?: getActiveProfile()
        profile.applyConfig(config)
        notifyChanged()
    }

    var rememberPassword: Boolean
        get() = state.rememberPassword
        set(value) {
            if (state.rememberPassword == value) return
            applyRememberPasswordInternal(value)
            notifyChanged()
        }

    fun hasPassword(profileId: String = getActiveProfile().id): Boolean =
        getPassword(profileId).isNotEmpty()

    fun getPassword(profileId: String = getActiveProfile().id): String {
        sessionPasswords[profileId]?.let { if (it.isNotEmpty()) return it }
        if (!state.rememberPassword) return ""
        val stored = PasswordSafe.instance.getPassword(credentialAttributes(profileId))
            ?: legacyFallbackPasswordIfOnlyDefault(profileId)
            ?: ""
        if (stored.isNotEmpty()) {
            sessionPasswords[profileId] = stored
        }
        return stored
    }

    fun setPassword(password: String, profileId: String = getActiveProfile().id) {
        setPasswordInternal(password, profileId)
        notifyChanged()
    }

    private fun applyRememberPasswordInternal(value: Boolean) {
        if (state.rememberPassword == value) return
        state.rememberPassword = value
        if (!value) {
            for (profile in state.profiles) {
                PasswordSafe.instance.set(credentialAttributes(profile.id), null)
            }
        } else {
            for ((id, pwd) in sessionPasswords) {
                if (pwd.isNotEmpty()) {
                    PasswordSafe.instance.set(credentialAttributes(id), Credentials(project.name, pwd))
                }
            }
        }
    }

    private fun setPasswordInternal(password: String, profileId: String) {
        if (password.isEmpty()) {
            sessionPasswords.remove(profileId)
            PasswordSafe.instance.set(credentialAttributes(profileId), null)
        } else {
            sessionPasswords[profileId] = password
            if (state.rememberPassword) {
                PasswordSafe.instance.set(credentialAttributes(profileId), Credentials(project.name, password))
            }
        }
    }

    private fun migrateLegacyIfNeeded() {
        if (state.profiles.isNotEmpty()) return
        if (state.algorithm.isBlank() && state.ivGeneratorClassName.isBlank()) return
        val migrated = EnvProfile(
            id = DEFAULT_PROFILE_ID,
            name = DEFAULT_PROFILE_NAME,
            algorithm = state.algorithm.ifBlank { JasyptConfig.DEFAULT_ALGORITHM },
            ivGeneratorClassName = state.ivGeneratorClassName.ifBlank { JasyptConfig.DEFAULT_IV_GENERATOR },
            saltGeneratorClassName = state.saltGeneratorClassName.ifBlank { JasyptConfig.DEFAULT_SALT_GENERATOR },
            stringOutputType = state.stringOutputType.ifBlank { JasyptConfig.DEFAULT_OUTPUT_TYPE },
            keyObtentionIterations = state.keyObtentionIterations.takeIf { it > 0 } ?: JasyptConfig.DEFAULT_ITERATIONS,
            prefix = state.prefix.ifEmpty { JasyptConfig.DEFAULT_PREFIX },
            suffix = state.suffix.ifEmpty { JasyptConfig.DEFAULT_SUFFIX },
        )
        state.profiles.add(migrated)
        state.activeProfileId = migrated.id
        // Move legacy PasswordSafe entry (without profileId suffix) into the migrated profile key
        val legacyPwd = PasswordSafe.instance.getPassword(legacyCredentialAttributes())
        if (!legacyPwd.isNullOrEmpty()) {
            PasswordSafe.instance.set(credentialAttributes(migrated.id), Credentials(project.name, legacyPwd))
            PasswordSafe.instance.set(legacyCredentialAttributes(), null)
        }
        state.algorithm = ""
        state.ivGeneratorClassName = ""
        state.saltGeneratorClassName = ""
        state.stringOutputType = ""
        state.keyObtentionIterations = 0
        state.prefix = ""
        state.suffix = ""
    }

    private fun legacyFallbackPasswordIfOnlyDefault(profileId: String): String? {
        if (profileId != DEFAULT_PROFILE_ID) return null
        val legacyPwd = PasswordSafe.instance.getPassword(legacyCredentialAttributes())
        if (!legacyPwd.isNullOrEmpty()) {
            PasswordSafe.instance.set(credentialAttributes(profileId), Credentials(project.name, legacyPwd))
            PasswordSafe.instance.set(legacyCredentialAttributes(), null)
        }
        return legacyPwd
    }

    private fun ensureDefaultProfile() {
        if (state.profiles.isEmpty()) {
            val default = EnvProfile(id = DEFAULT_PROFILE_ID, name = DEFAULT_PROFILE_NAME)
            state.profiles.add(default)
            state.activeProfileId = default.id
        } else if (state.profiles.none { it.id == state.activeProfileId }) {
            state.activeProfileId = state.profiles.first().id
        }
    }

    private fun credentialAttributes(profileId: String): CredentialAttributes {
        val key = "${project.name}:${project.locationHash}:$profileId"
        return CredentialAttributes(generateServiceName("DevToolboxJasypt", key))
    }

    private fun legacyCredentialAttributes(): CredentialAttributes {
        val key = "${project.name}:${project.locationHash}"
        return CredentialAttributes(generateServiceName("DevToolboxJasypt", key))
    }

    companion object {
        const val DEFAULT_PROFILE_ID = "default"
        const val DEFAULT_PROFILE_NAME = "default"

        private fun newId(): String = UUID.randomUUID().toString().substring(0, 8)

        fun getInstance(project: Project): JasyptSettings = project.service()

        /**
         * Resolves which profile should be pre-selected for an editor right-click action:
         * 1. Profile matching the Spring config filename suffix (e.g. `application-prod.yml` -> `prod`)
         * 2. Last profile explicitly chosen in an editor action (independent from tool window selection)
         * 3. Tool window active profile
         * 4. First profile
         */
        fun resolveDefaultActionProfile(
            profiles: List<EnvProfile>,
            fileName: String?,
            lastActionProfileId: String,
            activeProfileId: String,
        ): DefaultProfileSelection {
            require(profiles.isNotEmpty()) { "Profiles list must not be empty." }
            val envName = JasyptConfigDetector.extractSpringProfileName(fileName)
            val matched = envName?.let { name ->
                profiles.firstOrNull { it.name.equals(name, ignoreCase = true) }
            }
            if (matched != null) {
                return DefaultProfileSelection(
                    profile = matched,
                    matchedFile = true,
                    isLastAction = matched.id == lastActionProfileId,
                )
            }
            val lastAction = lastActionProfileId.takeIf { it.isNotEmpty() }
                ?.let { id -> profiles.firstOrNull { it.id == id } }
            if (lastAction != null) {
                return DefaultProfileSelection(
                    profile = lastAction,
                    matchedFile = false,
                    isLastAction = true,
                )
            }
            val active = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.first()
            return DefaultProfileSelection(
                profile = active,
                matchedFile = false,
                isLastAction = false,
            )
        }
    }
}
