package com.aicode.feature.plugin.runtime

import com.aicode.feature.agent.data.local.entity.ChatSessionEntity
import com.aicode.feature.workspace.domain.model.Workspace

internal fun ChatSessionEntity.belongsToPluginWorkspace(workspace: Workspace): Boolean =
    workspaceRef?.let { it == workspace.ref } ?: (
        backendInstanceId == null && workspaceId == null && workspacePath.trimEnd('/') == workspace.path.trimEnd('/')
    )
