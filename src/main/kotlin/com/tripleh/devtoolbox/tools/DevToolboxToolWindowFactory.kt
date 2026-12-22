package com.tripleh.devtoolbox.tools

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.content.ContentManagerEvent
import com.intellij.ui.content.ContentManagerListener
import com.tripleh.devtoolbox.RestServicesPanel
import com.tripleh.devtoolbox.tools.jasypt.JasyptPanel

/**
 * "Dev Toolbox" tool window: a tabbed panel grouping dev utilities — REST endpoint list and
 * Jasypt encrypt/decrypt tool. The last-selected tab is remembered per-IDE session.
 */
class DevToolboxToolWindowFactory : ToolWindowFactory, DumbAware {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val manager = toolWindow.contentManager

        val restPanel = RestServicesPanel(project)
        val jasyptPanel = JasyptPanel(project)
        val jasyptContent = ContentFactory.getInstance().createContent(jasyptPanel, TAB_JASYPT, false)
        Disposer.register(jasyptContent, jasyptPanel)

        manager.addContent(ContentFactory.getInstance().createContent(restPanel, TAB_REST, false))
        manager.addContent(jasyptContent)

        val remembered = Memory.lastTab
        val index = if (remembered == TAB_JASYPT) 1 else 0
        manager.setSelectedContent(manager.getContent(index)!!)

        manager.addContentManagerListener(object : ContentManagerListener {
            override fun selectionChanged(event: ContentManagerEvent) {
                val name = event.content.displayName
                if (name == TAB_REST || name == TAB_JASYPT) Memory.lastTab = name
            }
        })

        DumbService.getInstance(project).runWhenSmart { restPanel.refresh() }
    }

    private companion object {
        const val TAB_REST = "REST Services"
        const val TAB_JASYPT = "Jasypt"
    }
}

/** Per-IDE (application-level) memory for the active Dev Toolbox tab. */
object Memory {
    var lastTab: String? = null
}
