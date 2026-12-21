package com.tripleh.devtoolbox

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.ui.ComboBox
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiMethod
import com.intellij.ui.CollectionListModel
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.util.ui.JBUI
import com.tripleh.devtoolbox.extensions.Extensions
import com.tripleh.devtoolbox.tools.ui.StatusPanel
import com.tripleh.devtoolbox.tools.ui.ToolboxUi
import com.tripleh.devtoolbox.utils.findApiSummary
import java.awt.Adjustable
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import java.util.concurrent.atomic.AtomicLong
import javax.swing.AbstractAction
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.ListCellRenderer
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.event.DocumentListener

/**
 * "REST Services" tool window tab styled with a hairline filter card, pill HTTP method
 * badges in a fixed aligned column, subtle rounded row selection, and module badges.
 */
internal class RestServicesPanel(private val project: Project) : JPanel(BorderLayout(0, JBUI.scale(10))) {

    private val generation = AtomicLong()
    private var full: List<EndpointRow> = emptyList()
    private var filteredCount = 0
    private var visibleLimit = INITIAL_LIMIT
    private var updatingFilters = false

    private val searchField = SearchTextField(false).apply {
        textEditor.putClientProperty("JTextField.placeholderText", "Path, method, controller…")
    }
    private val methodFilter = ComboBox<String>()
    private val moduleFilter = ComboBox<String>()
    private val refreshButton: JButton = JButton(AllIcons.Actions.Refresh).apply {
        toolTipText = "Rescan request mappings"
        isFocusable = false
        isBorderPainted = false
        isContentAreaFilled = false
        preferredSize = Dimension(JBUI.scale(28), JBUI.scale(28))
    }
    private val listModel = CollectionListModel<EndpointRow>()
    private val endpointList = JBList(listModel)
    private val status = StatusPanel()

    private val filterChangedListener = object : DocumentListener {
        override fun insertUpdate(e: javax.swing.event.DocumentEvent?) = refilter()
        override fun removeUpdate(e: javax.swing.event.DocumentEvent?) = refilter()
        override fun changedUpdate(e: javax.swing.event.DocumentEvent?) = refilter()
    }

    init {
        border = JBUI.Borders.empty(12)

        searchField.addDocumentListener(filterChangedListener)
        refreshButton.addActionListener { refresh() }

        val searchRow = JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(searchField, BorderLayout.CENTER)
            add(refreshButton, BorderLayout.EAST)
        }

        methodFilter.preferredSize = Dimension(JBUI.scale(148), methodFilter.preferredSize.height)
        methodFilter.addActionListener { if (!updatingFilters) refilter() }
        moduleFilter.addActionListener { if (!updatingFilters) refilter() }

        val filterRow = JPanel(GridBagLayout()).apply { isOpaque = false }
        filterRow.add(
            methodFilter,
            GridBagConstraints().apply {
                fill = GridBagConstraints.HORIZONTAL
                weightx = 0.0
                insets = JBUI.insetsRight(8)
            }
        )
        filterRow.add(
            moduleFilter,
            GridBagConstraints().apply {
                fill = GridBagConstraints.HORIZONTAL
                weightx = 1.0
            }
        )

        val filterCard = ToolboxUi.CardPanel(
            layout = BorderLayout(0, JBUI.scale(8)),
            fill = ToolboxUi.SURFACE,
            stroke = ToolboxUi.HAIRLINE,
            arc = ToolboxUi.CARD_RADIUS,
            padding = JBUI.insets(10),
        ).apply {
            add(searchRow, BorderLayout.NORTH)
            add(filterRow, BorderLayout.SOUTH)
        }
        add(filterCard, BorderLayout.NORTH)

        endpointList.apply {
            isOpaque = false
            cellRenderer = EndpointRenderer()
            fixedCellHeight = JBUI.scale(32)
            emptyText.text = "No request mappings found"
            border = JBUI.Borders.empty(4)
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    if (SwingUtilities.isLeftMouseButton(e) && e.clickCount == 2) navigateToSelection()
                }
            })
            inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "navigate")
            actionMap.put("navigate", object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent?) = navigateToSelection()
            })
        }

        val scrollPane = ScrollPaneFactory.createScrollPane(endpointList, true).apply {
            isOpaque = false
            viewport.isOpaque = false
            border = JBUI.Borders.empty()
            verticalScrollBar.addAdjustmentListener { maybeExpandLimit(it.adjustable) }
        }
        val listCard = ToolboxUi.CardPanel(
            layout = BorderLayout(),
            fill = ToolboxUi.SURFACE,
            stroke = ToolboxUi.HAIRLINE,
            arc = ToolboxUi.CARD_RADIUS,
            padding = JBUI.insets(0),
        ).apply {
            add(scrollPane, BorderLayout.CENTER)
        }
        add(listCard, BorderLayout.CENTER)

        status.setInfo("Scanning request mappings…")
        add(status, BorderLayout.SOUTH)
    }

    /** Rescans all request mappings on a background thread and refreshes the list. */
    fun refresh() {
        val gen = generation.incrementAndGet()
        refreshButton.isEnabled = false
        status.setInfo("Scanning…")
        ApplicationManager.getApplication().executeOnPooledThread {
            val rows: List<EndpointRow> = try {
                ReadAction.compute<List<EndpointRow>, Exception> { collectEndpoints() }
            } catch (e: ProcessCanceledException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            ApplicationManager.getApplication().invokeLater({
                if (project.isDisposed || gen != generation.get()) return@invokeLater
                applyScanResult(rows)
            }, ModalityState.any())
        }
    }

    private fun collectEndpoints(): List<EndpointRow> {
        val rows = mutableListOf<EndpointRow>()
        val seenKeys = HashSet<String>()
        for (contributor in Extensions.getExtensions()) {
            for (name in contributor.getNames(project, false)) {
                for (item in contributor.getItemsByName(name, "", project, false)) {
                    if (item is RequestMappingItem && seenKeys.add(item.deduplicationKey())) {
                        rows += buildRow(item)
                    }
                }
            }
        }
        rows.sortWith(compareBy({ it.path }, { it.method }, { it.location }))
        return rows
    }

    private fun buildRow(item: RequestMappingItem): EndpointRow {
        val name = item.name
        val method = item.requestMethod.ifBlank { name.substringBefore(' ', "") }
        val path = name.substringAfter(' ', name)

        var location = ""
        var summary = ""
        when (val psiElement = item.psiElement) {
            is PsiMethod -> {
                val className = psiElement.containingClass?.name
                location = buildString {
                    if (className != null) append("$className.")
                    append(psiElement.name)
                }
                summary = psiElement.findApiSummary()
            }
            is PsiClass -> location = psiElement.name ?: ""
        }

        var module = ""
        val file = item.psiElement.containingFile?.originalFile?.virtualFile
        if (file != null) {
            val fullName = ProjectRootManager.getInstance(project).fileIndex.getModuleForFile(file)?.name ?: ""
            val parts = fullName.split('.')
            module = if (parts.size >= 2) parts[parts.size - 2] else fullName
        }
        return EndpointRow(item, method, path, location, module, summary)
    }

    private fun applyScanResult(rows: List<EndpointRow>) {
        full = rows
        rebuildMethodFilter()
        rebuildModuleFilter()
        visibleLimit = INITIAL_LIMIT
        refilter()
        refreshButton.isEnabled = true
    }

    private fun rebuildMethodFilter() {
        updatingFilters = true
        val previous = filterKey(methodFilter.selectedItem)
        val items = mutableListOf("All methods (${full.size})")
        full.groupingBy { it.method }.eachCount().toSortedMap().forEach { (method, count) ->
            items += "$method ($count)"
        }
        methodFilter.model = DefaultComboBoxModel(items.toTypedArray())
        methodFilter.selectedItem = items.firstOrNull { filterKey(it) == previous } ?: items.first()
        updatingFilters = false
    }

    private fun rebuildModuleFilter() {
        updatingFilters = true
        val previous = filterKey(moduleFilter.selectedItem)
        val items = mutableListOf("All modules (${full.size})")
        full.filter { it.module.isNotEmpty() }
            .groupingBy { it.module }
            .eachCount()
            .toSortedMap()
            .forEach { (module, count) -> items += "$module ($count)" }
        moduleFilter.model = DefaultComboBoxModel(items.toTypedArray())
        moduleFilter.selectedItem = items.firstOrNull { filterKey(it) == previous } ?: items.first()
        updatingFilters = false
    }

    private fun refilter() {
        val rawQuery = searchField.text.trim()
        val parsedQuery = RequestMappingSearchMatcher.parseQuery(rawQuery)
        val method = selectedFilterValue(methodFilter)
        val module = selectedFilterValue(moduleFilter)

        val filtered = if (parsedQuery.isEmpty) {
            full.filter { row ->
                (method == null || row.method == method) &&
                    (module == null || row.module == module)
            }
        } else {
            full.mapNotNull { row ->
                if (method != null && row.method != method) return@mapNotNull null
                if (module != null && row.module != module) return@mapNotNull null
                val score = RequestMappingSearchMatcher.match(parsedQuery, row.method, row.path, row.location, row.summary)
                    ?: return@mapNotNull null
                score to row
            }.sortedBy { it.first }.map { it.second }
        }
        filteredCount = filtered.size
        listModel.replaceAll(filtered.take(visibleLimit))
        status.setInfo(
            if (filteredCount > visibleLimit) "$visibleLimit of $filteredCount endpoints"
            else "$filteredCount endpoint${if (filteredCount == 1) "" else "s"}"
        )
    }

    private fun selectedFilterValue(comboBox: ComboBox<String>): String? {
        val text = comboBox.selectedItem as? String ?: return null
        if (text.startsWith("All ")) return null
        return text.substringBeforeLast(" (")
    }

    private fun filterKey(selected: Any?): String =
        (selected as? String)?.substringBefore(" (") ?: ""

    private fun navigateToSelection() {
        val row = endpointList.selectedValue ?: return
        if (row.item.canNavigate()) row.item.navigate(true)
    }

    private fun maybeExpandLimit(adjustable: Adjustable) {
        if (filteredCount <= visibleLimit || listModel.size < visibleLimit) return
        if (adjustable.value + adjustable.visibleAmount >= adjustable.maximum - 20) {
            visibleLimit *= 2
            refilter()
        }
    }

    private class EndpointRenderer : JPanel(BorderLayout(JBUI.scale(8), 0)), ListCellRenderer<EndpointRow> {

        private val badgeLabel = JBLabel()
        private val pathLabel = JBLabel()
        private val metaLabel = JBLabel()
        private val moduleBadge = ToolboxUi.PillBadge(
            "",
            bg = ToolboxUi.SURFACE_SUBTLE,
            fg = ToolboxUi.TEXT_MUTED,
            stroke = ToolboxUi.HAIRLINE,
        )
        private var isRowSelected = false

        init {
            isOpaque = false
            border = JBUI.Borders.empty(4, 10, 4, 8)
            pathLabel.font = JBUI.Fonts.create("Monospaced", pathLabel.font.size)
            metaLabel.font = metaLabel.font.deriveFont(metaLabel.font.size2D - 1f)
            metaLabel.foreground = ToolboxUi.TEXT_MUTED

            val left = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(badgeLabel, BorderLayout.WEST)
                add(pathLabel, BorderLayout.CENTER)
            }
            val right = JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                isOpaque = false
                add(metaLabel, BorderLayout.CENTER)
                add(moduleBadge, BorderLayout.EAST)
            }
            add(left, BorderLayout.WEST)
            add(right, BorderLayout.EAST)
        }

        override fun getListCellRendererComponent(
            list: JList<out EndpointRow>,
            value: EndpointRow,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean,
        ): Component {
            isRowSelected = isSelected
            badgeLabel.icon = MethodBadgeIcon(value.method)
            badgeLabel.verticalAlignment = SwingConstants.CENTER

            pathLabel.text = value.path
            pathLabel.foreground = ToolboxUi.TEXT_PRIMARY

            metaLabel.text = buildString {
                if (value.summary.isNotEmpty()) append(value.summary)
                if (value.summary.isNotEmpty() && value.location.isNotEmpty()) append(" · ")
                if (value.location.isNotEmpty()) append(value.location)
            }

            if (value.module.isNotEmpty()) {
                moduleBadge.isVisible = true
                moduleBadge.text = value.module
            } else {
                moduleBadge.isVisible = false
            }

            toolTipText = buildString {
                append("${value.method} ${value.path}")
                if (value.location.isNotEmpty()) append("  —  ${value.location}")
                if (value.module.isNotEmpty()) append("  [${value.module}]")
            }
            return this
        }

        override fun paintComponent(g: Graphics) {
            if (isRowSelected) {
                val g2 = g.create() as Graphics2D
                try {
                    ToolboxUi.configureHints(g2)
                    val shape = RoundRectangle2D.Float(
                        JBUI.scale(2).toFloat(),
                        JBUI.scale(1).toFloat(),
                        (width - JBUI.scale(4)).toFloat(),
                        (height - JBUI.scale(2)).toFloat(),
                        JBUI.scale(6).toFloat(),
                        JBUI.scale(6).toFloat(),
                    )
                    g2.color = ToolboxUi.ROW_SELECTED
                    g2.fill(shape)
                } finally {
                    g2.dispose()
                }
            }
            super.paintComponent(g)
        }
    }

    internal data class EndpointRow(
        val item: RequestMappingItem,
        val method: String,
        val path: String,
        val location: String,
        val module: String,
        val summary: String,
    )

    private companion object {
        const val INITIAL_LIMIT = 200
    }
}
