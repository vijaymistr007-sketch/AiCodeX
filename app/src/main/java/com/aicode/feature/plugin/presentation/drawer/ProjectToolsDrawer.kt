package com.aicode.feature.plugin.presentation.drawer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import compose.icons.feathericons.BookOpen
import compose.icons.feathericons.GitBranch
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.Cpu
import compose.icons.feathericons.Globe
import compose.icons.feathericons.FileText
import compose.icons.feathericons.Monitor
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import androidx.compose.ui.graphics.vector.ImageVector
import com.aicode.feature.plugin.domain.PluginWorkspaceTool
import com.aicode.feature.workspace.domain.ProjectToolItem
import compose.icons.FeatherIcons
import compose.icons.feathericons.Activity
import compose.icons.feathericons.Code
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Play
import compose.icons.feathericons.Plus
import compose.icons.feathericons.Settings
import compose.icons.feathericons.Smartphone
import compose.icons.feathericons.Terminal
import compose.icons.feathericons.Tool
import compose.icons.feathericons.Trash2

enum class WorkbenchAction { FILES, TERMINAL, GIT, PREVIEW, MCP, SKILLS, AGENTS, PLUGINS }
@Composable
fun ProjectToolsDrawer(
    workspacePath: String,
    tools: List<ProjectToolItem>,
    pluginToolsMap: Map<String, PluginWorkspaceTool>,
    languageTag: String = "zh-CN",
    listState: LazyListState = rememberLazyListState(),
    onOpenToolDetail: (PluginWorkspaceTool, ProjectToolItem?) -> Unit,
    onOpenAllTools: () -> Unit,
    onWorkbenchAction: (WorkbenchAction) -> Unit,
    onOpenMember: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    var instructions by remember(workspacePath) { mutableStateOf(false) }
    if (instructions) ProjectInstructions(workspacePath) { instructions = false }
    Surface(
        modifier = modifier
            .fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = Spacing.md)
        ) {
            // 顶部卡片：当前项目路径与设置按钮
            ProjectHeaderCard(
                workspacePath = workspacePath,
                onOpenSettings = onOpenAllTools
            )

            Spacer(modifier = Modifier.height(Spacing.sm))

            LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            Triple("文件", FeatherIcons.Folder, WorkbenchAction.FILES),
                            Triple("终端", FeatherIcons.Terminal, WorkbenchAction.TERMINAL),
                            Triple("Git", FeatherIcons.GitBranch, WorkbenchAction.GIT),
                            Triple("预览", FeatherIcons.Monitor, WorkbenchAction.PREVIEW)
                        ).forEach { (label, icon, action) ->
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = .09f))
                                .clickable { onWorkbenchAction(action) }.padding(vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
                                Text(label, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
                item { WorkbenchActivity(workspacePath, onOpenMember) }
                item {
                    Text("Codex 工作区", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(4.dp))
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.semanticColors.cardSurface) {
                        Column {
                            WorkbenchRow("子代理", FeatherIcons.Cpu) { onWorkbenchAction(WorkbenchAction.AGENTS) }
                            WorkbenchRow("MCP 服务器", FeatherIcons.Globe) { onWorkbenchAction(WorkbenchAction.MCP) }
                            WorkbenchRow("技能", FeatherIcons.BookOpen) { onWorkbenchAction(WorkbenchAction.SKILLS) }
                            WorkbenchRow("项目指令", FeatherIcons.FileText, "AGENTS.md") { instructions = true }
                        }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("插件工具 · ${tools.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = { onWorkbenchAction(WorkbenchAction.PLUGINS) }) { Text("管理插件") }
                    }
                    WorkbenchRow(if (pluginToolsMap.isEmpty()) "浏览插件" else "添加工具", FeatherIcons.Plus) {
                        if (pluginToolsMap.isEmpty()) onWorkbenchAction(WorkbenchAction.PLUGINS) else onOpenAllTools()
                    }
                }
                items(items = tools, key = { "plugin:${it.toolKey}" }) { item ->
                        val pluginTool = pluginToolsMap[item.toolKey]
                        ToolListItemRow(
                            item = item,
                            available = pluginTool != null,
                            onClick = {
                                if (pluginTool != null) {
                                    onOpenToolDetail(pluginTool, item)
                                }
                            }
                        )
                }
            }
        }
    }
}

@Composable
private fun WorkbenchRow(label: String, icon: ImageVector, detail: String = "", click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = click).padding(horizontal = 14.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(FeatherIcons.ChevronRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 顶部当前项目卡片 */
@Composable
private fun ProjectHeaderCard(
    workspacePath: String,
    onOpenSettings: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md),
        shape = RoundedCornerShape(Radius.mdLarge),
        color = MaterialTheme.semanticColors.cardSurface,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(8.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = FeatherIcons.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(Spacing.sm))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = workspacePath.trimEnd('/').substringAfterLast('/').ifBlank { stringResource(R.string.plugins_current_project) },
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = workspacePath.ifBlank { "尚未选择项目" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = FeatherIcons.Settings,
                    contentDescription = stringResource(R.string.project_tools_all_settings),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/** 单个工具项行 */
@Composable
private fun ToolListItemRow(
    item: ProjectToolItem,
    available: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.mdLarge))
            .clickable(enabled = available, onClick = onClick),
        shape = RoundedCornerShape(Radius.mdLarge),
        color = MaterialTheme.semanticColors.cardSurface,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val iconColor = if (available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(
                        color = iconColor.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = resolveToolIcon(item.icon),
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.width(Spacing.md))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (available) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!available) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.plugin_tool_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (item.description.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = item.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

fun resolveToolIcon(name: String): ImageVector = when (name.lowercase()) {
    "play", "run" -> FeatherIcons.Play
    "hammer", "build" -> FeatherIcons.Tool
    "trash", "clean" -> FeatherIcons.Trash2
    "android", "phone" -> FeatherIcons.Smartphone
    "terminal", "shell" -> FeatherIcons.Terminal
    "code", "format" -> FeatherIcons.Code
    "flask", "test" -> FeatherIcons.Activity
    else -> FeatherIcons.Play
}
