package com.tripleh.devtoolbox.tools.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import javax.swing.JButton

class ToolboxUiTest {

    @Test
    fun segmentedSwitchConstructsMeasuresClicksAndPaints() {
        var lastSelected = -1
        val control = ToolboxUi.SegmentedSwitch(
            items = listOf("2.x · MD5/DES", "3.x · AES-256"),
            initialIndex = 0,
            compact = true,
        ) { idx ->
            lastSelected = idx
        }

        assertEquals(0, control.selectedIndex)
        val size = control.preferredSize
        assertTrue(size.width > 0 && size.height > 0)

        control.setSize(size.width, size.height)
        control.doLayout()

        val image = BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            control.paint(g)
        } finally {
            g.dispose()
        }

        val secondButton = control.getComponent(1) as JButton
        secondButton.doClick()
        assertEquals(1, control.selectedIndex)
        assertEquals(1, lastSelected)

        control.setSelectedIndexSilently(0)
        assertEquals(0, control.selectedIndex)
        assertEquals(1, lastSelected)
    }

    @Test
    fun basicPrimitivesConstructWithoutNullPointer() {
        ToolboxUi.sectionLabel("Section")
        ToolboxUi.mutedLabel("Muted")
        ToolboxUi.PillBadge("prod")
        ToolboxUi.button("Encrypt", ToolboxUi.ButtonVariant.PRIMARY, compact = true)
    }
}
