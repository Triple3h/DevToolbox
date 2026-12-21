package com.tripleh.devtoolbox

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.tripleh.devtoolbox.tools.ui.ToolboxUi
import java.awt.Color
import java.awt.Component
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.geom.RoundRectangle2D
import javax.swing.Icon

/**
 * Fixed-width rounded pill badge for HTTP methods (`GET`, `POST`, `PUT`, `DEL`, `PATCH`, …).
 * Tinted translucent background + crisp verb text keeps URL paths aligned in one column.
 */
class MethodBadgeIcon(private val method: String) : Icon {

    override fun paintIcon(c: Component?, g: Graphics?, x: Int, y: Int) {
        val g2 = g?.create() as? Graphics2D ?: return
        try {
            ToolboxUi.configureHints(g2)
            val w = iconWidth.toFloat()
            val h = iconHeight.toFloat()
            val arc = ToolboxUi.PILL_RADIUS.toFloat()
            val style = styleFor(method)

            val shape = RoundRectangle2D.Float(x.toFloat(), y.toFloat(), w, h, arc, arc)
            g2.color = style.background
            g2.fill(shape)

            val label = shortLabel(method)
            val font = Font(Font.SANS_SERIF, Font.BOLD, JBUI.scale(10).coerceAtLeast(9))
            g2.font = font
            val metrics = g2.getFontMetrics(font)
            g2.color = style.foreground
            val tx = x + (iconWidth - metrics.stringWidth(label)) / 2
            val ty = y + (iconHeight - metrics.height) / 2 + metrics.ascent
            g2.drawString(label, tx, ty)
        } finally {
            g2.dispose()
        }
    }

    override fun getIconWidth(): Int = JBUI.scale(44)

    override fun getIconHeight(): Int = JBUI.scale(18)

    data class BadgeStyle(val background: Color, val foreground: Color)

    companion object {
        fun shortLabel(method: String): String = when (val upper = method.uppercase()) {
            "DELETE" -> "DEL"
            "OPTIONS" -> "OPT"
            "" -> "ANY"
            else -> upper.take(5)
        }

        fun styleFor(method: String): BadgeStyle = when (method.uppercase()) {
            "GET" -> BadgeStyle(JBColor(0xE6F4EA, 0x203528), JBColor(0x1E7E34, 0x67C16F))
            "POST" -> BadgeStyle(JBColor(0xE8F0FE, 0x202F47), JBColor(0x1D5BD6, 0x6E9FFF))
            "PUT" -> BadgeStyle(JBColor(0xFEF3C7, 0x3A2E1C), JBColor(0xB45309, 0xF0B254))
            "DELETE" -> BadgeStyle(JBColor(0xFEE2E2, 0x3C2324), JBColor(0xC22D2D, 0xF07B7B))
            "PATCH" -> BadgeStyle(JBColor(0xF3E8FF, 0x2F2640), JBColor(0x6D28D9, 0xB891F0))
            else -> BadgeStyle(JBColor(0xEEF0F3, 0x2F323A), JBColor(0x5A6070, 0x9CA3AF))
        }

        fun colorFor(method: String): Color = styleFor(method).foreground
    }
}
