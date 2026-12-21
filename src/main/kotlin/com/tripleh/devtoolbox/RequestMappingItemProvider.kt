package com.tripleh.devtoolbox

import com.intellij.ide.util.gotoByName.ChooseByNameItemProvider
import com.intellij.ide.util.gotoByName.ChooseByNameModelEx
import com.intellij.ide.util.gotoByName.ChooseByNamePopup
import com.intellij.ide.util.gotoByName.ChooseByNameViewModel
import com.intellij.ide.util.gotoByName.ContributorsBasedGotoByModel
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.util.CollectConsumer
import com.intellij.util.Processor
import com.intellij.util.SynchronizedCollectConsumer
import com.intellij.util.indexing.FindSymbolParameters

open class RequestMappingItemProvider : ChooseByNameItemProvider {
    override fun filterElements(
        base: ChooseByNameViewModel,
        pattern: String,
        everywhere: Boolean,
        indicator: ProgressIndicator,
        consumer: Processor<Any>
    ): Boolean {
        val project = base.project
        if (project != null) {
            project.putUserData(ChooseByNamePopup.CURRENT_SEARCH_PATTERN, pattern)
        }
        val query = RequestMappingSearchMatcher.parseQuery(pattern)
        if (query.isEmpty && !base.canShowListForEmptyPattern()) {
            return true
        }

        val searchScope = FindSymbolParameters.searchScopeFor(project, everywhere)
        val parameters = FindSymbolParameters(pattern, pattern, searchScope)

        val candidateNames = collectAllNames(base, indicator, parameters, query)
        indicator.checkCanceled()

        val scored = ArrayList<Pair<RequestMappingSearchMatcher.MatchScore, Any>>()
        val seenKeys = HashSet<String>()
        val model = base.model

        for (name in candidateNames) {
            indicator.checkCanceled()
            val elements = if (model is ContributorsBasedGotoByModel) {
                model.getElementsByName(name, parameters, indicator)
            } else {
                model.getElementsByName(name, everywhere, parameters.completePattern)
            }
            for (element in elements) {
                indicator.checkCanceled()
                if (element is RequestMappingItem) {
                    if (!seenKeys.add(element.deduplicationKey())) continue
                    val location = element.shortLocationString()
                    val score = RequestMappingSearchMatcher.match(query, element.requestMethod, element.urlPath, location)
                    if (score != null) {
                        scored += score to element
                    }
                } else {
                    val (method, path) = splitName(name)
                    val score = RequestMappingSearchMatcher.match(query, method, path)
                    if (score != null) {
                        scored += score to element
                    }
                }
            }
        }

        scored.sortBy { it.first }
        for ((_, item) in scored) {
            indicator.checkCanceled()
            if (!consumer.process(item)) return false
        }
        return true
    }

    override fun filterNames(base: ChooseByNameViewModel, names: Array<String>, pattern: String): List<String> {
        val query = RequestMappingSearchMatcher.parseQuery(pattern)
        return names.filter { name ->
            val (method, path) = splitName(name)
            RequestMappingSearchMatcher.match(query, method, path) != null
        }
    }

    companion object {
        private fun collectAllNames(
            base: ChooseByNameViewModel,
            indicator: ProgressIndicator,
            parameters: FindSymbolParameters,
            query: RequestMappingSearchMatcher.ParsedQuery,
        ): List<String> {
            val namesList = ArrayList<String>()
            val collect: CollectConsumer<String> = SynchronizedCollectConsumer(namesList)
            val model = base.model
            if (model is ChooseByNameModelEx) {
                indicator.checkCanceled()
                model.processNames(
                    { sequence: String? ->
                        indicator.checkCanceled()
                        if (sequence != null) {
                            val (method, _) = splitName(sequence)
                            if (query.method == null || method.equals(query.method, ignoreCase = true)) {
                                collect.consume(sequence)
                            }
                        }
                        true
                    },
                    parameters
                )
            }
            indicator.checkCanceled()
            return namesList
        }

        private fun splitName(name: String): Pair<String, String> {
            val spaceIdx = name.indexOf(' ')
            return if (spaceIdx > 0) {
                name.substring(0, spaceIdx) to name.substring(spaceIdx + 1)
            } else {
                "" to name
            }
        }
    }
}
