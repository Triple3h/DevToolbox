package com.tripleh.devtoolbox.tools.jasypt

import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.ListSeparator
import com.intellij.openapi.ui.popup.PopupStep
import com.intellij.openapi.ui.popup.util.BaseListPopupStep
import com.intellij.openapi.util.TextRange
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.tripleh.devtoolbox.tools.ui.ToolboxUi
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.datatransfer.StringSelection
import java.awt.event.ActionEvent
import javax.swing.Action
import javax.swing.DefaultComboBoxModel
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel

private const val NOTIFICATION_GROUP_ID = "DevToolbox Jasypt"

private sealed class ProfilePickerEntry {
    data class Existing(
        val profile: JasyptSettings.EnvProfile,
        val hasKey: Boolean,
        val matchedFile: Boolean,
    ) : ProfilePickerEntry()

    object CreateNew : ProfilePickerEntry()
}

/**
 * Resolves the profile for an editor right-click action:
 * - When only 1 profile exists, uses it directly without interrupting the user.
 * - When 2 or more profiles exist, opens a lightweight cursor-anchored list popup with
 *   SpeedSearch, smart default pre-selection (filename match > last right-click profile > active),
 *   and a `+ New Profile...` entry at the bottom.
 *
 * Right-click selections are stored independently via [JasyptSettings.setLastActionProfile]
 * so they never unexpectedly switch the tool window's active profile.
 */
private fun chooseProfileForAction(
    project: Project,
    editor: Editor,
    fileName: String?,
    popupTitle: String,
    requirePassword: Boolean = true,
    onReady: (password: String, config: JasyptConfig, profile: JasyptSettings.EnvProfile) -> Unit,
) {
    val settings = JasyptSettings.getInstance(project)
    val profiles = settings.getProfiles()
    val defaultSelection = JasyptSettings.resolveDefaultActionProfile(
        profiles = profiles,
        fileName = fileName,
        lastActionProfileId = settings.getLastActionProfileId(),
        activeProfileId = settings.getActiveProfile().id,
    )

    if (profiles.size <= 1) {
        val single = profiles.first()
        prepareProfileAndRun(project, settings, single, requirePassword, onReady)
        return
    }

    val entries = mutableListOf<ProfilePickerEntry>()
    profiles.forEach { profile ->
        entries += ProfilePickerEntry.Existing(
            profile = profile,
            hasKey = settings.hasPassword(profile.id),
            matchedFile = defaultSelection.matchedFile && profile.id == defaultSelection.profile.id,
        )
    }
    entries += ProfilePickerEntry.CreateNew

    val defaultIndex = profiles.indexOfFirst { it.id == defaultSelection.profile.id }.coerceAtLeast(0)
    val suggestedNewName = JasyptConfigDetector.extractSpringProfileName(fileName) ?: ""

    val step = object : BaseListPopupStep<ProfilePickerEntry>(popupTitle, entries) {
        init {
            defaultOptionIndex = defaultIndex
        }

        override fun isSpeedSearchEnabled(): Boolean = true

        override fun getTextFor(value: ProfilePickerEntry): String = when (value) {
            is ProfilePickerEntry.Existing -> buildString {
                append(value.profile.name)
                append("  ·  ")
                append(value.profile.toConfig().shortPresetLabel())
                if (value.matchedFile) append("  [matched]")
                if (!value.hasKey) append("  (no key)")
            }
            ProfilePickerEntry.CreateNew -> "New Profile..."
        }

        override fun getIconFor(value: ProfilePickerEntry): Icon = when (value) {
            is ProfilePickerEntry.Existing -> if (value.hasKey) AllIcons.Nodes.Padlock else AllIcons.General.Warning
            ProfilePickerEntry.CreateNew -> AllIcons.General.Add
        }

        override fun getSeparatorAbove(value: ProfilePickerEntry): ListSeparator? =
            if (value is ProfilePickerEntry.CreateNew) ListSeparator() else null

        override fun onChosen(selectedValue: ProfilePickerEntry?, finalChoice: Boolean): PopupStep<*>? {
            if (selectedValue == null) return FINAL_CHOICE
            return doFinalStep {
                if (project.isDisposed || editor.isDisposed) return@doFinalStep
                when (selectedValue) {
                    is ProfilePickerEntry.Existing -> {
                        settings.setLastActionProfile(selectedValue.profile.id)
                        prepareProfileAndRun(project, settings, selectedValue.profile, requirePassword, onReady)
                    }
                    ProfilePickerEntry.CreateNew -> {
                        val created = JasyptProfileDialog.showCreateDialog(
                            project = project,
                            settings = settings,
                            suggestedName = suggestedNewName,
                            baseConfig = settings.getActiveProfile().toConfig(),
                            selectActive = false,
                            requirePassword = requirePassword,
                        ) ?: return@doFinalStep
                        settings.setLastActionProfile(created.id)
                        val password = settings.getPassword(created.id)
                        if (requirePassword && password.isEmpty()) return@doFinalStep
                        onReady(password, created.toConfig(), created)
                    }
                }
            }
        }
    }

    JBPopupFactory.getInstance()
        .createListPopup(step)
        .showInBestPositionFor(editor)
}

private fun prepareProfileAndRun(
    project: Project,
    settings: JasyptSettings,
    profile: JasyptSettings.EnvProfile,
    requirePassword: Boolean,
    onReady: (password: String, config: JasyptConfig, profile: JasyptSettings.EnvProfile) -> Unit,
) {
    if (!requirePassword) {
        onReady(settings.getPassword(profile.id), profile.toConfig(), profile)
        return
    }
    resolvePasswordAndConfig(project, settings, profile) { resolved ->
        if (resolved != null) onReady(resolved.first, resolved.second, resolved.third)
    }
}

/**
 * Resolves a usable password/config without running project scans on the EDT. Config
 * detection runs on a pooled thread, and [onResolved] is always invoked on the EDT.
 */
private fun resolvePasswordAndConfig(
    project: Project,
    settings: JasyptSettings,
    profile: JasyptSettings.EnvProfile,
    onResolved: (Triple<String, JasyptConfig, JasyptSettings.EnvProfile>?) -> Unit,
) {
    val current = settings.findProfileById(profile.id) ?: profile
    val existingPassword = settings.getPassword(current.id)
    if (existingPassword.isNotEmpty()) {
        onResolved(Triple(existingPassword, current.toConfig(), current))
        return
    }
    if (DumbService.isDumb(project)) {
        onResolved(promptForPassword(project, settings, current, detectedConfigOverride = null))
        return
    }
    ApplicationManager.getApplication().executeOnPooledThread {
        val detected = runCatching {
            JasyptConfigDetector.detect(project, current.toConfig(), preferredProfileName = current.name)
        }.getOrNull()
        ApplicationManager.getApplication().invokeLater({
            if (project.isDisposed) return@invokeLater
            var active = settings.findProfileById(current.id) ?: current
            val currentPassword = settings.getPassword(active.id)
            if (currentPassword.isNotEmpty()) {
                onResolved(Triple(currentPassword, active.toConfig(), active))
                return@invokeLater
            }
            var detectedConfigOverride: JasyptConfig? = null
            if (detected != null) {
                if (detected.password != null) {
                    val config = detected.config
                    settings.updateProfile(
                        profileId = active.id,
                        name = active.name,
                        config = config,
                        password = detected.password,
                    )?.let { active = it }
                    notify(project, "Detected config for '${active.name}': ${detected.summary}", NotificationType.INFORMATION)
                    onResolved(Triple(detected.password, config, active))
                    return@invokeLater
                }
                detectedConfigOverride = detected.config
            }
            onResolved(promptForPassword(project, settings, active, detectedConfigOverride))
        }, ModalityState.any())
    }
}

private fun promptForPassword(
    project: Project,
    settings: JasyptSettings,
    profile: JasyptSettings.EnvProfile,
    detectedConfigOverride: JasyptConfig?,
): Triple<String, JasyptConfig, JasyptSettings.EnvProfile>? {
    val updated = JasyptProfileDialog.showEditDialog(
        project = project,
        settings = settings,
        profile = profile,
        initialConfigOverride = detectedConfigOverride,
        focusPasswordInitially = true,
        requirePassword = true,
    ) ?: return null
    val password = settings.getPassword(updated.id)
    if (password.isEmpty()) return null
    return Triple(password, updated.toConfig(), updated)
}

private fun notify(
    project: Project,
    message: String,
    type: NotificationType,
    actions: List<NotificationAction> = emptyList(),
) {
    val group = NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP_ID)
    if (group != null) {
        val notification = group.createNotification(message, type)
        actions.forEach { notification.addAction(it) }
        notification.notify(project)
    } else if (type == NotificationType.ERROR) {
        Messages.showErrorDialog(project, message, "DevToolbox Jasypt")
    } else {
        Messages.showInfoMessage(project, message, "DevToolbox Jasypt")
    }
}

private fun fileFormatFor(fileName: String?): JasyptConfigFileProcessor.Format {
    val ext = fileName?.substringAfterLast('.', "")?.lowercase()
    return when (ext) {
        "yml", "yaml" -> JasyptConfigFileProcessor.Format.YAML
        "properties" -> JasyptConfigFileProcessor.Format.PROPERTIES
        else -> JasyptConfigFileProcessor.Format.AUTO
    }
}

private fun currentLineRange(document: Document, editor: Editor): TextRange {
    val line = document.getLineNumber(editor.caretModel.offset.coerceIn(0, document.textLength))
    return TextRange(document.getLineStartOffset(line), document.getLineEndOffset(line))
}

private fun findWrappedRangeOnLine(
    document: Document,
    editor: Editor,
    config: JasyptConfig,
): TextRange? {
    val lineRange = currentLineRange(document, editor)
    val lineText = document.getText(lineRange)
    if (config.prefix.isEmpty() || config.suffix.isEmpty()) return null
    val regex = Regex("${Regex.escape(config.prefix)}([^\\r\\n]*?)${Regex.escape(config.suffix)}")
    val caretInLine = editor.caretModel.offset - lineRange.startOffset
    val matches = regex.findAll(lineText).toList()
    if (matches.isEmpty()) return null
    val chosen = matches.firstOrNull { caretInLine in it.range.first..(it.range.last + 1) } ?: matches.first()
    return TextRange(lineRange.startOffset + chosen.range.first, lineRange.startOffset + chosen.range.last + 1)
}

private fun isConfigFile(e: AnActionEvent): Boolean {
    val ext = e.getData(CommonDataKeys.VIRTUAL_FILE)?.extension?.lowercase() ?: return false
    return ext == "yml" || ext == "yaml" || ext == "properties"
}

private fun presetMismatchHint(config: JasyptConfig): String =
    if (config.algorithm.uppercase().contains("AES")) {
        "Tip: For jasypt-spring-boot 2.x, try PBEWithMD5AndDES + NoIvGenerator."
    } else {
        "Tip: For jasypt-spring-boot 3.x, try PBEWITHHMACSHA512ANDAES_256 + RandomIvGenerator."
    }

private fun smallIconButton(icon: Icon, tooltip: String): JButton =
    JButton(icon).apply {
        toolTipText = tooltip
        isFocusable = false
        isBorderPainted = false
        isContentAreaFilled = false
        preferredSize = Dimension(JBUI.scale(24), JBUI.scale(24))
    }

private fun configureProfileComboRenderer(
    combo: ComboBox<JasyptSettings.EnvProfile>,
    settings: JasyptSettings,
) {
    combo.renderer = object : ColoredListCellRenderer<JasyptSettings.EnvProfile>() {
        override fun customizeCellRenderer(
            list: JList<out JasyptSettings.EnvProfile>,
            value: JasyptSettings.EnvProfile?,
            index: Int,
            selected: Boolean,
            hasFocus: Boolean,
        ) {
            if (value == null) return
            append(value.name, SimpleTextAttributes.REGULAR_ATTRIBUTES)
            if (!settings.hasPassword(value.id)) {
                append("  (no key)", SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES)
            }
            append("  ·  ${value.toConfig().shortPresetLabel()}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
        }
    }
}

private fun isValidRange(document: Document, start: Int, end: Int): Boolean =
    start >= 0 && end >= start && end <= document.textLength

/**
 * Encrypts the selected text in place as `ENC(...)`, or if nothing is selected,
 * encrypts the scalar value on the current YAML/properties line.
 */
class JasyptEncryptSelectionAction : AnAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = editor != null && editor.document.isWritable
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val fileName = e.getData(CommonDataKeys.VIRTUAL_FILE)?.name
        val format = fileFormatFor(fileName)

        chooseProfileForAction(
            project = project,
            editor = editor,
            fileName = fileName,
            popupTitle = "Encrypt with Profile",
        ) { password, config, profile ->
            executeEncryptSelection(project, editor, format, password, config, profile)
        }
    }

    private fun executeEncryptSelection(
        project: Project,
        editor: Editor,
        format: JasyptConfigFileProcessor.Format,
        password: String,
        config: JasyptConfig,
        profile: JasyptSettings.EnvProfile,
    ) {
        if (project.isDisposed || editor.isDisposed) return
        val document = editor.document
        if (!document.isWritable) {
            notify(project, "File is read-only.", NotificationType.WARNING)
            return
        }

        val selectionModel = editor.selectionModel
        try {
            if (selectionModel.hasSelection()) {
                val selected = selectionModel.selectedText ?: return
                val start = selectionModel.selectionStart
                val end = selectionModel.selectionEnd
                val encrypted = JasyptCrypto.encryptWrapped(selected, password, config)
                if (!isValidRange(document, start, end)) {
                    notify(project, "Document changed; please re-select and try again.", NotificationType.WARNING)
                    return
                }
                WriteCommandAction.runWriteCommandAction(project, "Jasypt Encrypt", null, {
                    document.replaceString(start, end, encrypted)
                })
                notify(project, "Encrypted selection [${profile.name}].", NotificationType.INFORMATION)
            } else {
                val lineRange = currentLineRange(document, editor)
                val lineText = document.getText(lineRange)
                val result = JasyptConfigFileProcessor.encryptSingleLine(lineText, password, config, format)
                when (result.outcome) {
                    JasyptConfigFileProcessor.SingleLineOutcome.ENCRYPTED -> {
                        if (!isValidRange(document, lineRange.startOffset, lineRange.endOffset)) {
                            notify(project, "Document changed; please try again.", NotificationType.WARNING)
                            return
                        }
                        WriteCommandAction.runWriteCommandAction(project, "Jasypt Encrypt Line Value", null, {
                            document.replaceString(lineRange.startOffset, lineRange.endOffset, result.line)
                        })
                        notify(project, "Encrypted line value [${profile.name}].", NotificationType.INFORMATION)
                    }
                    JasyptConfigFileProcessor.SingleLineOutcome.ALREADY_WRAPPED -> {
                        notify(
                            project,
                            "Current line value is already wrapped with ${config.prefix}...${config.suffix}.",
                            NotificationType.INFORMATION,
                        )
                    }
                    JasyptConfigFileProcessor.SingleLineOutcome.NOT_APPLICABLE -> {
                        notify(
                            project,
                            "Select text to encrypt, or place caret on a key/value config line.",
                            NotificationType.WARNING,
                        )
                    }
                    JasyptConfigFileProcessor.SingleLineOutcome.ERROR -> {
                        recoverFromError(
                            project = project,
                            profile = profile,
                            title = "Jasypt Encrypt Failed",
                            message = result.error ?: "Encryption failed.",
                            includePresetHint = false,
                        ) { retryPwd, retryCfg, retryProfile ->
                            executeEncryptSelection(project, editor, format, retryPwd, retryCfg, retryProfile)
                        }
                    }
                }
            }
        } catch (ex: JasyptCryptoException) {
            recoverFromError(
                project = project,
                profile = profile,
                title = "Jasypt Encrypt Failed",
                message = ex.message ?: "Encryption failed.",
                includePresetHint = false,
            ) { retryPwd, retryCfg, retryProfile ->
                executeEncryptSelection(project, editor, format, retryPwd, retryCfg, retryProfile)
            }
        }
    }
}

/**
 * Decrypts the selected ciphertext / `ENC(...)` (or the `ENC(...)` token at/on the current line)
 * and opens a live preview dialog where users can copy, replace in editor, or switch/edit
 * environment profiles in place if the initial environment or key failed.
 */
class JasyptDecryptSelectionAction : AnAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = editor != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val fileName = e.getData(CommonDataKeys.VIRTUAL_FILE)?.name
        val settings = JasyptSettings.getInstance(project)

        chooseProfileForAction(
            project = project,
            editor = editor,
            fileName = fileName,
            popupTitle = "Decrypt with Profile",
            requirePassword = false,
        ) { _, initialConfig, chosenProfile ->
            if (project.isDisposed || editor.isDisposed) return@chooseProfileForAction
            val document = editor.document
            val selectionModel = editor.selectionModel
            val targetRange: TextRange
            val rawText: String

            if (selectionModel.hasSelection()) {
                targetRange = TextRange(selectionModel.selectionStart, selectionModel.selectionEnd)
                rawText = selectionModel.selectedText ?: return@chooseProfileForAction
            } else {
                val found = findWrappedRangeOnLine(document, editor, initialConfig)
                if (found == null) {
                    notify(
                        project,
                        "No ${initialConfig.prefix}...${initialConfig.suffix} found on the current line.",
                        NotificationType.WARNING,
                    )
                    return@chooseProfileForAction
                }
                targetRange = found
                rawText = document.getText(found)
            }

            resolvePasswordAndConfig(project, settings, chosenProfile) { resolved ->
                if (resolved == null) return@resolvePasswordAndConfig
                if (project.isDisposed || editor.isDisposed) return@resolvePasswordAndConfig
                val profile = resolved.third

                val dialog = JasyptDecryptResultDialog(
                    project = project,
                    settings = settings,
                    initialProfile = profile,
                    rawText = rawText,
                    canReplace = document.isWritable,
                    onReplace = { plain, usedProfile ->
                        if (editor.isDisposed || !document.isWritable) {
                            notify(project, "File is read-only.", NotificationType.WARNING)
                            return@JasyptDecryptResultDialog
                        }
                        if (!isValidRange(document, targetRange.startOffset, targetRange.endOffset)) {
                            notify(project, "Document changed; please re-select and try again.", NotificationType.WARNING)
                            return@JasyptDecryptResultDialog
                        }
                        WriteCommandAction.runWriteCommandAction(project, "Jasypt Decrypt", null, {
                            document.replaceString(targetRange.startOffset, targetRange.endOffset, plain)
                        })
                        notify(project, "Replaced in editor [${usedProfile.name}].", NotificationType.INFORMATION)
                    },
                )
                dialog.show()
            }
        }
    }
}

/**
 * Interactive decrypt preview dialog with live environment switching and profile editing.
 * When decryption fails (wrong environment, wrong secret key, or 2.x/3.x mismatch), the dialog
 * stays open in error state so the user can switch environments or edit the key and immediately
 * see the decrypted output without restarting the right-click action.
 */
private class JasyptDecryptResultDialog(
    private val project: Project,
    private val settings: JasyptSettings,
    initialProfile: JasyptSettings.EnvProfile,
    private val rawText: String,
    private val canReplace: Boolean,
    private val onReplace: (plainText: String, usedProfile: JasyptSettings.EnvProfile) -> Unit,
) : DialogWrapper(project, true) {

    private var currentProfile: JasyptSettings.EnvProfile = initialProfile
    private var decryptedPlainText: String? = null
    private var updatingCombo = false

    private val profileCombo = ComboBox<JasyptSettings.EnvProfile>()
    private val editProfileBtn = smallIconButton(AllIcons.Actions.Edit, "Edit selected profile & secret key")
    private val addProfileBtn = smallIconButton(AllIcons.General.Add, "Create new profile")
    private val metaLabel = ToolboxUi.mutedLabel("")
    private val textArea = JBTextArea().apply {
        isEditable = false
        isOpaque = false
        lineWrap = true
        wrapStyleWord = false
        val baseFont = font ?: UIUtil.getLabelFont()
        font = JBUI.Fonts.create("Monospaced", baseFont.size)
        foreground = ToolboxUi.TEXT_PRIMARY
        border = JBUI.Borders.empty(8, 10, 8, 10)
    }

    private lateinit var replaceAction: DialogWrapperAction

    init {
        title = "Jasypt Decrypt"
        setOKButtonText("Copy")
        setCancelButtonText("Close")
        configureProfileComboRenderer(profileCombo, settings)
        init()
        rebuildCombo(selectProfileId = initialProfile.id)
        recomputeDecrypt()
    }

    override fun createCenterPanel(): JComponent {
        val profileActions = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(2), 0)).apply {
            isOpaque = false
            add(editProfileBtn)
            add(addProfileBtn)
        }
        val profileRow = JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(ToolboxUi.mutedLabel("Env"), BorderLayout.WEST)
            add(profileCombo, BorderLayout.CENTER)
            add(profileActions, BorderLayout.EAST)
        }

        val header = JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            isOpaque = false
            add(profileRow, BorderLayout.NORTH)
            add(metaLabel, BorderLayout.SOUTH)
        }

        val scrollPane = ScrollPaneFactory.createScrollPane(textArea, true).apply {
            isOpaque = false
            viewport.isOpaque = false
            border = JBUI.Borders.empty()
            preferredSize = Dimension(JBUI.scale(480), JBUI.scale(110))
        }

        val card = ToolboxUi.CardPanel(
            layout = BorderLayout(),
            fill = ToolboxUi.SURFACE,
            stroke = ToolboxUi.HAIRLINE,
            arc = ToolboxUi.CONTROL_RADIUS,
            padding = JBUI.insets(0),
        ).apply {
            add(scrollPane, BorderLayout.CENTER)
        }

        profileCombo.addActionListener {
            if (updatingCombo) return@addActionListener
            val selected = profileCombo.selectedItem as? JasyptSettings.EnvProfile ?: return@addActionListener
            currentProfile = selected
            settings.setLastActionProfile(selected.id)
            recomputeDecrypt()
        }

        editProfileBtn.addActionListener {
            val updated = JasyptProfileDialog.showEditDialog(
                project = project,
                settings = settings,
                profile = currentProfile,
                focusPasswordInitially = true,
            ) ?: return@addActionListener
            currentProfile = updated
            rebuildCombo(selectProfileId = updated.id)
            recomputeDecrypt()
        }

        addProfileBtn.addActionListener {
            val created = JasyptProfileDialog.showCreateDialog(
                project = project,
                settings = settings,
                baseConfig = currentProfile.toConfig(),
                selectActive = false,
                requirePassword = true,
            ) ?: return@addActionListener
            currentProfile = created
            settings.setLastActionProfile(created.id)
            rebuildCombo(selectProfileId = created.id)
            recomputeDecrypt()
        }

        return JPanel(BorderLayout(0, JBUI.scale(8))).apply {
            add(header, BorderLayout.NORTH)
            add(card, BorderLayout.CENTER)
        }
    }

    override fun createActions(): Array<Action> {
        replaceAction = object : DialogWrapperAction("Replace in Editor") {
            init {
                isEnabled = canReplace && decryptedPlainText != null
            }

            override fun doAction(e: ActionEvent?) {
                val plain = decryptedPlainText ?: return
                onReplace(plain, currentProfile)
                close(NEXT_USER_EXIT_CODE)
            }
        }
        return arrayOf(replaceAction, cancelAction, okAction)
    }

    override fun doOKAction() {
        val plain = decryptedPlainText ?: return
        CopyPasteManager.getInstance().setContents(StringSelection(plain))
        notify(project, "Copied decrypted value [${currentProfile.name}].", NotificationType.INFORMATION)
        super.doOKAction()
    }

    private fun rebuildCombo(selectProfileId: String) {
        updatingCombo = true
        val profiles = settings.getProfiles()
        profileCombo.model = DefaultComboBoxModel(profiles.toTypedArray())
        val selected = profiles.firstOrNull { it.id == selectProfileId } ?: profiles.first()
        currentProfile = selected
        profileCombo.selectedItem = selected
        updatingCombo = false
    }

    private fun recomputeDecrypt() {
        val latest = settings.findProfileById(currentProfile.id) ?: currentProfile
        currentProfile = latest
        val config = latest.toConfig()
        val password = settings.getPassword(latest.id)
        title = "Jasypt Decrypt · ${latest.name}"

        if (password.isEmpty()) {
            decryptedPlainText = null
            metaLabel.text = "${latest.name} · ${config.shortPresetLabel()} · Missing secret key"
            textArea.foreground = ToolboxUi.TEXT_SECONDARY
            textArea.text = "No secret key configured for '${latest.name}'.\n" +
                "Click Edit (✎) to configure a key, or switch environment above."
            textArea.caretPosition = 0
            updateButtonsState()
            return
        }

        try {
            val plain = JasyptCrypto.decrypt(rawText, password, config)
            decryptedPlainText = plain
            metaLabel.text = "${latest.name} · ${config.algorithm} · ${plain.length} chars"
            textArea.foreground = ToolboxUi.TEXT_PRIMARY
            textArea.text = plain
            textArea.caretPosition = 0
        } catch (ex: JasyptCryptoException) {
            decryptedPlainText = null
            metaLabel.text = "${latest.name} · ${config.shortPresetLabel()} · Decryption failed"
            textArea.foreground = ToolboxUi.ERROR_TEXT
            textArea.text = buildString {
                append(ex.message ?: "Decryption failed.")
                append("\n\n")
                append(presetMismatchHint(config))
                append("\nSwitch environment above or click Edit (✎) to adjust the key/preset.")
            }
            textArea.caretPosition = 0
        }
        updateButtonsState()
    }

    private fun updateButtonsState() {
        val ok = decryptedPlainText != null
        isOKActionEnabled = ok
        if (::replaceAction.isInitialized) {
            replaceAction.isEnabled = canReplace && ok
        }
    }
}

/**
 * Recovery dialog shown when an editor encrypt or batch operation fails (wrong key, wrong
 * environment, or invalid algorithm/generator config). Lets the user switch environment or
 * edit the profile in place and retry immediately without re-selecting text.
 */
private class JasyptActionErrorDialog(
    private val project: Project,
    private val settings: JasyptSettings,
    dialogTitle: String,
    private val errorMessage: String,
    initialProfile: JasyptSettings.EnvProfile,
    private val includePresetHint: Boolean,
) : DialogWrapper(project, true) {

    private var selectedProfile: JasyptSettings.EnvProfile = initialProfile
    private var updatingCombo = false

    private val profileCombo = ComboBox<JasyptSettings.EnvProfile>()
    private val editProfileBtn = smallIconButton(AllIcons.Actions.Edit, "Edit selected profile & secret key")
    private val addProfileBtn = smallIconButton(AllIcons.General.Add, "Create new profile")

    init {
        title = dialogTitle
        setOKButtonText("Retry")
        setCancelButtonText("Cancel")
        configureProfileComboRenderer(profileCombo, settings)
        init()
        rebuildCombo(selectProfileId = initialProfile.id)
    }

    fun getSelectedProfile(): JasyptSettings.EnvProfile =
        settings.findProfileById(selectedProfile.id) ?: selectedProfile

    override fun createCenterPanel(): JComponent {
        val body = buildString {
            append(errorMessage)
            if (includePresetHint) {
                append("\n\n")
                append(presetMismatchHint(selectedProfile.toConfig()))
            }
        }
        val errorArea = JBTextArea(body).apply {
            isEditable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            foreground = ToolboxUi.ERROR_TEXT
            border = JBUI.Borders.empty(8, 10, 8, 10)
            caretPosition = 0
        }

        val scrollPane = ScrollPaneFactory.createScrollPane(errorArea, true).apply {
            isOpaque = false
            viewport.isOpaque = false
            border = JBUI.Borders.empty()
            preferredSize = Dimension(JBUI.scale(460), JBUI.scale(92))
        }

        val errorCard = ToolboxUi.CardPanel(
            layout = BorderLayout(),
            fill = ToolboxUi.SURFACE,
            stroke = ToolboxUi.HAIRLINE,
            arc = ToolboxUi.CONTROL_RADIUS,
            padding = JBUI.insets(0),
        ).apply {
            add(scrollPane, BorderLayout.CENTER)
        }

        val profileActions = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(2), 0)).apply {
            isOpaque = false
            add(editProfileBtn)
            add(addProfileBtn)
        }
        val profileRow = JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(ToolboxUi.mutedLabel("Retry with"), BorderLayout.WEST)
            add(profileCombo, BorderLayout.CENTER)
            add(profileActions, BorderLayout.EAST)
        }

        profileCombo.addActionListener {
            if (updatingCombo) return@addActionListener
            val chosen = profileCombo.selectedItem as? JasyptSettings.EnvProfile ?: return@addActionListener
            selectedProfile = chosen
            settings.setLastActionProfile(chosen.id)
        }

        editProfileBtn.addActionListener {
            val updated = JasyptProfileDialog.showEditDialog(
                project = project,
                settings = settings,
                profile = selectedProfile,
                focusPasswordInitially = true,
            ) ?: return@addActionListener
            selectedProfile = updated
            rebuildCombo(selectProfileId = updated.id)
        }

        addProfileBtn.addActionListener {
            val created = JasyptProfileDialog.showCreateDialog(
                project = project,
                settings = settings,
                baseConfig = selectedProfile.toConfig(),
                selectActive = false,
                requirePassword = true,
            ) ?: return@addActionListener
            selectedProfile = created
            settings.setLastActionProfile(created.id)
            rebuildCombo(selectProfileId = created.id)
        }

        return JPanel(BorderLayout(0, JBUI.scale(10))).apply {
            add(errorCard, BorderLayout.CENTER)
            add(profileRow, BorderLayout.SOUTH)
        }
    }

    private fun rebuildCombo(selectProfileId: String) {
        updatingCombo = true
        val profiles = settings.getProfiles()
        profileCombo.model = DefaultComboBoxModel(profiles.toTypedArray())
        val selected = profiles.firstOrNull { it.id == selectProfileId } ?: profiles.first()
        selectedProfile = selected
        profileCombo.selectedItem = selected
        updatingCombo = false
    }
}

private fun recoverFromError(
    project: Project,
    profile: JasyptSettings.EnvProfile,
    title: String,
    message: String,
    includePresetHint: Boolean,
    onRetry: (password: String, config: JasyptConfig, retryProfile: JasyptSettings.EnvProfile) -> Unit,
) {
    val settings = JasyptSettings.getInstance(project)
    val dialog = JasyptActionErrorDialog(
        project = project,
        settings = settings,
        dialogTitle = title,
        errorMessage = message,
        initialProfile = profile,
        includePresetHint = includePresetHint,
    )
    if (!dialog.showAndGet()) return
    val chosen = dialog.getSelectedProfile()
    settings.setLastActionProfile(chosen.id)
    prepareProfileAndRun(project, settings, chosen, requirePassword = true, onReady = onRetry)
}

/**
 * Batch-decrypts all `ENC(...)` values inside the current editor file (or selection).
 */
class JasyptDecryptFileAction : AnAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = editor != null && editor.document.isWritable
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val fileName = e.getData(CommonDataKeys.VIRTUAL_FILE)?.name

        chooseProfileForAction(
            project = project,
            editor = editor,
            fileName = fileName,
            popupTitle = "Decrypt All with Profile",
        ) { password, config, profile ->
            executeDecryptFile(project, editor, fileName, password, config, profile)
        }
    }

    private fun executeDecryptFile(
        project: Project,
        editor: Editor,
        fileName: String?,
        password: String,
        config: JasyptConfig,
        profile: JasyptSettings.EnvProfile,
    ) {
        if (project.isDisposed || editor.isDisposed) return
        val document = editor.document
        if (!document.isWritable) {
            notify(project, "File is read-only.", NotificationType.WARNING)
            return
        }

        val selectionModel = editor.selectionModel
        val hasSelection = selectionModel.hasSelection()
        val start = selectionModel.selectionStart
        val end = selectionModel.selectionEnd
        val text = if (hasSelection) selectionModel.selectedText ?: return else document.text

        val result = try {
            JasyptConfigFileProcessor.decryptAll(text, password, config)
        } catch (ex: JasyptCryptoException) {
            recoverFromError(
                project = project,
                profile = profile,
                title = "Jasypt Decrypt All Failed",
                message = ex.message ?: "Batch decryption failed.",
                includePresetHint = true,
            ) { retryPwd, retryCfg, retryProfile ->
                executeDecryptFile(project, editor, fileName, retryPwd, retryCfg, retryProfile)
            }
            return
        }

        if (result.processedCount == 0 && result.errors.isEmpty()) {
            notify(project, "No ${config.prefix}...${config.suffix} values found.", NotificationType.INFORMATION)
            return
        }

        if (result.processedCount == 0 && result.errors.isNotEmpty()) {
            recoverFromError(
                project = project,
                profile = profile,
                title = "Jasypt Decrypt All Failed",
                message = "Failed to decrypt ${result.errors.size} value(s) with '${profile.name}':\n${result.errors.first()}",
                includePresetHint = true,
            ) { retryPwd, retryCfg, retryProfile ->
                executeDecryptFile(project, editor, fileName, retryPwd, retryCfg, retryProfile)
            }
            return
        }

        if (hasSelection && !isValidRange(document, start, end)) {
            notify(project, "Document changed; please re-select and try again.", NotificationType.WARNING)
            return
        }
        WriteCommandAction.runWriteCommandAction(project, "Jasypt Decrypt All", null, {
            if (hasSelection) {
                document.replaceString(start, end, result.text)
            } else {
                document.setText(result.text)
            }
        })

        if (result.errors.isEmpty()) {
            notify(project, "Decrypted ${result.processedCount} value(s) [${profile.name}].", NotificationType.INFORMATION)
        } else {
            val msg = "Decrypted ${result.processedCount} value(s) [${profile.name}], " +
                "${result.errors.size} remaining failed: ${result.errors.first()}"
            val retryAction = NotificationAction.createSimpleExpiring("Decrypt Remaining with Another Profile…") {
                if (project.isDisposed || editor.isDisposed) return@createSimpleExpiring
                chooseProfileForAction(
                    project = project,
                    editor = editor,
                    fileName = fileName,
                    popupTitle = "Decrypt Remaining with Profile",
                ) { nextPwd, nextCfg, nextProfile ->
                    executeDecryptFile(project, editor, fileName, nextPwd, nextCfg, nextProfile)
                }
            }
            val editAction = NotificationAction.createSimpleExpiring("Edit '${profile.name}'") {
                if (project.isDisposed) return@createSimpleExpiring
                val settings = JasyptSettings.getInstance(project)
                val latest = settings.findProfileById(profile.id) ?: return@createSimpleExpiring
                JasyptProfileDialog.showEditDialog(project, settings, latest, focusPasswordInitially = true)
            }
            notify(project, msg, NotificationType.WARNING, listOf(retryAction, editAction))
        }
    }
}

/**
 * Batch-encrypts unencrypted scalar values in the selected lines or the current YAML/properties file.
 */
class JasyptEncryptConfigFileAction : AnAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = editor != null && editor.document.isWritable &&
            (isConfigFile(e) || editor.selectionModel.hasSelection())
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val fileName = e.getData(CommonDataKeys.VIRTUAL_FILE)?.name
        val format = fileFormatFor(fileName)

        chooseProfileForAction(
            project = project,
            editor = editor,
            fileName = fileName,
            popupTitle = "Encrypt Config with Profile",
        ) { password, config, profile ->
            executeEncryptFile(project, editor, format, password, config, profile, confirmedWholeFile = false)
        }
    }

    private fun executeEncryptFile(
        project: Project,
        editor: Editor,
        format: JasyptConfigFileProcessor.Format,
        password: String,
        config: JasyptConfig,
        profile: JasyptSettings.EnvProfile,
        confirmedWholeFile: Boolean,
    ) {
        if (project.isDisposed || editor.isDisposed) return
        val document = editor.document
        if (!document.isWritable) {
            notify(project, "File is read-only.", NotificationType.WARNING)
            return
        }

        val selectionModel = editor.selectionModel
        val hasSelection = selectionModel.hasSelection()
        if (!hasSelection && !confirmedWholeFile) {
            val confirm = Messages.showYesNoDialog(
                project,
                "Encrypt all unencrypted scalar values in the entire file with '${profile.name}'?",
                "Jasypt Encrypt Config File",
                Messages.getQuestionIcon(),
            )
            if (confirm != Messages.YES) return
        }

        val start = selectionModel.selectionStart
        val end = selectionModel.selectionEnd
        val text = if (hasSelection) selectionModel.selectedText ?: return else document.text

        val result = try {
            JasyptConfigFileProcessor.encryptConfigValues(text, password, config, format)
        } catch (ex: JasyptCryptoException) {
            recoverFromError(
                project = project,
                profile = profile,
                title = "Jasypt Encrypt Config Failed",
                message = ex.message ?: "Batch encryption failed.",
                includePresetHint = false,
            ) { retryPwd, retryCfg, retryProfile ->
                executeEncryptFile(project, editor, format, retryPwd, retryCfg, retryProfile, confirmedWholeFile = true)
            }
            return
        }

        if (result.processedCount == 0 && result.errors.isNotEmpty()) {
            recoverFromError(
                project = project,
                profile = profile,
                title = "Jasypt Encrypt Config Failed",
                message = "Failed to encrypt ${result.errors.size} value(s) with '${profile.name}':\n${result.errors.first()}",
                includePresetHint = false,
            ) { retryPwd, retryCfg, retryProfile ->
                executeEncryptFile(project, editor, format, retryPwd, retryCfg, retryProfile, confirmedWholeFile = true)
            }
            return
        }

        if (result.processedCount > 0) {
            if (hasSelection && !isValidRange(document, start, end)) {
                notify(project, "Document changed; please re-select and try again.", NotificationType.WARNING)
                return
            }
            WriteCommandAction.runWriteCommandAction(project, "Jasypt Encrypt Config Values", null, {
                if (hasSelection) {
                    document.replaceString(start, end, result.text)
                } else {
                    document.setText(result.text)
                }
            })
        }

        val msg = "Encrypted ${result.processedCount} value(s), skipped ${result.skippedCount} already wrapped [${profile.name}]" +
            (if (result.errors.isNotEmpty()) ", ${result.errors.size} failed: ${result.errors.first()}" else ".")
        val actions = if (result.errors.isNotEmpty()) {
            listOf(
                NotificationAction.createSimpleExpiring("Edit '${profile.name}'") {
                    if (project.isDisposed) return@createSimpleExpiring
                    val settings = JasyptSettings.getInstance(project)
                    val latest = settings.findProfileById(profile.id) ?: return@createSimpleExpiring
                    JasyptProfileDialog.showEditDialog(project, settings, latest, focusPasswordInitially = true)
                }
            )
        } else {
            emptyList()
        }
        notify(
            project,
            msg,
            if (result.errors.isEmpty()) NotificationType.INFORMATION else NotificationType.WARNING,
            actions,
        )
    }
}
