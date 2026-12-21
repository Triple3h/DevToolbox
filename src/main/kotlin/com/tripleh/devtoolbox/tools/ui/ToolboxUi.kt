package com.tripleh.devtoolbox.tools.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GridLayout
import java.awt.Insets
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.border.AbstractBorder

/**
 * Shared dark-first, hairline-framed UI primitives styled after Winc and JetBrains New UI.
 * All colors use [JBColor] so light and dark themes stay balanced without custom theme hacks.
 */
object ToolboxUi {

    // Neutral graphite ramp
    val SURFACE: Color = JBColor(0xFFFFFF, 0x26282E)
    val SURFACE_SUBTLE: Color = JBColor(0xF5F6F8, 0x202227)
    val SURFACE_HOVER: Color = JBColor(0xEEF0F3, 0x2E3138)
    val HAIRLINE: Color = JBColor(0xE1E4E8, 0x353841)
    val HAIRLINE_STRONG: Color = JBColor(0xCBD0D8, 0x454A56)

    // Text roles
    val TEXT_PRIMARY: Color get() = UIUtil.getLabelForeground()
    val TEXT_SECONDARY: Color = JBColor(0x5A6070, 0xA8ADB8)
    val TEXT_MUTED: Color = JBColor(0x7A808E, 0x7A808E)

    // Single accent + quiet semantic colors
    val ACCENT: Color = JBColor(0x2F6FED, 0x3B82F6)
    val ACCENT_HOVER: Color = JBColor(0x255FD1, 0x4D90FE)
    val ACCENT_TINT: Color = JBColor(0xEBF2FF, 0x26354D)
    val ACCENT_TEXT: Color = JBColor(0x1E56C5, 0x93B8FF)

    val OK_DOT: Color = JBColor(0x22A055, 0x57B973)
    val WARN_DOT: Color = JBColor(0xD97706, 0xE8A33D)
    val ERROR_TEXT: Color = JBColor(0xC62828, 0xF07B7B)

    // Selection background for list rows (subtle rounded highlight)
    val ROW_SELECTED: Color = JBColor(0xE8F0FE, 0x2A3548)
    val ROW_HOVER: Color = JBColor(0xF3F5F8, 0x292C33)

    val CARD_RADIUS: Int get() = JBUI.scale(10)
    val CONTROL_RADIUS: Int get() = JBUI.scale(7)
    val PILL_RADIUS: Int get() = JBUI.scale(5)

    fun configureHints(g2: Graphics2D) {
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
    }

    fun sectionLabel(text: String): JBLabel = JBLabel(text).apply {
        font = font.deriveFont(Font.BOLD, font.size2D - 1f)
        foreground = TEXT_SECONDARY
    }

    fun mutedLabel(text: String): JBLabel = JBLabel(text).apply {
        font = font.deriveFont(font.size2D - 1f)
        foreground = TEXT_MUTED
    }

    /** Rounded tonal card container with a quiet 1px hairline border. */
    class CardPanel(
        layout: java.awt.LayoutManager = BorderLayout(),
        private val fill: Color = SURFACE,
        private val stroke: Color = HAIRLINE,
        private val arc: Int = CARD_RADIUS,
        padding: Insets = JBUI.insets(12),
    ) : JPanel(layout) {

        init {
            isOpaque = false
            border = BorderFactory.createEmptyBorder(padding.top, padding.left, padding.bottom, padding.right)
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                configureHints(g2)
                val w = width.toFloat()
                val h = height.toFloat()
                val shape = RoundRectangle2D.Float(0.5f, 0.5f, w - 1f, h - 1f, arc.toFloat(), arc.toFloat())
                g2.color = fill
                g2.fill(shape)
                g2.stroke = BasicStroke(1f)
                g2.color = stroke
                g2.draw(shape)
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }
    }

    /** Compact rounded pill badge (e.g. `2.x · MD5/DES` or `[module]`). */
    class PillBadge(
        text: String,
        private var bg: Color = SURFACE_HOVER,
        private var fg: Color = TEXT_SECONDARY,
        private var stroke: Color? = HAIRLINE,
    ) : JBLabel(text) {

        init {
            isOpaque = false
            font = font.deriveFont(Font.BOLD, (font.size2D - 1.5f).coerceAtLeast(10f))
            foreground = fg
            border = JBUI.Borders.empty(2, 7, 2, 7)
        }

        fun updateStyle(text: String, bg: Color, fg: Color, stroke: Color? = null) {
            this.text = text
            this.bg = bg
            this.fg = fg
            this.stroke = stroke
            foreground = fg
            repaint()
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                configureHints(g2)
                val shape = RoundRectangle2D.Float(
                    0.5f, 0.5f, width - 1f, height - 1f,
                    (height * 0.55f), (height * 0.55f)
                )
                g2.color = bg
                g2.fill(shape)
                stroke?.let {
                    g2.stroke = BasicStroke(1f)
                    g2.color = it
                    g2.draw(shape)
                }
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }
    }

    /**
     * Sleek flat rounded button (`PRIMARY`, `SECONDARY`, or `GHOST`) that avoids heavy Swing bevels.
     */
    enum class ButtonVariant { PRIMARY, SECONDARY, GHOST }

    fun button(
        text: String,
        variant: ButtonVariant = ButtonVariant.SECONDARY,
        compact: Boolean = false,
        onClick: (() -> Unit)? = null,
    ): JButton = StyledButton(text, variant, compact).apply {
        if (onClick != null) addActionListener { onClick() }
    }

    private class StyledButton(
        text: String,
        private val variant: ButtonVariant,
        private val compact: Boolean,
    ) : JButton(text) {

        private var hovered = false
        private var pressed = false

        init {
            isOpaque = false
            isContentAreaFilled = false
            isBorderPainted = false
            isFocusPainted = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            val vPad = if (compact) 3 else 5
            val hPad = if (compact) 8 else 12
            border = JBUI.Borders.empty(vPad, hPad, vPad, hPad)
            font = font.deriveFont(
                if (variant == ButtonVariant.PRIMARY) Font.BOLD else Font.PLAIN,
                if (compact) (font.size2D - 1f).coerceAtLeast(11f) else font.size2D
            )
            addMouseListener(object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    hovered = true
                    repaint()
                }
                override fun mouseExited(e: MouseEvent) {
                    hovered = false
                    pressed = false
                    repaint()
                }
                override fun mousePressed(e: MouseEvent) {
                    pressed = true
                    repaint()
                }
                override fun mouseReleased(e: MouseEvent) {
                    pressed = false
                    repaint()
                }
            })
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                configureHints(g2)
                if (!isEnabled) {
                    g2.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.45f)
                }
                val arc = CONTROL_RADIUS.toFloat()
                val shape = RoundRectangle2D.Float(0.5f, 0.5f, width - 1f, height - 1f, arc, arc)

                when (variant) {
                    ButtonVariant.PRIMARY -> {
                        g2.color = when {
                            pressed -> ACCENT_HOVER.darker()
                            hovered -> ACCENT_HOVER
                            else -> ACCENT
                        }
                        g2.fill(shape)
                        foreground = Color.WHITE
                    }
                    ButtonVariant.SECONDARY -> {
                        g2.color = when {
                            pressed -> HAIRLINE
                            hovered -> SURFACE_HOVER
                            else -> SURFACE_SUBTLE
                        }
                        g2.fill(shape)
                        g2.stroke = BasicStroke(1f)
                        g2.color = if (hovered) HAIRLINE_STRONG else HAIRLINE
                        g2.draw(shape)
                        foreground = TEXT_PRIMARY
                    }
                    ButtonVariant.GHOST -> {
                        if (hovered || pressed) {
                            g2.color = if (pressed) HAIRLINE else SURFACE_HOVER
                            g2.fill(shape)
                        }
                        foreground = if (hovered) TEXT_PRIMARY else TEXT_SECONDARY
                    }
                }
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }
    }

    /**
     * Segmented pill switcher used for `Single Value | Config Batch` and `2.x | 3.x` presets.
     */
    class SegmentedSwitch(
        private val items: List<String>,
        initialIndex: Int = 0,
        private val compact: Boolean = false,
        private val onSelect: (Int) -> Unit,
    ) : JPanel(GridLayout(1, items.size, JBUI.scale(2), 0)) {

        var selectedIndex: Int = initialIndex
            private set

        private val buttons = mutableListOf<SegmentButton>()

        init {
            isOpaque = false
            val pad = if (compact) 2 else 3
            border = JBUI.Borders.empty(pad)
            items.forEachIndexed { idx, label ->
                val btn = SegmentButton(label, compact) {
                    if (selectedIndex != idx) {
                        selectedIndex = idx
                        refreshSelection()
                        onSelect(idx)
                    }
                }
                buttons += btn
                add(btn)
            }
            refreshSelection()
        }

        fun setSelectedIndexSilently(index: Int) {
            if (index !in buttons.indices) return
            selectedIndex = index
            refreshSelection()
        }

        private fun refreshSelection() {
            buttons.forEachIndexed { idx, btn -> btn.segmentSelected = (idx == selectedIndex) }
            repaint()
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                configureHints(g2)
                val arc = (CONTROL_RADIUS + JBUI.scale(2)).toFloat()
                val shape = RoundRectangle2D.Float(0.5f, 0.5f, width - 1f, height - 1f, arc, arc)
                g2.color = SURFACE_SUBTLE
                g2.fill(shape)
                g2.stroke = BasicStroke(1f)
                g2.color = HAIRLINE
                g2.draw(shape)
            } finally {
                g2.dispose()
            }
            super.paintComponent(g)
        }

        private class SegmentButton(
            text: String,
            compact: Boolean,
            onClick: () -> Unit,
        ) : JButton(text) {

            private var hovered = false

            var segmentSelected: Boolean = false
                set(value) {
                    field = value
                    isSelected = value
                    repaint()
                }

            init {
                isOpaque = false
                isBorderPainted = false
                isContentAreaFilled = false
                isFocusPainted = false
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                val vPad = if (compact) 3 else 5
                val hPad = if (compact) 8 else 12
                border = JBUI.Borders.empty(vPad, hPad, vPad, hPad)
                val currentFont = font ?: UIUtil.getLabelFont()
                font = currentFont.deriveFont(if (compact) (currentFont.size2D - 1f).coerceAtLeast(11f) else currentFont.size2D)
                addActionListener { onClick() }
                addMouseListener(object : MouseAdapter() {
                    override fun mouseEntered(e: MouseEvent) { hovered = true; repaint() }
                    override fun mouseExited(e: MouseEvent) { hovered = false; repaint() }
                })
            }

            override fun paintComponent(g: Graphics) {
                val g2 = g.create() as Graphics2D
                try {
                    configureHints(g2)
                    val arc = CONTROL_RADIUS.toFloat()
                    val shape = RoundRectangle2D.Float(0.5f, 0.5f, width - 1f, height - 1f, arc, arc)
                    if (segmentSelected) {
                        g2.color = SURFACE
                        g2.fill(shape)
                        g2.stroke = BasicStroke(1f)
                        g2.color = HAIRLINE_STRONG
                        g2.draw(shape)
                    } else if (hovered) {
                        g2.color = SURFACE_HOVER
                        g2.fill(shape)
                    }
                    val currentFont = font ?: UIUtil.getLabelFont()
                    g2.font = currentFont.deriveFont(if (segmentSelected) Font.BOLD else Font.PLAIN)
                    val fg = if (segmentSelected || hovered) TEXT_PRIMARY else TEXT_SECONDARY
                    val fm = g2.fontMetrics
                    val tx = (width - fm.stringWidth(text)) / 2
                    val ty = (height - fm.height) / 2 + fm.ascent
                    g2.color = fg
                    g2.drawString(text, tx, ty)
                } finally {
                    g2.dispose()
                }
            }

            override fun getPreferredSize(): Dimension {
                val currentFont = font ?: UIUtil.getLabelFont()
                val fm = getFontMetrics(currentFont.deriveFont(Font.BOLD))
                val ins = insets
                return Dimension(fm.stringWidth(text) + ins.left + ins.right, fm.height + ins.top + ins.bottom)
            }
        }
    }

    /** Clean rounded hairline border for text inputs, editors, and scroll panes. */
    class RoundedHairlineBorder(
        private val color: Color = HAIRLINE,
        private val arc: Int = CONTROL_RADIUS,
        private val pad: Insets = JBUI.insets(1),
    ) : AbstractBorder() {

        override fun paintBorder(c: Component, g: Graphics, x: Int, y: Int, width: Int, height: Int) {
            val g2 = g.create() as Graphics2D
            try {
                configureHints(g2)
                g2.stroke = BasicStroke(1f)
                g2.color = color
                g2.drawRoundRect(x, y, width - 1, height - 1, arc, arc)
            } finally {
                g2.dispose()
            }
        }

        override fun getBorderInsets(c: Component): Insets = pad
        override fun getBorderInsets(c: Component, insets: Insets): Insets = insets.apply {
            top = pad.top; left = pad.left; bottom = pad.bottom; right = pad.right
        }
    }

    /** Quiet horizontal header bar inside an editor card (`title` on left, ghost actions on right). */
    fun editorCard(title: String, content: JComponent, rightActions: List<JComponent> = emptyList()): CardPanel {
        val header = JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(6, 10, 4, 6)
            add(sectionLabel(title), BorderLayout.WEST)
            if (rightActions.isNotEmpty()) {
                val row = JPanel(FlowLayout(FlowLayout.RIGHT, 2, 0)).apply { isOpaque = false }
                rightActions.forEach { row.add(it) }
                add(row, BorderLayout.EAST)
            }
        }
        val divider = JPanel().apply {
            isOpaque = true
            background = HAIRLINE
            preferredSize = Dimension(1, JBUI.scale(1))
            minimumSize = Dimension(1, JBUI.scale(1))
        }
        val top = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(header, BorderLayout.CENTER)
            add(divider, BorderLayout.SOUTH)
        }
        return CardPanel(
            layout = BorderLayout(),
            fill = SURFACE,
            stroke = HAIRLINE,
            arc = CARD_RADIUS,
            padding = JBUI.insets(0),
        ).apply {
            add(top, BorderLayout.NORTH)
            add(content, BorderLayout.CENTER)
        }
    }

    /** Small circular status indicator dot. */
    class StatusDot(private var color: Color = OK_DOT) : JComponent() {
        init {
            preferredSize = Dimension(JBUI.scale(8), JBUI.scale(8))
            minimumSize = preferredSize
            maximumSize = preferredSize
        }

        fun setColor(color: Color) {
            this.color = color
            repaint()
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                configureHints(g2)
                val d = JBUI.scale(6)
                g2.color = color
                g2.fillOval((width - d) / 2, (height - d) / 2, d, d)
            } finally {
                g2.dispose()
            }
        }
    }
}
