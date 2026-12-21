package com.tripleh.devtoolbox.contributor

import com.intellij.navigation.ChooseByNameContributor
import com.intellij.navigation.NavigationItem
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiAnnotation
import com.tripleh.devtoolbox.RequestMappingItem
import com.tripleh.devtoolbox.annotations.MappingAnnotation.Companion.mappingAnnotation
import com.tripleh.devtoolbox.annotations.MappingAnnotation.Companion.supportedAnnotations
import com.tripleh.devtoolbox.annotations.jaxrs.JAXRS_PACKAGE_NAME
import com.tripleh.devtoolbox.annotations.micronaut.MICRONAUT_PACKAGE_NAME
import com.tripleh.devtoolbox.annotations.spring.SPRING_PACKAGE_NAME
import com.tripleh.devtoolbox.utils.isMethodAnnotation

abstract class RequestMappingByNameContributor(
    @Volatile private var navigationItems: List<RequestMappingItem> = emptyList()
) : ChooseByNameContributor {

    abstract fun getAnnotationSearchers(annotationName: String, project: Project): Sequence<PsiAnnotation>

    override fun getNames(project: Project, includeNonProjectItems: Boolean): Array<String> {
        val seen = HashSet<String>()
        val collected = supportedAnnotations
            .flatMap { annotation -> findRequestMappingItems(project, annotation) }
            .filter { seen.add(it.deduplicationKey()) }
        navigationItems = collected

        return collected
            .map { it.name }
            .distinct()
            .toTypedArray()
    }

    override fun getItemsByName(name: String, pattern: String, project: Project, includeNonProjectItems: Boolean): Array<NavigationItem> {
        return navigationItems
            .filter { it.name == name }
            .toTypedArray()
    }

    private fun findRequestMappingItems(project: Project, annotationName: String): List<RequestMappingItem> {
        return getAnnotationSearchers(annotationName, project)
            .filter { it.isMethodAnnotation() }
            .filter {
                it.qualifiedName!!.contains(MICRONAUT_PACKAGE_NAME)
                    || it.qualifiedName!!.contains(SPRING_PACKAGE_NAME)
                    || it.qualifiedName!!.contains(JAXRS_PACKAGE_NAME)
            }
            .map { annotation -> mappingAnnotation(annotationName, annotation) }
            .flatMap { mappingAnnotation -> mappingAnnotation.values().asSequence() }
            .toList()
    }
}
