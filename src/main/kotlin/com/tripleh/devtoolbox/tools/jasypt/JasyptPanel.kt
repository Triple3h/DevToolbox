package com.tripleh.devtoolbox.tools.jasypt

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.NonEmptyInputValidator
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import com.tripleh.devtoolbox.tools.ui.StatusPanel
import com.tripleh.devtoolbox.tools.ui.ToolboxUi
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.GridLayout
import java.awt.datatransfer.StringSelection
import javax.swing.DefaultComboBoxModel
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * Tool window panel for Jasypt encryption/decryption styled with flat hairline cards,
 * segmented switches, collapsible advanced options, and quiet status feedback.
 */
class JasyptPanel(private val project: Project) : JPanel(BorderLayout(0, JBUI.scale(10))) {

    private val settings = JasyptSettings.getInstance(project)
    private var loadingSettings = false
    private var advancedExpanded = false

    private val profileCombo = ComboBox<JasyptSettings.EnvProfile>()
    private val addProfileBtn = iconButton(AllIcons.General.Add, "New environment profile")
    private val renameProfileBtn = iconButton(AllIcons.Actions.Edit, "Rename current profile")
    private val deleteProfileBtn = iconButton(AllIcons.General.Remove, "Delete current profile")

    private val passwordField = JBPasswordField()
    private val defaultEchoChar: Char = passwordField.echoChar
    private val showPasswordToggle = JToggleButton(AllIcons.General.InspectionsEye)
    private val rememberPasswordCheck = JBCheckBox("Remember", settings.rememberPassword)
    private val detectButton = ToolboxUi.button("Detect", ToolboxUi.ButtonVariant.SECONDARY, compact = true)
    private val optionsToggle = ToolboxUi.button("Options ▸", ToolboxUi.ButtonVariant.GHOST, compact = true)
    private val profileBadge = ToolboxUi.PillBadge(
        "3.x · AES-256",
        bg = ToolboxUi.ACCENT_TINT,
        fg = ToolboxUi.ACCENT_TEXT,
        stroke = null,
    )
    private lateinit var presetSwitch: ToolboxUi.SegmentedSwitch
    private lateinit var advancedSection: JPanel

    private val algorithmBox = ComboBox(DefaultComboBoxModel(JasyptConfig.ALGORITHM_PRESETS.toTypedArray())).apply {
        isEditable = true
    }
    private val ivGeneratorBox = ComboBox(DefaultComboBoxModel(JasyptConfig.IV_GENERATOR_PRESETS.toTypedArray())).apply {
        isEditable = true
    }
    private val outputTypeBox = ComboBox(DefaultComboBoxModel(JasyptConfig.OUTPUT_TYPE_PRESETS.toTypedArray()))
    private val iterationsField = JBTextField(6)
    private val prefixField = JBTextField(5)
    private val suffixField = JBTextField(3)

    // Mode switch & cards
    private val modeCardLayout = CardLayout()
    private val modeCards = JPanel(modeCardLayout).apply { isOpaque = false }

    // Single-value fields
    private val singleInput = createTextArea(editable = true)
    private val singleOutput = createTextArea(editable = false)

    // Batch config fields
    private val batchInput = createTextArea(editable = true)
    private val batchOutput = createTextArea(editable = false)

    private val status = StatusPanel()

    init {
        border = JBUI.Borders.empty(12)
        loadFromSettings()
        wireSettingsListeners()

        val topStack = JPanel(BorderLayout(0, JBUI.scale(10))).apply {
            isOpaque = false
            add(buildConfigCard(), BorderLayout.NORTH)
            add(buildModeSwitch(), BorderLayout.SOUTH)
        }
        add(topStack, BorderLayout.NORTH)

        modeCards.add(buildSingleView(), MODE_SINGLE)
        modeCards.add(buildBatchView(), MODE_BATCH)
        add(modeCards, BorderLayout.CENTER)
        add(status, BorderLayout.SOUTH)
    }

    private fun buildConfigCard(): JComponent {
        // Header row: label + active profile pill on left, Detect + Options toggle on right
        val titleRow = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0)).apply {
            isOpaque = false
            add(ToolboxUi.sectionLabel("Encryptor"))
            add(profileBadge)
        }
        val headerRight = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0)).apply {
            isOpaque = false
            add(detectButton)
            add(optionsToggle)
        }
        val header = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(titleRow, BorderLayout.WEST)
            add(headerRight, BorderLayout.EAST)
        }

        // Environment profile switcher row
        val profileActions = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(2), 0)).apply {
            isOpaque = false
            add(addProfileBtn)
            add(renameProfileBtn)
            add(deleteProfileBtn)
        }
        val profileRow = JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(ToolboxUi.mutedLabel("Env"), BorderLayout.WEST)
            add(profileCombo, BorderLayout.CENTER)
            add(profileActions, BorderLayout.EAST)
        }

        // Password row
        showPasswordToggle.apply {
            toolTipText = "Show or hide password"
            isFocusable = false
            isBorderPainted = false
            isContentAreaFilled = false
            preferredSize = Dimension(JBUI.scale(26), JBUI.scale(26))
            addActionListener {
                passwordField.echoChar = if (isSelected) '\u0000' else defaultEchoChar
            }
        }
        passwordField.putClientProperty("JTextField.placeholderText", "Password")
        passwordField.border = JBUI.Borders.empty(4, 8, 4, 4)
        passwordField.isOpaque = false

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

        rememberPasswordCheck.apply {
            isOpaque = false
            font = font.deriveFont(font.size2D - 1f)
            foreground = ToolboxUi.TEXT_SECONDARY
            toolTipText = "Store password securely in IDE PasswordSafe"
        }

        val passwordRow = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            isOpaque = false
            add(passwordShell, BorderLayout.CENTER)
            add(rememberPasswordCheck, BorderLayout.EAST)
        }

        // Preset segmented switcher
        presetSwitch = ToolboxUi.SegmentedSwitch(
            items = listOf("2.x · MD5/DES", "3.x · AES-256"),
            initialIndex = if (currentPresetIndex() == 0) 0 else 1,
            compact = true,
        ) { idx ->
            if (idx == 0) {
                applyPreset("PBEWithMD5AndDES", JasyptConfig.IV_NO, "Switched to 2.x preset (PBEWithMD5AndDES)")
            } else {
                applyPreset(
                    JasyptConfig.DEFAULT_ALGORITHM,
                    JasyptConfig.IV_RANDOM,
                    "Switched to 3.x preset (AES-256)"
                )
            }
        }

        // Collapsible advanced options grid
        advancedSection = buildAdvancedSection().apply { isVisible = false }

        val stack = JPanel(GridBagLayout()).apply { isOpaque = false }
        fun addRow(y: Int, component: JComponent, topGap: Int = 8) {
            stack.add(
                component,
                GridBagConstraints().apply {
                    gridx = 0
                    gridy = y
                    weightx = 1.0
                    fill = GridBagConstraints.HORIZONTAL
                    insets = JBUI.insetsTop(topGap)
                }
            )
        }
        addRow(0, header, topGap = 0)
        addRow(1, profileRow)
        addRow(2, passwordRow)
        addRow(3, presetSwitch)
        addRow(4, advancedSection)

        return ToolboxUi.CardPanel(
            layout = BorderLayout(),
            fill = ToolboxUi.SURFACE,
            stroke = ToolboxUi.HAIRLINE,
            arc = ToolboxUi.CARD_RADIUS,
            padding = JBUI.insets(12),
        ).apply {
            add(stack, BorderLayout.CENTER)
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
        addField(2, "Output", outputTypeBox)
        addField(3, "Iterations", inlineOpts)

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            add(divider, BorderLayout.NORTH)
            add(grid, BorderLayout.CENTER)
        }
    }

    private fun buildModeSwitch(): JComponent = ToolboxUi.SegmentedSwitch(
        items = listOf("Single Value", "Config Batch"),
        initialIndex = 0,
    ) { idx ->
        modeCardLayout.show(modeCards, if (idx == 0) MODE_SINGLE else MODE_BATCH)
    }

    private fun buildSingleView(): JComponent {
        val clearBtn = ToolboxUi.button("Clear", ToolboxUi.ButtonVariant.GHOST, compact = true) {
            singleInput.text = ""
            singleOutput.text = ""
            status.update(0, 0, null)
        }
        val swapBtn = ToolboxUi.button("Swap", ToolboxUi.ButtonVariant.GHOST, compact = true) {
            val out = singleOutput.text
            if (out.isNotEmpty()) {
                singleInput.text = out
                singleOutput.text = ""
            }
        }
        val copyBtn = ToolboxUi.button("Copy", ToolboxUi.ButtonVariant.GHOST, compact = true) {
            copyText(singleOutput.text, "Copied output")
        }

        val inputCard = ToolboxUi.editorCard(
            title = "Input",
            content = wrapEditor(singleInput),
            rightActions = listOf(swapBtn, clearBtn),
        )
        val outputCard = ToolboxUi.editorCard(
            title = "Output",
            content = wrapEditor(singleOutput),
            rightActions = listOf(copyBtn),
        )

        val actions = JPanel(GridLayout(1, 2, JBUI.scale(8), 0)).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8, 0, 8, 0)
            add(ToolboxUi.button("Decrypt", ToolboxUi.ButtonVariant.PRIMARY) { runSingleDecrypt() })
            add(ToolboxUi.button("Encrypt", ToolboxUi.ButtonVariant.SECONDARY) { runSingleEncrypt() })
        }

        val editors = JPanel(GridLayout(2, 1, 0, JBUI.scale(8))).apply {
            isOpaque = false
            add(inputCard)
            add(outputCard)
        }

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            add(actions, BorderLayout.NORTH)
            add(editors, BorderLayout.CENTER)
        }
    }

    private fun buildBatchView(): JComponent {
        val loadBtn = ToolboxUi.button("Load active", ToolboxUi.ButtonVariant.GHOST, compact = true) {
            loadFromActiveEditor()
        }
        val copyBtn = ToolboxUi.button("Copy", ToolboxUi.ButtonVariant.GHOST, compact = true) {
            copyText(batchOutput.text, "Copied preview")
        }
        val applyBtn = ToolboxUi.button("Apply", ToolboxUi.ButtonVariant.GHOST, compact = true) {
            applyToActiveEditor()
        }

        val inputCard = ToolboxUi.editorCard(
            title = "Config (YAML / .properties)",
            content = wrapEditor(batchInput),
            rightActions = listOf(loadBtn),
        )
        val outputCard = ToolboxUi.editorCard(
            title = "Preview",
            content = wrapEditor(batchOutput),
            rightActions = listOf(copyBtn, applyBtn),
        )

        val actions = JPanel(GridLayout(1, 2, JBUI.scale(8), 0)).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8, 0, 8, 0)
            add(ToolboxUi.button("Decrypt all ENC(...)", ToolboxUi.ButtonVariant.PRIMARY) { runBatchDecrypt() })
            add(ToolboxUi.button("Encrypt values", ToolboxUi.ButtonVariant.SECONDARY) { runBatchEncrypt() })
        }

        val editors = JPanel(GridLayout(2, 1, 0, JBUI.scale(8))).apply {
            isOpaque = false
            add(inputCard)
            add(outputCard)
        }

        return JPanel(BorderLayout()).apply {
            isOpaque = false
            add(actions, BorderLayout.NORTH)
            add(editors, BorderLayout.CENTER)
        }
    }

    private fun wrapEditor(area: JBTextArea): JComponent =
        ScrollPaneFactory.createScrollPane(area, true).apply {
            isOpaque = false
            viewport.isOpaque = false
            border = JBUI.Borders.empty()
        }

    private fun loadFromSettings() {
        loadingSettings = true
        rebuildProfileCombo()
        val active = settings.getActiveProfile()
        applyProfileToControls(active)
        loadingSettings = false
    }

    private fun rebuildProfileCombo() {
        val profiles = settings.getProfiles()
        val active = settings.getActiveProfile()
        profileCombo.model = DefaultComboBoxModel(profiles.toTypedArray())
        profileCombo.selectedItem = profiles.firstOrNull { it.id == active.id } ?: profiles.first()
        deleteProfileBtn.isEnabled = profiles.size > 1
    }

    private fun applyProfileToControls(profile: JasyptSettings.EnvProfile) {
        val config = profile.toConfig()
        passwordField.text = settings.getPassword(profile.id)
        rememberPasswordCheck.isSelected = settings.rememberPassword
        algorithmBox.selectedItem = config.algorithm
        ivGeneratorBox.selectedItem = config.ivGeneratorClassName
        outputTypeBox.selectedItem = config.stringOutputType
        iterationsField.text = config.keyObtentionIterations.toString()
        prefixField.text = config.prefix
        suffixField.text = config.suffix
        refreshProfileBadge(config.algorithm)
        syncPresetSwitch(config.algorithm)
    }

    private fun wireSettingsListeners() {
        val saveDocListener = object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent?) = persistSettings()
            override fun removeUpdate(e: DocumentEvent?) = persistSettings()
            override fun changedUpdate(e: DocumentEvent?) = persistSettings()
        }
        passwordField.document.addDocumentListener(saveDocListener)
        iterationsField.document.addDocumentListener(saveDocListener)
        prefixField.document.addDocumentListener(saveDocListener)
        suffixField.document.addDocumentListener(saveDocListener)

        profileCombo.addActionListener {
            if (loadingSettings) return@addActionListener
            val selected = profileCombo.selectedItem as? JasyptSettings.EnvProfile ?: return@addActionListener
            settings.selectProfile(selected.id)
            loadingSettings = true
            applyProfileToControls(selected)
            loadingSettings = false
            status.showError("")
            status.setInfo("Profile · ${selected.name}")
        }

        addProfileBtn.addActionListener { createProfile() }
        renameProfileBtn.addActionListener { renameCurrentProfile() }
        deleteProfileBtn.addActionListener { deleteCurrentProfile() }

        rememberPasswordCheck.addActionListener {
            if (loadingSettings) return@addActionListener
            settings.rememberPassword = rememberPasswordCheck.isSelected
            settings.setPassword(String(passwordField.password), settings.getActiveProfile().id)
        }

        optionsToggle.addActionListener {
            advancedExpanded = !advancedExpanded
            advancedSection.isVisible = advancedExpanded
            optionsToggle.text = if (advancedExpanded) "Options ▾" else "Options ▸"
            revalidate()
            repaint()
        }

        algorithmBox.addActionListener {
            if (loadingSettings) return@addActionListener
            val algo = currentText(algorithmBox)
            if (algo in JasyptConfig.ALGORITHM_PRESETS) {
                loadingSettings = true
                ivGeneratorBox.selectedItem = JasyptConfig.suggestedIvGeneratorFor(algo)
                loadingSettings = false
            }
            refreshProfileBadge(algo)
            syncPresetSwitch(algo)
            persistSettings()
        }
        ivGeneratorBox.addActionListener { if (!loadingSettings) persistSettings() }
        outputTypeBox.addActionListener { if (!loadingSettings) persistSettings() }
        detectButton.addActionListener { detectFromProject() }
    }

    private fun applyPreset(algorithm: String, ivGen: String, message: String) {
        loadingSettings = true
        algorithmBox.selectedItem = algorithm
        ivGeneratorBox.selectedItem = ivGen
        refreshProfileBadge(algorithm)
        loadingSettings = false
        persistSettings()
        status.setInfo(message)
        status.showError("")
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

    private fun refreshProfileBadge(algorithm: String) {
        val upper = algorithm.uppercase()
        when {
            upper.contains("MD5ANDDES") -> profileBadge.updateStyle(
                "2.x · MD5/DES",
                ToolboxUi.ACCENT_TINT,
                ToolboxUi.ACCENT_TEXT,
                null,
            )
            upper.contains("AES") -> profileBadge.updateStyle(
                "3.x · AES-256",
                ToolboxUi.ACCENT_TINT,
                ToolboxUi.ACCENT_TEXT,
                null,
            )
            else -> profileBadge.updateStyle(
                algorithm.take(16).ifBlank { "Custom" },
                ToolboxUi.SURFACE_HOVER,
                ToolboxUi.TEXT_SECONDARY,
                ToolboxUi.HAIRLINE,
            )
        }
    }

    private fun currentConfig(): JasyptConfig {
        val iterations = iterationsField.text.trim().toIntOrNull()?.takeIf { it > 0 } ?: JasyptConfig.DEFAULT_ITERATIONS
        val prefix = prefixField.text.ifEmpty { JasyptConfig.DEFAULT_PREFIX }
        val suffix = suffixField.text.ifEmpty { JasyptConfig.DEFAULT_SUFFIX }
        return JasyptConfig(
            algorithm = currentText(algorithmBox).ifBlank { JasyptConfig.DEFAULT_ALGORITHM },
            ivGeneratorClassName = currentText(ivGeneratorBox).ifBlank { JasyptConfig.DEFAULT_IV_GENERATOR },
            saltGeneratorClassName = settings.state.saltGeneratorClassName,
            stringOutputType = currentText(outputTypeBox).ifBlank { JasyptConfig.DEFAULT_OUTPUT_TYPE },
            keyObtentionIterations = iterations,
            prefix = prefix,
            suffix = suffix,
        )
    }

    private fun currentPassword(): String = String(passwordField.password)

    private fun createProfile() {
        val name = Messages.showInputDialog(
            project,
            "Environment name (e.g. dev, test, prod):",
            "New Jasypt Environment",
            null,
            "",
            NonEmptyInputValidator(),
        )?.trim() ?: return
        if (settings.findProfileByName(name) != null) {
            status.showError("Profile '$name' already exists")
            return
        }
        val created = settings.addProfile(name, currentConfig(), password = "")
        loadingSettings = true
        rebuildProfileCombo()
        applyProfileToControls(created)
        loadingSettings = false
        passwordField.requestFocusInWindow()
        status.showError("")
        status.setInfo("Created profile · ${created.name}")
    }

    private fun renameCurrentProfile() {
        val current = settings.getActiveProfile()
        val newName = Messages.showInputDialog(
            project,
            "Rename environment '${current.name}':",
            "Rename Jasypt Environment",
            null,
            current.name,
            NonEmptyInputValidator(),
        )?.trim() ?: return
        if (newName.equals(current.name, ignoreCase = true)) return
        if (settings.findProfileByName(newName) != null) {
            status.showError("Profile '$newName' already exists")
            return
        }
        settings.renameProfile(current.id, newName)
        loadingSettings = true
        rebuildProfileCombo()
        loadingSettings = false
        status.showError("")
        status.setInfo("Renamed to · $newName")
    }

    private fun deleteCurrentProfile() {
        val current = settings.getActiveProfile()
        if (settings.getProfiles().size <= 1) {
            status.showError("At least one profile is required")
            return
        }
        val confirm = Messages.showYesNoDialog(
            project,
            "Delete environment '${current.name}' and remove its saved key from PasswordSafe?",
            "Delete Jasypt Environment",
            Messages.getQuestionIcon(),
        )
        if (confirm != Messages.YES) return
        settings.deleteProfile(current.id)
        loadingSettings = true
        rebuildProfileCombo()
        applyProfileToControls(settings.getActiveProfile())
        loadingSettings = false
        status.showError("")
        status.setInfo("Deleted profile · ${current.name}")
    }

    private fun persistSettings() {
        if (loadingSettings) return
        val activeId = settings.getActiveProfile().id
        settings.updateConfig(currentConfig(), activeId)
        settings.setPassword(currentPassword(), activeId)
    }

    private fun iconButton(icon: javax.swing.Icon, tooltip: String): javax.swing.JButton =
        javax.swing.JButton(icon).apply {
            toolTipText = tooltip
            isFocusable = false
            isBorderPainted = false
            isContentAreaFilled = false
            preferredSize = Dimension(JBUI.scale(24), JBUI.scale(24))
        }

    private fun runSingleEncrypt() {
        val input = singleInput.text
        val password = currentPassword()
        val config = currentConfig()
        if (input.isEmpty()) {
            status.showError("Input is empty")
            return
        }
        if (password.isEmpty()) {
            status.showError("Password required")
            return
        }
        try {
            val result = JasyptCrypto.encryptWrapped(input, password, config)
            singleOutput.text = result
            status.showError("")
            status.setInfo("Encrypted · ${result.length} chars")
        } catch (e: JasyptCryptoException) {
            status.showError(e.message ?: "Encryption failed")
        }
    }

    private fun runSingleDecrypt() {
        val input = singleInput.text.trim()
        val password = currentPassword()
        val config = currentConfig()
        if (input.isEmpty()) {
            status.showError("Input is empty")
            return
        }
        if (password.isEmpty()) {
            status.showError("Password required")
            return
        }
        try {
            val result = JasyptCrypto.decrypt(input, password, config)
            singleOutput.text = result
            status.showError("")
            status.setInfo("Decrypted · ${result.length} chars")
        } catch (e: JasyptCryptoException) {
            status.showError(decryptErrorHint(e, config))
        }
    }

    private fun runBatchEncrypt() {
        val input = batchInput.text
        val password = currentPassword()
        val config = currentConfig()
        if (input.isEmpty()) {
            status.showError("Config input is empty")
            return
        }
        if (password.isEmpty()) {
            status.showError("Password required")
            return
        }
        try {
            val res = JasyptConfigFileProcessor.encryptConfigValues(input, password, config)
            batchOutput.text = res.text
            status.showError(res.errors.firstOrNull() ?: "")
            status.setInfo("Encrypted ${res.processedCount} · skipped ${res.skippedCount}")
        } catch (e: Exception) {
            status.showError(e.message ?: "Batch encryption failed")
        }
    }

    private fun runBatchDecrypt() {
        val input = batchInput.text
        val password = currentPassword()
        val config = currentConfig()
        if (input.isEmpty()) {
            status.showError("Config input is empty")
            return
        }
        if (password.isEmpty()) {
            status.showError("Password required")
            return
        }
        try {
            val res = JasyptConfigFileProcessor.decryptAll(input, password, config)
            batchOutput.text = res.text
            status.showError(
                if (res.errors.isEmpty()) ""
                else "${res.errors.size} failed"
            )
            status.setInfo("Decrypted ${res.processedCount} · skipped ${res.skippedCount}")
        } catch (e: Exception) {
            status.showError(e.message ?: "Batch decryption failed")
        }
    }

    private fun loadFromActiveEditor() {
        val editor = FileEditorManager.getInstance(project).selectedTextEditor
        if (editor == null) {
            status.showError("No active editor")
            return
        }
        batchInput.text = editor.document.text
        val fileName = FileDocumentManager.getInstance().getFile(editor.document)?.name ?: "active file"
        status.showError("")
        status.setInfo("Loaded $fileName · ${batchInput.text.lines().size} lines")
    }

    private fun applyToActiveEditor() {
        val output = batchOutput.text
        if (output.isEmpty()) {
            status.showError("Preview is empty")
            return
        }
        val editor = FileEditorManager.getInstance(project).selectedTextEditor
        if (editor == null) {
            status.showError("No active editor")
            return
        }
        val document = editor.document
        if (!document.isWritable) {
            status.showError("File is read-only")
            return
        }
        val fileName = FileDocumentManager.getInstance().getFile(document)?.name ?: "active file"
        val confirm = Messages.showYesNoDialog(
            project,
            "Replace entire content of '$fileName' with the preview output?",
            "Apply Jasypt Output",
            Messages.getQuestionIcon(),
        )
        if (confirm != Messages.YES) return

        WriteCommandAction.runWriteCommandAction(project, "Apply Jasypt Output", null, {
            document.setText(output)
        })
        status.showError("")
        status.setInfo("Applied to $fileName")
    }

    private fun detectFromProject() {
        if (DumbService.isDumb(project)) {
            status.showError("Indexing in progress")
            return
        }
        detectButton.isEnabled = false
        status.showError("")
        status.setInfo("Scanning project…")

        val base = currentConfig()
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = JasyptConfigDetector.detect(project, base)
            ApplicationManager.getApplication().invokeLater({
                detectButton.isEnabled = true
                if (project.isDisposed) return@invokeLater
                if (result == null) {
                    status.setInfo("No jasypt config found")
                    return@invokeLater
                }
                loadingSettings = true
                algorithmBox.selectedItem = result.config.algorithm
                ivGeneratorBox.selectedItem = result.config.ivGeneratorClassName
                outputTypeBox.selectedItem = result.config.stringOutputType
                iterationsField.text = result.config.keyObtentionIterations.toString()
                prefixField.text = result.config.prefix
                suffixField.text = result.config.suffix
                if (result.password != null) {
                    passwordField.text = result.password
                }
                refreshProfileBadge(result.config.algorithm)
                syncPresetSwitch(result.config.algorithm)
                loadingSettings = false
                persistSettings()
                status.setInfo(result.summary)
            }, ModalityState.any())
        }
    }

    private fun copyText(text: String, successMessage: String) {
        if (text.isEmpty()) {
            status.showError("Nothing to copy")
            return
        }
        CopyPasteManager.getInstance().setContents(StringSelection(text))
        status.showError("")
        status.setInfo(successMessage)
    }

    private fun currentText(comboBox: ComboBox<String>): String =
        (comboBox.editor.item?.toString() ?: comboBox.selectedItem?.toString() ?: "").trim()

    private fun createTextArea(editable: Boolean): JBTextArea = JBTextArea().apply {
        isEditable = editable
        isOpaque = false
        lineWrap = true
        wrapStyleWord = false
        font = JBUI.Fonts.create("Monospaced", font.size)
        foreground = if (editable) ToolboxUi.TEXT_PRIMARY else ToolboxUi.TEXT_SECONDARY
        border = JBUI.Borders.empty(8, 10, 8, 10)
    }

    private fun decryptErrorHint(error: JasyptCryptoException, config: JasyptConfig): String {
        val hint = if (config.algorithm.uppercase().contains("AES")) {
            " · try 2.x preset"
        } else {
            " · try 3.x preset"
        }
        return (error.message ?: "Decryption failed") + hint
    }

    private companion object {
        const val MODE_SINGLE = "single"
        const val MODE_BATCH = "batch"
    }
}
