package com.tripleh.devtoolbox.tools.ui

import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.JPanel

/**
 * Quiet bottom status bar shared by tool-window panels: small semantic status dot +
 * concise info on the left, optional error message on the right.
 */
class StatusPanel : JPanel(BorderLayout()) {

    private val dot = ToolboxUi.StatusDot(ToolboxUi.OK_DOT)
    private val infoLabel = ToolboxUi.mutedLabel("")
    private val errorLabel = JBLabel("")
    private var error: String? = null

    init {
        isOpaque = false
        border = JBUI.Borders.emptyTop(8)
        errorLabel.font = errorLabel.font.deriveFont(errorLabel.font.size2D - 1f)
        errorLabel.foreground = ToolboxUi.ERROR_TEXT

        val left = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
            isOpaque = false
            add(dot)
            add(infoLabel)
        }
        add(left, BorderLayout.WEST)
        add(errorLabel, BorderLayout.EAST)
        dot.isVisible = false
    }

    fun update(charCount: Int, lineCount: Int, error: String?) {
        infoLabel.text = if (charCount == 0 && lineCount == 0) "" else "$lineCount lines · $charCount chars"
        setErrorState(error)
    }

    fun showError(message: String) {
        setErrorState(message)
    }

    fun setInfo(text: String) {
        infoLabel.text = text
        if (error.isNullOrEmpty()) {
            dot.isVisible = text.isNotEmpty()
            dot.setColor(ToolboxUi.OK_DOT)
        }
    }

    private fun setErrorState(message: String?) {
        val clean = message?.takeIf { it.isNotEmpty() }
        error = clean
        errorLabel.text = clean ?: ""
        if (clean != null) {
            dot.isVisible = true
            dot.setColor(ToolboxUi.ERROR_TEXT)
        } else {
            dot.isVisible = infoLabel.text.isNotEmpty()
            dot.setColor(ToolboxUi.OK_DOT)
        }
    }
}
