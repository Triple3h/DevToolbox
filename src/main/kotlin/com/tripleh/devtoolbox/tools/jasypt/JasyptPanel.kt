package com.tripleh.devtoolbox.tools.jasypt

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.tripleh.devtoolbox.tools.ui.StatusPanel
import com.tripleh.devtoolbox.tools.ui.ToolboxUi
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.GridLayout
import java.awt.datatransfer.StringSelection
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel

/**
 * Tool window panel for Jasypt encryption/decryption.
 *
 * Keeps the workbench focused on Single Value and Config Batch operations while delegating
 * environment name, secret key, preset, detection, and advanced encryptor editing to
 * [JasyptProfileDialog].
 */
class JasyptPanel(private val project: Project) : JPanel(BorderLayout(0, JBUI.scale(10))), Disposable {

    private val settings = JasyptSettings.getInstance(project)
    private var loadingSettings = false

    private val profileCombo = ComboBox<JasyptSettings.EnvProfile>()
    private val addProfileBtn = iconButton(AllIcons.General.Add, "New environment profile")
    private val editProfileBtn = iconButton(AllIcons.Actions.Edit, "Edit environment profile & secret key")
    private val deleteProfileBtn = iconButton(AllIcons.General.Remove, "Delete current profile")

    private val presetBadge = ToolboxUi.PillBadge(
        "3.x · AES-256",
        bg = ToolboxUi.ACCENT_TINT,
        fg = ToolboxUi.ACCENT_TEXT,
        stroke = null,
    )
    private val keyStatusBadge = ToolboxUi.PillBadge(
        "No key · Set",
        bg = WARN_BG,
        fg = ToolboxUi.WARN_DOT,
        stroke = null,
    )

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
        configureProfileCombo()
        loadFromSettings()
        wireListeners()

        val topStack = JPanel(BorderLayout(0, JBUI.scale(10))).apply {
            isOpaque = false
            add(buildProfileBarCard(), BorderLayout.NORTH)
            add(buildModeSwitch(), BorderLayout.SOUTH)
        }
        add(topStack, BorderLayout.NORTH)

        modeCards.add(buildSingleView(), MODE_SINGLE)
        modeCards.add(buildBatchView(), MODE_BATCH)
        add(modeCards, BorderLayout.CENTER)
        add(status, BorderLayout.SOUTH)

        settings.addChangeListener(this) {
            val app = ApplicationManager.getApplication()
            if (app == null || app.isDispatchThread) {
                if (!project.isDisposed) loadFromSettings()
            } else {
                app.invokeLater({
                    if (!project.isDisposed) loadFromSettings()
                }, ModalityState.any())
            }
        }
    }

    override fun dispose() = Unit

    private fun configureProfileCombo() {
        profileCombo.renderer = object : ColoredListCellRenderer<JasyptSettings.EnvProfile>() {
            override fun customizeCellRenderer(
                list: JList<out JasyptSettings.EnvProfile>,
                value: JasyptSettings.EnvProfile?,
                index: Int,
                selected: Boolean,
                hasFocus: Boolean,
            ) {
                if (value == null) return
                val hasKey = settings.hasPassword(value.id)
                append(value.name, SimpleTextAttributes.REGULAR_ATTRIBUTES)
                if (!hasKey) {
                    append("  (no key)", SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES)
                }
                if (index >= 0) {
                    append("  ·  ${value.toConfig().shortPresetLabel()}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
            }
        }
    }

    private fun buildProfileBarCard(): JComponent {
        val profileActions = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(2), 0)).apply {
            isOpaque = false
            add(addProfileBtn)
            add(editProfileBtn)
            add(deleteProfileBtn)
        }
        val profileRow = JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(ToolboxUi.mutedLabel("Env"), BorderLayout.WEST)
            add(profileCombo, BorderLayout.CENTER)
            add(profileActions, BorderLayout.EAST)
        }

        presetBadge.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        presetBadge.toolTipText = "Click to edit encryptor configuration"
        keyStatusBadge.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)

        val metaRow = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(presetBadge)
            add(keyStatusBadge)
        }

        val stack = JPanel(GridBagLayout()).apply { isOpaque = false }
        stack.add(
            profileRow,
            GridBagConstraints().apply {
                gridx = 0
                gridy = 0
                weightx = 1.0
                fill = GridBagConstraints.HORIZONTAL
            }
        )
        stack.add(
            metaRow,
            GridBagConstraints().apply {
                gridx = 0
                gridy = 1
                weightx = 1.0
                fill = GridBagConstraints.HORIZONTAL
                insets = JBUI.insetsTop(6)
            }
        )

        return ToolboxUi.CardPanel(
            layout = BorderLayout(),
            fill = ToolboxUi.SURFACE,
            stroke = ToolboxUi.HAIRLINE,
            arc = ToolboxUi.CARD_RADIUS,
            padding = JBUI.insets(10, 12, 10, 12),
        ).apply {
            add(stack, BorderLayout.CENTER)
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
        val profiles = settings.getProfiles()
        val active = settings.getActiveProfile()
        profileCombo.model = DefaultComboBoxModel(profiles.toTypedArray())
        profileCombo.selectedItem = profiles.firstOrNull { it.id == active.id } ?: profiles.first()
        deleteProfileBtn.isEnabled = profiles.size > 1
        refreshBadges(active)
        loadingSettings = false
    }

    private fun refreshBadges(profile: JasyptSettings.EnvProfile) {
        val config = profile.toConfig()
        val label = config.shortPresetLabel()
        val upper = config.algorithm.uppercase()
        if (upper.contains("MD5ANDDES") || upper.contains("AES")) {
            presetBadge.updateStyle(label, ToolboxUi.ACCENT_TINT, ToolboxUi.ACCENT_TEXT, null)
        } else {
            presetBadge.updateStyle(label, ToolboxUi.SURFACE_HOVER, ToolboxUi.TEXT_SECONDARY, ToolboxUi.HAIRLINE)
        }

        val hasKey = settings.hasPassword(profile.id)
        if (hasKey) {
            keyStatusBadge.updateStyle("Key ready", OK_BG, ToolboxUi.OK_DOT, null)
            keyStatusBadge.toolTipText = "Secret key configured — click to edit profile"
        } else {
            keyStatusBadge.updateStyle("No key · Set", WARN_BG, ToolboxUi.WARN_DOT, null)
            keyStatusBadge.toolTipText = "Secret key missing — click to configure key"
        }
        profileCombo.repaint()
    }

    private fun wireListeners() {
        profileCombo.addActionListener {
            if (loadingSettings) return@addActionListener
            val selected = profileCombo.selectedItem as? JasyptSettings.EnvProfile ?: return@addActionListener
            settings.selectProfile(selected.id)
            refreshBadges(selected)
            status.showError("")
            status.setInfo("Profile · ${selected.name}")
        }

        addProfileBtn.addActionListener { createProfile() }
        editProfileBtn.addActionListener { editCurrentProfile(focusPassword = false) }
        deleteProfileBtn.addActionListener { deleteCurrentProfile() }

        presetBadge.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                editCurrentProfile(focusPassword = false)
            }
        })
        keyStatusBadge.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                editCurrentProfile(focusPassword = true)
            }
        })
    }

    private fun createProfile() {
        val created = JasyptProfileDialog.showCreateDialog(
            project = project,
            settings = settings,
            baseConfig = settings.getActiveProfile().toConfig(),
            selectActive = true,
        ) ?: return
        status.showError("")
        status.setInfo("Created profile · ${created.name}")
    }

    private fun editCurrentProfile(focusPassword: Boolean) {
        val current = settings.getActiveProfile()
        val updated = JasyptProfileDialog.showEditDialog(
            project = project,
            settings = settings,
            profile = current,
            focusPasswordInitially = focusPassword,
        ) ?: return
        status.showError("")
        status.setInfo("Saved profile · ${updated.name}")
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
        status.showError("")
        status.setInfo("Deleted profile · ${current.name}")
    }

    private fun ensureActiveCredentials(): Pair<String, JasyptConfig>? {
        val active = settings.getActiveProfile()
        val existingPassword = settings.getPassword(active.id)
        if (existingPassword.isNotEmpty()) {
            return existingPassword to active.toConfig()
        }
        val updated = JasyptProfileDialog.showEditDialog(
            project = project,
            settings = settings,
            profile = active,
            focusPasswordInitially = true,
            requirePassword = true,
        )
        if (updated == null) {
            status.showError("Secret key required")
            return null
        }
        val password = settings.getPassword(updated.id)
        if (password.isEmpty()) {
            status.showError("Secret key required")
            return null
        }
        return password to updated.toConfig()
    }

    private fun iconButton(icon: javax.swing.Icon, tooltip: String): JButton =
        JButton(icon).apply {
            toolTipText = tooltip
            isFocusable = false
            isBorderPainted = false
            isContentAreaFilled = false
            preferredSize = Dimension(JBUI.scale(24), JBUI.scale(24))
        }

    private fun runSingleEncrypt() {
        val input = singleInput.text
        if (input.isEmpty()) {
            status.showError("Input is empty")
            return
        }
        val (password, config) = ensureActiveCredentials() ?: return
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
        if (input.isEmpty()) {
            status.showError("Input is empty")
            return
        }
        val (password, config) = ensureActiveCredentials() ?: return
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
        if (input.isEmpty()) {
            status.showError("Config input is empty")
            return
        }
        val (password, config) = ensureActiveCredentials() ?: return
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
        if (input.isEmpty()) {
            status.showError("Config input is empty")
            return
        }
        val (password, config) = ensureActiveCredentials() ?: return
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

    private fun copyText(text: String, successMessage: String) {
        if (text.isEmpty()) {
            status.showError("Nothing to copy")
            return
        }
        CopyPasteManager.getInstance().setContents(StringSelection(text))
        status.showError("")
        status.setInfo(successMessage)
    }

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
            " · check key or try 2.x preset"
        } else {
            " · check key or try 3.x preset"
        }
        return (error.message ?: "Decryption failed") + hint
    }

    private companion object {
        const val MODE_SINGLE = "single"
        const val MODE_BATCH = "batch"

        val OK_BG: JBColor = JBColor(0xE8F5E9, 0x223629)
        val WARN_BG: JBColor = JBColor(0xFFF3E0, 0x3D2E1E)
    }
}
