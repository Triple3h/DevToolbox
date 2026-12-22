package com.tripleh.devtoolbox.tools.jasypt

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import com.tripleh.devtoolbox.tools.ui.ToolboxUi
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JToggleButton

/**
 * Unified modal editor for creating or editing a Jasypt environment profile
 * (name, secret key, PasswordSafe persistence, 2.x/3.x preset, project detection,
 * and collapsible advanced encryptor options).
 *
 * Secret keys are only persisted to [com.intellij.ide.passwordSafe.PasswordSafe] once
 * the user confirms with OK, avoiding per-keystroke keychain writes and accidental edits.
 */
class JasyptProfileDialog(
    private val project: Project,
    private val existingProfile: JasyptSettings.EnvProfile? = null,
    initialConfig: JasyptConfig = existingProfile?.toConfig() ?: JasyptConfig(),
    private val initialPassword: String = "",
    initialRememberPassword: Boolean = true,
    private val existingNames: Set<String> = emptySet(),
    suggestedName: String = "",
    private val focusPasswordInitially: Boolean = false,
    private val requirePassword: Boolean = false,
) : DialogWrapper(project, true) {

    data class Result(
        val name: String,
        val password: String,
        val rememberPassword: Boolean,
        val config: JasyptConfig,
    )

    private var updatingControls = false
    private var advancedExpanded = initialConfig.hasCustomAdvancedOptions()

    private val nameField = JBTextField(existingProfile?.name ?: suggestedName).apply {
        putClientProperty("JTextField.placeholderText", "e.g. dev, test, prod")
    }
    private val passwordField = JBPasswordField().apply {
        text = initialPassword
        putClientProperty("JTextField.placeholderText", "Encryption password / secret key")
        border = JBUI.Borders.empty(4, 8, 4, 4)
        isOpaque = false
    }
    private val defaultEchoChar: Char = passwordField.echoChar
    private val showPasswordToggle = JToggleButton(AllIcons.General.InspectionsEye).apply {
        toolTipText = "Show or hide secret key"
        isFocusable = false
        isBorderPainted = false
        isContentAreaFilled = false
        preferredSize = Dimension(JBUI.scale(26), JBUI.scale(26))
        addActionListener {
            passwordField.echoChar = if (isSelected) '\u0000' else defaultEchoChar
        }
    }
    private val rememberPasswordCheck = JBCheckBox("Remember key in IDE PasswordSafe", initialRememberPassword).apply {
        isOpaque = false
        font = font.deriveFont(font.size2D - 1f)
        foreground = ToolboxUi.TEXT_SECONDARY
        toolTipText = "Store secret keys encrypted via IntelliJ PasswordSafe instead of keeping them in memory only"
    }

    private val detectButton = ToolboxUi.button("Detect", ToolboxUi.ButtonVariant.SECONDARY, compact = true)
    private val detectStatusLabel = JBLabel("").apply {
        font = font.deriveFont(font.size2D - 1f)
        foreground = ToolboxUi.TEXT_MUTED
        isVisible = false
    }
    private val optionsToggle = ToolboxUi.button(
        if (advancedExpanded) "Advanced Options ▾" else "Advanced Options ▸",
        ToolboxUi.ButtonVariant.GHOST,
        compact = true,
    )

    private val algorithmBox = ComboBox(DefaultComboBoxModel(JasyptConfig.ALGORITHM_PRESETS.toTypedArray())).apply {
        isEditable = true
        selectedItem = initialConfig.algorithm
    }
    private val ivGeneratorBox = ComboBox(DefaultComboBoxModel(JasyptConfig.IV_GENERATOR_PRESETS.toTypedArray())).apply {
        isEditable = true
        selectedItem = initialConfig.ivGeneratorClassName
    }
    private val saltGeneratorBox = ComboBox(DefaultComboBoxModel(JasyptConfig.SALT_GENERATOR_PRESETS.toTypedArray())).apply {
        isEditable = true
        selectedItem = initialConfig.saltGeneratorClassName
    }
    private val outputTypeBox = ComboBox(DefaultComboBoxModel(JasyptConfig.OUTPUT_TYPE_PRESETS.toTypedArray())).apply {
        selectedItem = initialConfig.stringOutputType
    }
    private val iterationsField = JBTextField(initialConfig.keyObtentionIterations.toString(), 6)
    private val prefixField = JBTextField(initialConfig.prefix, 5)
    private val suffixField = JBTextField(initialConfig.suffix, 3)

    private lateinit var presetSwitch: ToolboxUi.SegmentedSwitch
    private lateinit var advancedSection: JPanel

    init {
        title = if (existingProfile == null) {
            "New Jasypt Profile"
        } else {
            "Edit Jasypt Profile · ${existingProfile.name}"
        }
        setOKButtonText(if (existingProfile == null) "Create" else "Save")
        setCancelButtonText("Cancel")
        init()
    }

    override fun getPreferredFocusedComponent(): JComponent = when {
        focusPasswordInitially -> passwordField
        existingProfile == null && nameField.text.isBlank() -> nameField
        else -> passwordField
    }

    override fun createCenterPanel(): JComponent {
        val passwordShell = ToolboxUi.CardPanel(
            layout = BorderLayout(0, 0),
            fill = ToolboxUi.SURFACE_SUBTLE,
            stroke = ToolboxUi.HAIRLINE,
            arc = ToolboxUi.CONTROL_RADIUS,
            padding = JBUI.insets(1, 2, 1, 2),
        ).apply {
            add(passwordField, BorderLayout.CENTER)
            add(showPasswordToggle, BorderLayout.EAST)
        }

        presetSwitch = ToolboxUi.SegmentedSwitch(
            items = listOf("2.x · MD5/DES", "3.x · AES-256"),
            initialIndex = if (currentPresetIndex() == 0) 0 else 1,
            compact = true,
        ) { idx ->
            if (idx == 0) {
                applyPreset(JasyptConfig.LEGACY_2X_ALGORITHM, JasyptConfig.IV_NO)
            } else {
                applyPreset(JasyptConfig.DEFAULT_ALGORITHM, JasyptConfig.IV_RANDOM)
            }
        }

        val presetRow = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            isOpaque = false
            add(presetSwitch, BorderLayout.CENTER)
            add(detectButton, BorderLayout.EAST)
        }

        advancedSection = buildAdvancedSection().apply {
            isVisible = advancedExpanded
        }

        val toggleRow = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            isOpaque = false
            add(optionsToggle)
        }

        val root = JPanel(GridBagLayout()).apply {
            isOpaque = false
            preferredSize = Dimension(JBUI.scale(440), preferredSize.height)
        }

        fun addLabeledRow(y: Int, label: String, comp: JComponent, topGap: Int = 8) {
            root.add(
                ToolboxUi.mutedLabel(label),
                GridBagConstraints().apply {
                    gridx = 0
                    gridy = y
                    anchor = GridBagConstraints.WEST
                    insets = JBUI.insets(topGap, 0, 0, 10)
                }
            )
            root.add(
                comp,
                GridBagConstraints().apply {
                    gridx = 1
                    gridy = y
                    weightx = 1.0
                    fill = GridBagConstraints.HORIZONTAL
                    insets = JBUI.insets(topGap, 0, 0, 0)
                }
            )
        }

        fun addFullRow(y: Int, comp: JComponent, topGap: Int = 6) {
            root.add(
                comp,
                GridBagConstraints().apply {
                    gridx = 0
                    gridy = y
                    gridwidth = 2
                    weightx = 1.0
                    fill = GridBagConstraints.HORIZONTAL
                    insets = JBUI.insets(topGap, 0, 0, 0)
                }
            )
        }

        addLabeledRow(0, "Environment", nameField, topGap = 0)
        addLabeledRow(1, "Secret Key", passwordShell, topGap = 10)
        root.add(
            rememberPasswordCheck,
            GridBagConstraints().apply {
                gridx = 1
                gridy = 2
                anchor = GridBagConstraints.WEST
                insets = JBUI.insets(4, 0, 0, 0)
            }
        )
        addLabeledRow(3, "Preset", presetRow, topGap = 10)
        root.add(
            detectStatusLabel,
            GridBagConstraints().apply {
                gridx = 1
                gridy = 4
                anchor = GridBagConstraints.WEST
                fill = GridBagConstraints.HORIZONTAL
                insets = JBUI.insets(4, 2, 0, 0)
            }
        )
        addFullRow(5, toggleRow, topGap = 8)
        addFullRow(6, advancedSection, topGap = 4)

        wireListeners()

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(4, 2, 4, 2)
            add(root, BorderLayout.CENTER)
        }
    }

    private fun buildAdvancedSection(): JPanel {
        val divider = JPanel().apply {
            isOpaque = true
            background = ToolboxUi.HAIRLINE
            preferredSize = Dimension(1, JBUI.scale(1))
        }

        val grid = JPanel(GridBagLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.emptyTop(8)
        }

        fun addField(row: Int, label: String, comp: JComponent) {
            grid.add(
                ToolboxUi.mutedLabel(label),
                GridBagConstraints().apply {
                    gridx = 0
                    gridy = row
                    anchor = GridBagConstraints.WEST
                    insets = JBUI.insets(3, 0, 3, 10)
                }
            )
            grid.add(
                comp,
                GridBagConstraints().apply {
                    gridx = 1
                    gridy = row
                    weightx = 1.0
                    fill = GridBagConstraints.HORIZONTAL
                    insets = JBUI.insets(3, 0, 3, 0)
                }
            )
        }

        val inlineOpts = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(iterationsField)
            add(ToolboxUi.mutedLabel("Prefix"))
            add(prefixField)
            add(ToolboxUi.mutedLabel("Suffix"))
            add(suffixField)
        }

        addField(0, "Algorithm", algorithmBox)
        addField(1, "IV Gen", ivGeneratorBox)
        addField(2, "Salt Gen", saltGeneratorBox)
        addField(3, "Output", outputTypeBox)
        addField(4, "Iterations", inlineOpts)

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            add(divider, BorderLayout.NORTH)
            add(grid, BorderLayout.CENTER)
        }
    }

    private fun wireListeners() {
        optionsToggle.addActionListener {
            advancedExpanded = !advancedExpanded
            advancedSection.isVisible = advancedExpanded
            optionsToggle.text = if (advancedExpanded) "Advanced Options ▾" else "Advanced Options ▸"
            pack()
        }

        algorithmBox.addActionListener {
            if (updatingControls) return@addActionListener
            val algo = currentText(algorithmBox)
            if (algo in JasyptConfig.ALGORITHM_PRESETS) {
                updatingControls = true
                ivGeneratorBox.selectedItem = JasyptConfig.suggestedIvGeneratorFor(algo)
                updatingControls = false
            }
            syncPresetSwitch(algo)
        }

        detectButton.addActionListener { detectFromProject() }
    }

    private fun applyPreset(algorithm: String, ivGen: String) {
        updatingControls = true
        algorithmBox.selectedItem = algorithm
        ivGeneratorBox.selectedItem = ivGen
        updatingControls = false
    }

    private fun currentPresetIndex(): Int {
        val algo = currentText(algorithmBox).uppercase()
        return when {
            algo.contains("MD5ANDDES") -> 0
            algo.contains("AES") -> 1
            else -> -1
        }
    }

    private fun syncPresetSwitch(algorithm: String) {
        if (!::presetSwitch.isInitialized) return
        val upper = algorithm.uppercase()
        when {
            upper.contains("MD5ANDDES") -> presetSwitch.setSelectedIndexSilently(0)
            upper.contains("AES") -> presetSwitch.setSelectedIndexSilently(1)
        }
    }

    private fun detectFromProject() {
        if (DumbService.isDumb(project)) {
            showDetectStatus("Indexing in progress — try again shortly", isError = true)
            return
        }
        detectButton.isEnabled = false
        showDetectStatus("Scanning project config…", isError = false)

        val base = currentConfig()
        val preferredEnv = nameField.text.trim().ifBlank { null }
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = JasyptConfigDetector.detect(project, base, preferredProfileName = preferredEnv)
            ApplicationManager.getApplication().invokeLater({
                detectButton.isEnabled = true
                if (project.isDisposed || !isShowing) return@invokeLater
                if (result == null) {
                    showDetectStatus("No jasypt config found in project", isError = false)
                    return@invokeLater
                }
                updatingControls = true
                algorithmBox.selectedItem = result.config.algorithm
                ivGeneratorBox.selectedItem = result.config.ivGeneratorClassName
                saltGeneratorBox.selectedItem = result.config.saltGeneratorClassName
                outputTypeBox.selectedItem = result.config.stringOutputType
                iterationsField.text = result.config.keyObtentionIterations.toString()
                prefixField.text = result.config.prefix
                suffixField.text = result.config.suffix
                if (result.password != null) {
                    passwordField.text = result.password
                }
                syncPresetSwitch(result.config.algorithm)
                updatingControls = false
                showDetectStatus(result.summary, isError = false)
            }, ModalityState.any())
        }
    }

    private fun showDetectStatus(message: String, isError: Boolean) {
        detectStatusLabel.text = message
        detectStatusLabel.foreground = if (isError) ToolboxUi.ERROR_TEXT else ToolboxUi.TEXT_MUTED
        detectStatusLabel.isVisible = message.isNotBlank()
        pack()
    }

    override fun doValidate(): ValidationInfo? {
        val name = nameField.text.trim()
        if (name.isEmpty()) {
            return ValidationInfo("Environment name is required.", nameField)
        }
        val currentName = existingProfile?.name
        val duplicate = existingNames.any { existing ->
            existing.equals(name, ignoreCase = true) && !existing.equals(currentName, ignoreCase = true)
        }
        if (duplicate) {
            return ValidationInfo("Profile '$name' already exists.", nameField)
        }
        if (requirePassword && passwordField.password.isEmpty()) {
            return ValidationInfo("Secret key is required.", passwordField)
        }
        val iterations = iterationsField.text.trim().toIntOrNull()
        if (iterations == null || iterations <= 0) {
            return ValidationInfo("Iterations must be a positive integer.", iterationsField)
        }
        if (prefixField.text.isEmpty()) {
            return ValidationInfo("Prefix must not be empty.", prefixField)
        }
        if (suffixField.text.isEmpty()) {
            return ValidationInfo("Suffix must not be empty.", suffixField)
        }
        return null
    }

    fun getResult(): Result = Result(
        name = nameField.text.trim(),
        password = String(passwordField.password),
        rememberPassword = rememberPasswordCheck.isSelected,
        config = currentConfig(),
    )

    private fun currentConfig(): JasyptConfig {
        val iterations = iterationsField.text.trim().toIntOrNull()?.takeIf { it > 0 } ?: JasyptConfig.DEFAULT_ITERATIONS
        val prefix = prefixField.text.ifEmpty { JasyptConfig.DEFAULT_PREFIX }
        val suffix = suffixField.text.ifEmpty { JasyptConfig.DEFAULT_SUFFIX }
        return JasyptConfig(
            algorithm = currentText(algorithmBox).ifBlank { JasyptConfig.DEFAULT_ALGORITHM },
            ivGeneratorClassName = currentText(ivGeneratorBox).ifBlank { JasyptConfig.DEFAULT_IV_GENERATOR },
            saltGeneratorClassName = currentText(saltGeneratorBox).ifBlank { JasyptConfig.DEFAULT_SALT_GENERATOR },
            stringOutputType = currentText(outputTypeBox).ifBlank { JasyptConfig.DEFAULT_OUTPUT_TYPE },
            keyObtentionIterations = iterations,
            prefix = prefix,
            suffix = suffix,
        )
    }

    private fun currentText(comboBox: ComboBox<String>): String =
        (comboBox.editor.item?.toString() ?: comboBox.selectedItem?.toString() ?: "").trim()

    companion object {
        fun showCreateDialog(
            project: Project,
            settings: JasyptSettings,
            suggestedName: String = "",
            baseConfig: JasyptConfig = settings.getActiveProfile().toConfig(),
            selectActive: Boolean = true,
            requirePassword: Boolean = false,
        ): JasyptSettings.EnvProfile? {
            val existingNames = settings.getProfiles().map { it.name }.toSet()
            val cleanSuggestion = suggestedName.trim().takeIf { suggestion ->
                suggestion.isNotEmpty() && existingNames.none { it.equals(suggestion, ignoreCase = true) }
            } ?: ""
            val dialog = JasyptProfileDialog(
                project = project,
                existingProfile = null,
                initialConfig = baseConfig,
                initialPassword = "",
                initialRememberPassword = settings.rememberPassword,
                existingNames = existingNames,
                suggestedName = cleanSuggestion,
                focusPasswordInitially = cleanSuggestion.isNotEmpty() && requirePassword,
                requirePassword = requirePassword,
            )
            if (!dialog.showAndGet()) return null
            val res = dialog.getResult()
            return settings.addProfile(
                name = res.name,
                config = res.config,
                password = res.password,
                rememberPassword = res.rememberPassword,
                selectActive = selectActive,
            )
        }

        fun showEditDialog(
            project: Project,
            settings: JasyptSettings,
            profile: JasyptSettings.EnvProfile,
            initialConfigOverride: JasyptConfig? = null,
            focusPasswordInitially: Boolean = false,
            requirePassword: Boolean = false,
        ): JasyptSettings.EnvProfile? {
            val existingNames = settings.getProfiles().map { it.name }.toSet()
            val dialog = JasyptProfileDialog(
                project = project,
                existingProfile = profile,
                initialConfig = initialConfigOverride ?: profile.toConfig(),
                initialPassword = settings.getPassword(profile.id),
                initialRememberPassword = settings.rememberPassword,
                existingNames = existingNames,
                focusPasswordInitially = focusPasswordInitially,
                requirePassword = requirePassword,
            )
            if (!dialog.showAndGet()) return null
            val res = dialog.getResult()
            return settings.updateProfile(
                profileId = profile.id,
                name = res.name,
                config = res.config,
                password = res.password,
                rememberPassword = res.rememberPassword,
            )
        }
    }
}
