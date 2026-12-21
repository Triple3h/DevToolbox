package com.tripleh.devtoolbox

import com.intellij.ide.util.NavigationItemListCellRenderer
import com.intellij.ide.util.gotoByName.ChooseByNamePopup
import com.intellij.ide.util.treeView.NodeRenderer
import com.intellij.navigation.NavigationItem
import com.intellij.navigation.NavigationItemFileStatus
import com.intellij.openapi.vcs.FileStatus
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.tripleh.devtoolbox.tools.ui.ToolboxUi
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.SwingConstants

/**
 * Renderer for the "Go to Request Mapping" popup and Search Everywhere list.
 *
 * Uses the same fixed-width pill HTTP method badge as the REST Services panel, highlights
 * exact contiguous query matches, and right-aligns a quiet module badge pill so long
 * method names never clip multi-module identifiers.
 */
class RequestMappingItemListCellRenderer : NavigationItemListCellRenderer() {

    override fun getListCellRendererComponent(
        list: JList<*>,
        value: Any?,
        index: Int,
        isSelected: Boolean,
        cellHasFocus: Boolean
    ): Component {
        if (value !is RequestMappingItem) {
            return super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus)
        }
        return renderRequestMappingItem(list, value, index, isSelected)
    }

    private fun renderRequestMappingItem(
        list: JList<*>,
        item: RequestMappingItem,
        index: Int,
        isSelected: Boolean
    ): Component {
        removeAll()
        border = JBUI.Borders.empty(3, 8, 3, 8)

        val rawQuery = item.psiElement.project.getUserData(ChooseByNamePopup.CURRENT_SEARCH_PATTERN) ?: ""
        val parsedQuery = RequestMappingSearchMatcher.parseQuery(rawQuery)
        val moduleLabelText = item.moduleDisplayName()

        val leftRenderer = LeftRenderer(queryTokens = parsedQuery.tokens)
        val leftComponent = leftRenderer.getListCellRendererComponent(list, item, index, isSelected, false)
        val listBg = leftComponent.background
        (leftComponent as JComponent).isOpaque = false
        add(leftComponent, BorderLayout.CENTER)

        background = if (isSelected) UIUtil.getListSelectionBackground(true) else listBg

        if (moduleLabelText.isNotEmpty()) {
            val rightComponent = ToolboxUi.PillBadge(
                moduleLabelText,
                bg = if (isSelected) ToolboxUi.ACCENT_TINT else ToolboxUi.SURFACE_SUBTLE,
                fg = if (isSelected) ToolboxUi.ACCENT_TEXT else ToolboxUi.TEXT_MUTED,
                stroke = if (isSelected) null else ToolboxUi.HAIRLINE,
            ).apply {
                horizontalAlignment = SwingConstants.RIGHT
            }
            add(rightComponent, BorderLayout.EAST)
        }
        return this
    }

    private class LeftRenderer(
        private val queryTokens: List<String>,
    ) : ColoredListCellRenderer<Any>() {

        override fun customizeCellRenderer(
            list: JList<*>,
            value: Any,
            index: Int,
            selected: Boolean,
            hasFocus: Boolean
        ) {
            val item = value as RequestMappingItem
            val presentation = item.presentation

            var nameAttributes = NodeRenderer.getSimpleTextAttributes(presentation)
            val status = NavigationItemFileStatus.get(item as NavigationItem)
            if (status !== FileStatus.NOT_CHANGED) {
                status.color?.let { nameAttributes = SimpleTextAttributes(nameAttributes.style, it) }
            }

            icon = MethodBadgeIcon(item.requestMethod)
            iconTextGap = JBUI.scale(8)

            appendHighlighted(item.urlPath, nameAttributes, selected, queryTokens)

            val location = item.shortLocationString()
            if (location.isNotEmpty()) {
                val locAttr = SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, ToolboxUi.TEXT_MUTED)
                append("   ")
                appendHighlighted(location, locAttr, selected, queryTokens)
            }

            setPaintFocusBorder(false)
            background = if (selected) UIUtil.getListSelectionBackground(true) else UIUtil.getListBackground()
        }
    }
}

private val MATCH_HIGHLIGHT_BG: Color = JBColor(0xDCE8FF, 0x2D4263)
private val MATCH_HIGHLIGHT_BG_SELECTED: Color = JBColor(0xC9DCFC, 0x3A5580)

/**
 * Appends [text] to this component while highlighting case-insensitive contiguous matches
 * for [queryTokens] using a subtle accent tint that stays readable on dark and light themes.
 */
internal fun SimpleColoredComponent.appendHighlighted(
    text: String,
    baseAttr: SimpleTextAttributes,
    selected: Boolean,
    queryTokens: List<String>,
) {
    val ranges = RequestMappingSearchMatcher.highlightRanges(text, queryTokens)
    if (ranges.isEmpty()) {
        append(text, baseAttr)
        return
    }
    val matchAttr = SimpleTextAttributes(
        baseAttr.style or SimpleTextAttributes.STYLE_BOLD,
        if (selected) UIUtil.getListSelectionForeground(true) else ToolboxUi.ACCENT_TEXT,
        if (selected) MATCH_HIGHLIGHT_BG_SELECTED else MATCH_HIGHLIGHT_BG,
    )
    var cursor = 0
    for (range in ranges) {
        if (range.first > cursor) {
            append(text.substring(cursor, range.first), baseAttr)
        }
        val end = (range.last + 1).coerceAtMost(text.length)
        append(text.substring(range.first, end), matchAttr)
        cursor = end
    }
    if (cursor < text.length) {
        append(text.substring(cursor), baseAttr)
    }
}
