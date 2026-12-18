package com.aicode.feature.agent.presentation.component

import androidx.compose.runtime.staticCompositionLocalOf
import com.aicode.feature.agent.presentation.AgentAttachment
import com.aicode.feature.workspace.domain.WorkspacePathMapper
import java.io.File

internal val LocalArtifactDirectory = staticCompositionLocalOf<(suspend (AgentAttachment) -> Boolean)?> { null }
internal val LocalArtifactBrowser = staticCompositionLocalOf<(suspend (AgentAttachment) -> Boolean)?> { null }

internal fun artifactDirectories(root: String, item: AgentAttachment): List<String> {
    val base = WorkspacePathMapper.CONTAINER_ROOT
    val path = item.containerPath
    if (root.isBlank() || item.hasExternalSource || !path.startsWith("$base/")) return emptyList()
    val relative = path.removePrefix("$base/")
    val parts = relative.split('/')
    if (parts.any { it.isBlank() || it == "." || it == ".." } || parts.last() != item.fileName ||
        relative.any { it.isISOControl() || it in "\\#%" } || File(root, relative).path != item.localPath
    ) return emptyList()
    return parts.dropLast(1).runningFold(base) { parent, name -> "$parent/$name" }
}

class FileDrawerRequest(
    val directory: String? = null,
    val workspace: com.aicode.feature.workspace.domain.model.WorkspaceRef? = null,
    val session: String? = null
) {
    internal val handled = kotlinx.coroutines.CompletableDeferred<Boolean>()

    internal fun indexIn(nodes: List<com.aicode.feature.agent.presentation.FileTreeNode>): Int =
        nodes.indexOfFirst { it.path == directory && it.isExpanded && !it.hasError }
}
