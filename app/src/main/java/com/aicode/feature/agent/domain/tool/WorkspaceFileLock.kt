package com.aicode.feature.agent.domain.tool

import com.aicode.feature.agent.domain.container.BackendExecutionContext
import com.aicode.feature.workspace.domain.WorkspacePathMapper

internal fun scopedFileKey(path: String): String {
    val binding = BackendExecutionContext.binding() ?: return path
    val root = WorkspacePathMapper.CONTAINER_ROOT
    val scope = if (path == root || path.startsWith("$root/")) {
        binding.workspace?.ref?.stableKey ?: binding.instanceId
    } else {
        binding.instanceId
    }
    return "${scope.length}:$scope$path"
}
