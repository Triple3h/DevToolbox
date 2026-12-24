package com.tripleh.devtoolbox

import com.intellij.navigation.ItemPresentation
import com.intellij.navigation.NavigationItem
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.ThrowableComputable
import com.intellij.pom.Navigatable
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod

class RequestMappingItem(val psiElement: PsiElement, internal val urlPath: String, internal val requestMethod: String) :
    NavigationItem {

    private val navigationElement = psiElement.navigationElement as? Navigatable

    override fun getName(): String = this.requestMethod + " " + this.urlPath

    override fun getPresentation(): ItemPresentation = RequestMappingItemPresentation()

    override fun navigate(requestFocus: Boolean) {
        val target = navigationElement ?: return
        // No read action here: opening a file pumps the EDT while holding any outer read
        // lock, which deadlocks the new locking model (WriteIntentReadAction nested in ReadAction).
        target.navigate(requestFocus)
    }

    override fun canNavigate(): Boolean = ReadAction.compute(ThrowableComputable {
        navigationElement?.canNavigate() ?: false
    })

    override fun canNavigateToSource(): Boolean = true

    internal fun deduplicationKey(): String = ReadAction.compute(ThrowableComputable {
        val filePath = psiElement.containingFile?.originalFile?.virtualFile?.path ?: ""
        val offset = psiElement.textOffset
        "$filePath|$offset|$requestMethod|$urlPath"
    })

    internal fun shortLocationString(): String = ReadAction.compute(ThrowableComputable {
        val fileName = psiElement.containingFile?.name
        when (psiElement) {
            is PsiMethod -> (psiElement.containingClass?.name ?: fileName ?: "unknownFile") + "." + psiElement.name
            is PsiClass -> psiElement.name ?: fileName ?: "unknownFile"
            else -> "unknownLocation"
        }
    })

    internal fun moduleDisplayName(): String = ReadAction.compute(ThrowableComputable {
        val file = psiElement.containingFile?.originalFile?.virtualFile ?: return@ThrowableComputable ""
        val moduleName = ProjectRootManager.getInstance(psiElement.project).fileIndex.getModuleForFile(file)?.name ?: ""
        if (moduleName.isEmpty()) return@ThrowableComputable ""
        val parts = moduleName.split('.')
        if (parts.size >= 2) parts[parts.size - 2] else parts[0]
    })

    override fun toString(): String {
        return "RequestMappingItem(psiElement=$psiElement, urlPath='$urlPath', requestMethod='$requestMethod', navigationElement=$navigationElement)"
    }

    internal inner class RequestMappingItemPresentation : ItemPresentation {

        override fun getPresentableText() = this@RequestMappingItem.requestMethod + " " + this@RequestMappingItem.urlPath

        override fun getLocationString(): String {
            val short = shortLocationString()
            val module = moduleDisplayName()
            return if (module.isNotEmpty()) "$short (${module.uppercase()})" else short
        }

        override fun getIcon(b: Boolean) = RequestMapperIcons.SEARCH
    }
}
