package com.tripleh.devtoolbox.tools.jasypt

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.TextRange
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.tripleh.devtoolbox.tools.ui.ToolboxUi
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.datatransfer.StringSelection
import java.awt.event.ActionEvent
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.JPanel

private const val NOTIFICATION_GROUP_ID = "DevToolbox Jasypt"

private fun ensurePasswordAndConfig(e: AnActionEvent, project: Project): Triple<String, JasyptConfig, JasyptSettings.EnvProfile>? {
    val settings = JasyptSettings.getInstance(project)
    val fileName = e.getData(CommonDataKeys.VIRTUAL_FILE)?.name
    val envName = JasyptConfigDetector.extractSpringProfileName(fileName)
    val matchedProfile = envName?.let { settings.findProfileByName(it) }
    val profile = matchedProfile ?: settings.getActiveProfile()

    var password = settings.getPassword(profile.id)
    var config = profile.toConfig()

    if (password.isEmpty() && !DumbService.isDumb(project)) {
        val detected = JasyptConfigDetector.detect(project, config)
        if (detected != null) {
            config = detected.config
            settings.updateConfig(config, profile.id)
            if (detected.password != null) {
                password = detected.password
                settings.setPassword(password, profile.id)
                notify(project, "Detected config for '${profile.name}': ${detected.summary}", NotificationType.INFORMATION)
            }
        }
    }

    if (password.isEmpty()) {
        val entered = Messages.showPasswordDialog(
            project,
            "Enter Jasypt password for '${profile.name}' (${config.algorithm}):",
            "Jasypt Password",
            Messages.getQuestionIcon(),
            null,
        ) ?: return null
        if (entered.isEmpty()) return null
        password = entered
        settings.setPassword(password, profile.id)
    }

    return Triple(password, config, profile)
}

private fun notify(project: Project, message: String, type: NotificationType) {
    val group = NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP_ID)
    if (group != null) {
        group.createNotification(message, type).notify(project)
    } else if (type == NotificationType.ERROR) {
        Messages.showErrorDialog(project, message, "DevToolbox Jasypt")
    } else {
        Messages.showInfoMessage(project, message, "DevToolbox Jasypt")
    }
}

private fun fileFormatFor(e: AnActionEvent): JasyptConfigFileProcessor.Format {
    val ext = e.getData(CommonDataKeys.VIRTUAL_FILE)?.extension?.lowercase()
    return when (ext) {
        "yml", "yaml" -> JasyptConfigFileProcessor.Format.YAML
        "properties" -> JasyptConfigFileProcessor.Format.PROPERTIES
        else -> JasyptConfigFileProcessor.Format.AUTO
    }
}

private fun currentLineRange(document: Document, editor: Editor): TextRange {
    val line = document.getLineNumber(editor.caretModel.offset)
    return TextRange(document.getLineStartOffset(line), document.getLineEndOffset(line))
}

private fun findWrappedRangeOnLine(
    document: Document,
    editor: Editor,
    config: JasyptConfig,
): TextRange? {
    val lineRange = currentLineRange(document, editor)
    val lineText = document.getText(lineRange)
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
        val document = editor.document
        val (password, config, profile) = ensurePasswordAndConfig(e, project) ?: return

        val selectionModel = editor.selectionModel
        try {
            if (selectionModel.hasSelection()) {
                val selected = selectionModel.selectedText ?: return
                val start = selectionModel.selectionStart
                val end = selectionModel.selectionEnd
                val encrypted = JasyptCrypto.encryptWrapped(selected, password, config)
                WriteCommandAction.runWriteCommandAction(project, "Jasypt Encrypt", null, {
                    document.replaceString(start, end, encrypted)
                })
                notify(project, "Encrypted selection [${profile.name}].", NotificationType.INFORMATION)
            } else {
                val lineRange = currentLineRange(document, editor)
                val lineText = document.getText(lineRange)
                val updated = JasyptConfigFileProcessor.encryptSingleLineOrValue(
                    lineText, password, config, fileFormatFor(e)
                )
                if (updated == null) {
                    notify(project, "Select text to encrypt, or place caret on a key/value config line.", NotificationType.WARNING)
                    return
                }
                WriteCommandAction.runWriteCommandAction(project, "Jasypt Encrypt Line Value", null, {
                    document.replaceString(lineRange.startOffset, lineRange.endOffset, updated)
                })
                notify(project, "Encrypted line value [${profile.name}].", NotificationType.INFORMATION)
            }
        } catch (ex: JasyptCryptoException) {
            notify(project, ex.message ?: "Encryption failed.", NotificationType.ERROR)
        }
    }
}

/**
 * Decrypts the selected ciphertext / `ENC(...)` (or the `ENC(...)` token at/on the current line)
 * and shows the plaintext in a dialog with Copy and optional Replace in Editor actions, so
 * inspecting production secrets never dirties config files by accident.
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
        val document = editor.document
        val (password, config, profile) = ensurePasswordAndConfig(e, project) ?: return

        val selectionModel = editor.selectionModel
        val targetRange: TextRange
        val rawText: String

        if (selectionModel.hasSelection()) {
            targetRange = TextRange(selectionModel.selectionStart, selectionModel.selectionEnd)
            rawText = selectionModel.selectedText ?: return
        } else {
            val found = findWrappedRangeOnLine(document, editor, config)
            if (found == null) {
                notify(project, "No ${config.prefix}...${config.suffix} found on the current line.", NotificationType.WARNING)
                return
            }
            targetRange = found
            rawText = document.getText(found)
        }

        try {
            val plain = JasyptCrypto.decrypt(rawText, password, config)
            val dialog = JasyptDecryptResultDialog(
                project = project,
                profileName = profile.name,
                algorithm = config.algorithm,
                plainText = plain,
                canReplace = document.isWritable,
                onReplace = {
                    if (!document.isWritable) {
                        notify(project, "File is read-only.", NotificationType.WARNING)
                        return@JasyptDecryptResultDialog
                    }
                    WriteCommandAction.runWriteCommandAction(project, "Jasypt Decrypt", null, {
                        document.replaceString(targetRange.startOffset, targetRange.endOffset, plain)
                    })
                    notify(project, "Replaced in editor [${profile.name}].", NotificationType.INFORMATION)
                },
            )
            dialog.show()
        } catch (ex: JasyptCryptoException) {
            val hint = if (config.algorithm.uppercase().contains("AES")) {
                "\nTip: For jasypt-spring-boot 2.x, switch to PBEWithMD5AndDES + NoIvGenerator."
            } else {
                "\nTip: For jasypt-spring-boot 3.x, switch to PBEWITHHMACSHA512ANDAES_256 + RandomIvGenerator."
            }
            notify(project, (ex.message ?: "Decryption failed.") + hint, NotificationType.ERROR)
        }
    }
}

private class JasyptDecryptResultDialog(
    private val project: Project,
    private val profileName: String,
    private val algorithm: String,
    private val plainText: String,
    private val canReplace: Boolean,
    private val onReplace: () -> Unit,
) : DialogWrapper(project, true) {

    init {
        title = "Jasypt Decrypt · $profileName"
        setOKButtonText("Copy")
        setCancelButtonText("Close")
        init()
    }

    override fun createCenterPanel(): JComponent {
        val textArea = JBTextArea(plainText).apply {
            isEditable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = false
            val baseFont = font ?: UIUtil.getLabelFont()
            font = JBUI.Fonts.create("Monospaced", baseFont.size)
            foreground = ToolboxUi.TEXT_PRIMARY
            border = JBUI.Borders.empty(8, 10, 8, 10)
            caretPosition = 0
        }

        val scrollPane = ScrollPaneFactory.createScrollPane(textArea, true).apply {
            isOpaque = false
            viewport.isOpaque = false
            border = JBUI.Borders.empty()
            val lines = plainText.lines().size.coerceIn(2, 12)
            preferredSize = Dimension(JBUI.scale(460), JBUI.scale((lines * 20 + 20).coerceAtLeast(72)))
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

        val meta = ToolboxUi.mutedLabel("$profileName · $algorithm · ${plainText.length} chars")
        return JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            add(meta, BorderLayout.NORTH)
            add(card, BorderLayout.CENTER)
        }
    }

    override fun createActions(): Array<Action> {
        val replaceAction = object : DialogWrapperAction("Replace in Editor") {
            init {
                isEnabled = canReplace
            }

            override fun doAction(e: ActionEvent?) {
                onReplace()
                close(NEXT_USER_EXIT_CODE)
            }
        }
        return arrayOf(replaceAction, cancelAction, okAction)
    }

    override fun doOKAction() {
        CopyPasteManager.getInstance().setContents(StringSelection(plainText))
        notify(project, "Copied decrypted value [$profileName].", NotificationType.INFORMATION)
        super.doOKAction()
    }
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
        val document = editor.document
        val (password, config, profile) = ensurePasswordAndConfig(e, project) ?: return

        val selectionModel = editor.selectionModel
        val hasSelection = selectionModel.hasSelection()
        val text = if (hasSelection) selectionModel.selectedText ?: return else document.text

        val result = JasyptConfigFileProcessor.decryptAll(text, password, config)
        if (result.processedCount == 0 && result.errors.isEmpty()) {
            notify(project, "No ${config.prefix}...${config.suffix} values found.", NotificationType.INFORMATION)
            return
        }
        if (result.processedCount > 0) {
            WriteCommandAction.runWriteCommandAction(project, "Jasypt Decrypt All", null, {
                if (hasSelection) {
                    document.replaceString(selectionModel.selectionStart, selectionModel.selectionEnd, result.text)
                } else {
                    document.setText(result.text)
                }
            })
        }
        val msg = "Decrypted ${result.processedCount} value(s) [${profile.name}]" +
            (if (result.errors.isNotEmpty()) ", ${result.errors.size} failed: ${result.errors.first()}" else ".")
        notify(
            project,
            msg,
            if (result.errors.isEmpty()) NotificationType.INFORMATION else NotificationType.WARNING
        )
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
        val document = editor.document
        val (password, config, profile) = ensurePasswordAndConfig(e, project) ?: return

        val selectionModel = editor.selectionModel
        val hasSelection = selectionModel.hasSelection()
        if (!hasSelection) {
            val confirm = Messages.showYesNoDialog(
                project,
                "Encrypt all unencrypted scalar values in the entire file?",
                "Jasypt Encrypt Config File",
                Messages.getQuestionIcon(),
            )
            if (confirm != Messages.YES) return
        }

        val text = if (hasSelection) selectionModel.selectedText ?: return else document.text
        val result = JasyptConfigFileProcessor.encryptConfigValues(text, password, config, fileFormatFor(e))
        if (result.processedCount > 0) {
            WriteCommandAction.runWriteCommandAction(project, "Jasypt Encrypt Config Values", null, {
                if (hasSelection) {
                    document.replaceString(selectionModel.selectionStart, selectionModel.selectionEnd, result.text)
                } else {
                    document.setText(result.text)
                }
            })
        }
        val msg = "Encrypted ${result.processedCount} value(s), skipped ${result.skippedCount} already wrapped [${profile.name}]" +
            (if (result.errors.isNotEmpty()) ", ${result.errors.size} failed." else ".")
        notify(
            project,
            msg,
            if (result.errors.isEmpty()) NotificationType.INFORMATION else NotificationType.WARNING
        )
    }
}
