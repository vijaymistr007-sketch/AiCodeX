package com.aicode.feature.agent.presentation.component

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image as ComposeImage
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Brand
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.LocalImageViewer
import com.aicode.core.ui.ThumbnailCache
import com.aicode.core.ui.ZoomableImage
import com.aicode.core.ui.decodeSampledBitmap
import com.aicode.core.ui.rememberViewerDecodeSpec
import com.aicode.core.util.ApkInstaller
import com.aicode.feature.agent.domain.container.ExecutionBackendRegistry
import com.aicode.feature.agent.presentation.AIAgentViewModel
import com.aicode.feature.agent.presentation.AgentAttachment
import com.aicode.feature.agent.presentation.AgentUIMessage
import com.aicode.feature.agent.presentation.MessageRole
import com.aicode.feature.agent.presentation.run.codexArtifacts
import com.aicode.feature.agent.presentation.run.revalidateCodexArtifact
import com.aicode.feature.agent.presentation.run.validatedCodexUploadPath
import com.aicode.feature.workspace.domain.FileAccessProvider
import com.aicode.feature.workspace.domain.WorkspacePathMapper
import com.aicode.feature.workspace.presentation.WorkspaceViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.FileText
import compose.icons.feathericons.Image
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 附件缩略图边长：一行一个文件时左侧的小图，够看清是截图还是照片即可。 */
private val AttachmentThumbSize = 44.dp

@Composable
internal fun ChatMessageAttachments(message: AgentUIMessage) {
    Column(Modifier.fillMaxWidth().padding(top = Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        message.attachments.forEach { attachment ->
            key(message.id, attachment) {
                when {
                    attachment.hasExternalSource -> MessageAttachmentRow(attachment)
                    message.role == MessageRole.USER && !attachment.isWorkspaceUpload() ->
                        MessageAttachmentList(listOf(attachment))
                    else -> LocalArtifact(message, attachment)
                }
            }
        }
    }
}

private fun AgentAttachment.isWorkspaceUpload() =
    containerPath.startsWith("${WorkspacePathMapper.CONTAINER_ROOT}/.aicode/attachments/")

@Composable
private fun LocalArtifact(message: AgentUIMessage, attachment: AgentAttachment) {
    val context = LocalContext.current
    // 聊天页位于 NavHost 内，须与 AppNavigation 共用 Activity 级会话和工作区。
    val owner = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<ComponentActivity>().firstOrNull()
    }
    if (owner == null) {
        Text(stringResource(R.string.chat_open_file_unshareable))
        return
    }
    val agent: AIAgentViewModel = hiltViewModel(owner)
    val workspaces: WorkspaceViewModel = hiltViewModel(owner)
    val session by agent.currentSessionState.collectAsStateWithLifecycle()
    val workspace by workspaces.current.collectAsStateWithLifecycle()
    val historyState by agent.messagesState.collectAsStateWithLifecycle()
    val sessionId by agent.currentSessionId.collectAsStateWithLifecycle()
    val external by agent.activeExternalSession.collectAsStateWithLifecycle()
    val selected = session ?: return
    val root = workspace ?: return
    if (external != null || sessionId != selected.id || historyState.sessionId != selected.id || !historyState.loaded) return
    val upload = message.role == MessageRole.USER
    if (!root.available || selected.workspacePath != root.path ||
        (selected.workspaceRef != null && selected.workspaceRef != root.ref)
    ) return
    if (upload && root.backendId != ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID) {
        MessageAttachmentList(listOf(attachment))
        return
    }
    val current: () -> Boolean = {
        val history = agent.messagesState.value
        agent.activeExternalSession.value == null && agent.currentSessionId.value == selected.id &&
            agent.currentSessionState.value?.let {
                it.id == selected.id && it.workspacePath == root.path && (it.workspaceRef == null || it.workspaceRef == root.ref)
            } == true && workspaces.current.value == root && root.available &&
            root.backendId == ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID && history.loaded &&
            history.sessionId == selected.id && history.messages.any {
                it.id == message.id && it.timestamp == message.timestamp && it.attachments == message.attachments && it.role == message.role
            }
    }
    key(selected.id, root.ref, root.path, message.timestamp) {
        if (current()) ArtifactRow(attachment, root.path, message.timestamp, upload, current)
    }
}

private val sensitiveUpload = Regex(
    "credential|secret|password|passwd|token|cookie|keystore|private[-_ ]?key|api[-_ ]?key|access[-_ ]?key|" +
        "id_(rsa|dsa|ecdsa|ed25519)|google-services|service[-_ ]?account|local\\.properties|gradle\\.properties|" +
        "密钥|密码|凭据|私钥|(^|[._ -])(env|netrc|npmrc|pypirc|auth|pem|key|p12|pfx|jks|kdbx|pub|ssh|gpg)([._ -]|$)",
    RegexOption.IGNORE_CASE
)

internal fun validatedArtifact(root: String, item: AgentAttachment, timestamp: Long, upload: Boolean = false): File? = runCatching {
    val file = if (upload) {
        require(item.fileName == item.fileName.trim() && !sensitiveUpload.containsMatchIn(item.fileName))
        require(item.mimeType.length <= 256 && item.mimeType.none { it.isISOControl() })
        checkNotNull(validatedCodexUploadPath(item, root)).toFile()
    } else {
        require(revalidateCodexArtifact(root, item))
        File(item.localPath)
    }
    file.also { require(it.lastModified() <= timestamp) }
}.getOrNull()

private data class ArtifactStamp(val device: Long, val inode: Long, val changed: Long, val modified: java.nio.file.attribute.FileTime)

private fun artifactStamp(file: File): ArtifactStamp {
    val stat = Os.lstat(file.path)
    require(OsConstants.S_ISREG(stat.st_mode) && stat.st_nlink.toLong() == 1L)
    return ArtifactStamp(stat.st_dev, stat.st_ino, stat.st_ctime, Files.getLastModifiedTime(file.toPath(), LinkOption.NOFOLLOW_LINKS))
}

private fun artifactCopy(context: Context, file: File, stamp: ArtifactStamp, size: Long): File {
    val fd = Os.open(file.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK, 0)
    val descriptor = try { ParcelFileDescriptor.dup(fd) } finally { Os.close(fd) }
    return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
        val stat = Os.fstat(descriptor.fileDescriptor)
        require(stat.st_dev == stamp.device && stat.st_ino == stamp.inode && stat.st_size == size && stat.st_nlink.toLong() == 1L)
        require(Os.readlink("/proc/self/fd/${descriptor.fd}") == file.path && artifactStamp(file) == stamp)
        // 授权仅指向独立副本，旧的只读 URI 不能读到同名文件的下一版。
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "artifact-").toFile()
        val copy = File(dir, file.name)
        try {
            copy.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var remaining = size
                while (remaining > 0) {
                    val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                    check(count > 0)
                    output.write(buffer, 0, count)
                    remaining -= count
                }
                check(input.read() == -1 && artifactStamp(file) == stamp)
            }
            copy
        } catch (e: Exception) {
            copy.delete()
            dir.delete()
            throw e
        }
    }
}

internal fun copyLinkedHtml(context: Context, item: AgentAttachment): File {
    require(item.isLocalHtml() && item.sizeBytes in 1L..HtmlPreviewMaxBytes.toLong())
    val file = File(item.localPath)
    return artifactCopy(context, file, artifactStamp(file), item.sizeBytes)
}

internal fun updatedHtmlArtifact(root: String, original: AgentAttachment, timestamp: Long): AgentAttachment? {
    if (!original.isLocalHtml()) return null
    val latest = codexArtifacts("", root, listOf(original.containerPath)).singleOrNull() ?: return null
    if (latest != original.copy(sizeBytes = latest.sizeBytes)) return null
    return latest.takeIf { it.sizeBytes != original.sizeBytes || File(it.localPath).lastModified() > timestamp }
}

@Composable
private fun ArtifactRow(item: AgentAttachment, root: String, timestamp: Long, upload: Boolean, current: () -> Boolean) {
    val context = LocalContext.current
    val directory = if (upload) null else LocalArtifactDirectory.current
    val browser = if (upload) null else LocalArtifactBrowser.current
    var viewing by remember { mutableStateOf(false) }
    var granted by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val html = item.isLocalHtml()
    var updatedHtml by remember { mutableStateOf<AgentAttachment?>(null) }
    var showUpdated by remember { mutableStateOf(false) }
    var stamp by remember { mutableStateOf<ArtifactStamp?>(null) }
    var preview by remember { mutableStateOf<File?>(null) }
    var failed by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun notify(id: Int) = Toast.makeText(context, id, Toast.LENGTH_SHORT).show()
    LaunchedEffect(Unit) {
        val initial = withContext(Dispatchers.IO) {
            runCatching {
                val file = checkNotNull(validatedArtifact(root, item, timestamp, upload))
                val identity = artifactStamp(file)
                val copy = if (item.isImage || (html && item.sizeBytes <= HtmlPreviewMaxBytes)) {
                    artifactCopy(context, file, identity, item.sizeBytes)
                } else null
                identity to copy
            }.getOrNull()
        }
        if (initial == null && html && !upload) {
            updatedHtml = withContext(Dispatchers.IO) { updatedHtmlArtifact(root, item, timestamp) }
        }
        if (current()) {
            stamp = initial?.first
            preview = initial?.second
            failed = initial == null
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(item.mimeType)) { uri ->
        val identity = stamp.takeIf { pending }
        pending = false
        if (uri != null) scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    require(identity != null && current() && uri.scheme == "content" && !uri.authority.isNullOrBlank())
                    require(uri.authority != "${context.packageName}.fileprovider")
                    val uid = android.os.Process.myUid()
                    val provider = checkNotNull(context.packageManager.resolveContentProvider(uri.authority!!, 0))
                    require(checkNotNull(provider.applicationInfo).uid != uid)
                    val permission = context.checkUriPermission(
                        uri, android.os.Process.myPid(), uid, Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    require(permission == android.content.pm.PackageManager.PERMISSION_GRANTED)
                    val file = checkNotNull(validatedArtifact(root, item, timestamp, upload))
                    check(artifactStamp(file) == identity && current())
                    val copy = checkNotNull(preview)
                    check(current() && copy.length() == item.sizeBytes)
                    copy.inputStream().use { input ->
                        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { output ->
                            check(current() && input.copyTo(output) == item.sizeBytes)
                        }
                    }
                }.isSuccess
            }
            notify(if (saved) R.string.editor_save_success else R.string.editor_save_failed)
        }
    }
    fun act(action: ArtifactAction, close: () -> Unit = {}) {
        if (busy || pending || (stamp == null && !failed)) return
        val identity = stamp
        if (identity == null || !current()) {
            notify(R.string.chat_open_file_missing)
            return
        }
        busy = true
        scope.launch {
            try {
                val copy = withContext(Dispatchers.IO) {
                    val file = checkNotNull(validatedArtifact(root, item, timestamp, upload))
                    check(artifactStamp(file) == identity && current())
                    if (action == ArtifactAction.Preview || action == ArtifactAction.External) {
                        preview ?: artifactCopy(context, file, identity, item.sizeBytes)
                    } else null
                }
                check(current())
                if (copy != null) {
                    check(copy.isFile && copy.length() == item.sizeBytes)
                    preview = copy
                }
                when (action) {
                    ArtifactAction.Save -> {
                        pending = true
                        save.launch(item.fileName)
                    }
                    ArtifactAction.Preview -> viewing = true
                    ArtifactAction.Browser -> {
                        check(checkNotNull(browser).invoke(item))
                        close()
                    }
                    ArtifactAction.Directory -> {
                        check(checkNotNull(directory).invoke(item))
                        close()
                    }
                    ArtifactAction.External -> {
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", checkNotNull(copy))
                        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.mimeType)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        try {
                            context.startActivity(intent)
                            granted = true
                        } catch (_: android.content.ActivityNotFoundException) {
                            notify(R.string.chat_open_file_no_app)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                pending = false
                notify(if (action == ArtifactAction.Save) R.string.editor_save_failed else R.string.chat_open_file_unshareable)
            } finally {
                busy = false
            }
        }
    }
    val safe = item.copy(localPath = preview?.path.orEmpty(), containerPath = "")
    DisposableEffect(Unit) {
        onDispose {
            if (!granted) preview?.let { copy ->
                copy.delete()
                copy.parentFile?.delete()
            }
        }
    }
    val actions: @Composable (() -> Unit) -> Unit = { close ->
        ArtifactMenu(html, directory != null, browser != null) { act(it, close) }
    }
    val updated = updatedHtml
    if (updated != null && current()) {
        MessageAttachmentRow(updated, { showUpdated = true }, preview = true)
        TextButton(onClick = { showUpdated = true }) { Text(stringResource(R.string.chat_html_updated)) }
        if (showUpdated) {
            if (updated.sizeBytes <= HtmlPreviewMaxBytes) ChatHtmlViewer(updated) { showUpdated = false }
            else LaunchedEffect(updated) {
                if (browser?.invoke(updated) != true) notify(R.string.chat_html_error)
                showUpdated = false
            }
        }
        return
    }
    if (html && preview != null && item.sizeBytes <= HtmlPreviewMaxBytes) {
        HtmlAttachment(safe, actions) { expand ->
            MessageAttachmentRow(item, { expand() }, preview = true, thumb = safe)
        }
    } else {
        MessageAttachmentRow(item, { act(ArtifactAction.Preview) }, preview = true, thumb = safe)
    }
    if (failed) Text(stringResource(R.string.chat_open_file_missing), style = MaterialTheme.typography.bodySmall)
    if (busy || (stamp == null && !failed)) CircularProgressIndicator(Modifier.size(20.dp))
    val file = preview
    if (viewing && file != null) {
        val close = { viewing = false }
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = close) { Text(stringResource(R.string.common_close)) }
                        Text(item.fileName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        actions(close)
                    }
                    when {
                        item.isImage -> ArtifactImage(file, item.fileName, close)
                        else -> ArtifactContent(file, safe, Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

private enum class ArtifactAction { Preview, Directory, External, Browser, Save }

@Composable
private fun ArtifactMenu(html: Boolean, hasDirectory: Boolean, hasBrowser: Boolean, select: (ArtifactAction) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) { Text(stringResource(R.string.common_more)) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val entries = buildList {
                if (hasDirectory) add(R.string.artifact_directory to ArtifactAction.Directory)
                if (html && hasBrowser) add(R.string.chat_open_browser to ArtifactAction.Browser)
                if (!html) add(R.string.artifact_external to ArtifactAction.External)
                add(R.string.artifact_save_as to ArtifactAction.Save)
            }
            entries.forEach { (label, action) ->
                DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                    expanded = false
                    select(action)
                })
            }
        }
    }
}

@Composable
private fun ArtifactImage(file: File, name: String, close: () -> Unit) {
    val spec = rememberViewerDecodeSpec()
    var loaded by remember(file, spec) { mutableStateOf(false) }
    val bitmap by produceState<ImageBitmap?>(null, file, spec) {
        value = withContext(Dispatchers.IO) {
            runCatching { decodeSampledBitmap(file.path, spec.maxEdge, spec.maxPixels) }.getOrNull()
        }
        loaded = true
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val image = bitmap
        when {
            image != null -> ZoomableImage(image, name, close, Modifier.fillMaxSize())
            loaded -> Text(stringResource(R.string.common_image_load_failed))
            else -> CircularProgressIndicator()
        }
    }
}

/**
 * 已发送 / 已生成附件的列表：**一行一个文件**。
 *
 * 每行是「左侧缩略图（图片放真缩略图，其余按类型给图标）+ 文件名 + 大小 · 容器路径」，
 * 整行可点。不再用横向滚动的方形卡片带：76dp 的格子里文件名必被截断，多个文件还得左右滑，
 * 一行一个才能一眼看清发的是哪几份。
 *
 * 点击语义：图片一律走内置全屏查看器（隐式依赖组合树上层提供 [LocalImageViewer]，聊天区都满足）；
 * 本地 HTML 使用隔离预览，其余非图片用调用方给的 [onClick] —— 工具卡片传的是「系统 app 打开」，本地聊天附件由 ChatMessageAttachments 单独校验。
 */
@Composable
internal fun MessageAttachmentList(
    attachments: List<AgentAttachment>,
    onClick: ((AgentAttachment) -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        attachments.forEach { attachment ->
            if (attachment.isLocalHtml()) {
                androidx.compose.runtime.key(attachment) {
                    HtmlAttachment(attachment) { open ->
                        MessageAttachmentRow(attachment, onClick = { open() }, preview = true)
                    }
                }
            } else {
                MessageAttachmentRow(attachment = attachment, onClick = onClick)
            }
        }
    }
}

@Composable
private fun MessageAttachmentRow(
    attachment: AgentAttachment,
    onClick: ((AgentAttachment) -> Unit)? = null,
    preview: Boolean = false,
    thumb: AgentAttachment = attachment
) {
    val viewer = LocalImageViewer.current
    val externalOpener = LocalAttachmentOpener.current
    val handler: (() -> Unit)? = if (preview && onClick != null) {
        { onClick(attachment) }
    } else if (attachment.hasExternalSource) {
        { externalOpener.open(attachment) }
    } else if (attachment.isImage) {
        { viewer.show(attachment.toViewerRequest()) }
    } else if (onClick != null) {
        { onClick(attachment) }
    } else {
        null
    }
    val fallbackName = stringResource(R.string.common_file)
    val name = attachment.fileName.ifBlank { fallbackName }
    // 读屏与长按提示用：图片是「预览」，其它是「打开」，两者落到的地方不一样。
    val actionLabel = if (attachment.isImage || preview) {
        stringResource(R.string.chat_attachment_preview, name)
    } else {
        stringResource(R.string.chat_attachment_open, name)
    }
    // 次要信息：大小 + 容器路径。路径对「AI 发过来的文件」是关键信息（能直接在终端/编辑器里找到），
    // 整行放不下时靠省略号截断，不换行。
    val meta = remember(attachment.sizeBytes, attachment.containerPath) {
        listOf(formatBytes(attachment.sizeBytes), attachment.containerPath)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
    }
    Surface(
        shape = RoundedCornerShape(Radius.md),
        color = chatMutedSurfaceColor(),
        modifier = Modifier
            .fillMaxWidth()
            // 先裁圆角再挂 clickable：涟漪才会被裁在圆角内，不会溢出成直角方块
            .clip(RoundedCornerShape(Radius.md))
            .then(
                if (handler != null) {
                    Modifier.clickable(onClickLabel = actionLabel, onClick = handler)
                } else {
                    Modifier
                }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            AttachmentThumb(attachment = thumb)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (handler != null) {
                Icon(
                    FeatherIcons.ChevronRight,
                    contentDescription = null,
                    tint = Brand.IconGray,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun AttachmentThumb(attachment: AgentAttachment) {
    Surface(
        shape = RoundedCornerShape(Radius.sm),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.size(AttachmentThumbSize)
    ) {
        if (attachment.isImage) {
            AttachmentImageThumb(attachment = attachment)
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    FeatherIcons.FileText,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun AttachmentImageThumb(attachment: AgentAttachment) {
    // 读盘 + 解码放 IO 线程：以前在 remember 里同步 decodeFile，滚到带图消息时会卡主线程。
    // 外部历史附件本地尚无文件，等用户点击回读后再展示缩略图占位。
    val path = attachment.localPath
    if (path.isBlank()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                FeatherIcons.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
        return
    }
    val bitmap by produceState<ImageBitmap?>(ThumbnailCache.peek(path), path) {
        value = ThumbnailCache.peek(path) ?: withContext(Dispatchers.IO) { ThumbnailCache.load(path) }
    }
    val loaded = bitmap
    if (loaded != null) {
        ComposeImage(
            bitmap = loaded,
            contentDescription = attachment.fileName.ifBlank { stringResource(R.string.common_image_preview) },
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    } else {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                FeatherIcons.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * 打开已发送的非图片附件（用系统 app）。默认空实现，与 `LocalImageViewer` 同一套路 ——
 * 卡片渲染在 `ToolMessageBody` 这类中间层，用 CompositionLocal 避免一路加回调参数、
 * 免去中间层为转发 lambda 改签名。
 */
fun interface AttachmentOpener {
    fun open(attachment: AgentAttachment)
}

internal val LocalAttachmentOpener = staticCompositionLocalOf<AttachmentOpener> { AttachmentOpener { } }

/**
 * 用系统对应 app 打开附件文件（FileProvider 授权 URI）。
 *
 * 卡片记录的 [AgentAttachment.localPath] 不保证仍然有效：远程 SSH 模式下它是 `copyToLocal` 的临时副本
 * （进程重启或系统清缓存后消失），外部本地目录工作区、自定义挂载源的文件又落在 FileProvider 声明的目录树之外。
 * 因此失效时退回 [AgentAttachment.containerPath] 经 [fileAccess] 重取，重取到的路径仍无法授权时
 * 再复制进 cacheDir（已由 cache-path 覆盖）分享。文件确实不存在与最终无法分享分别提示，不再混用一句文案。
 */
internal suspend fun openSentAttachment(
    context: Context,
    attachment: AgentAttachment,
    fileAccess: FileAccessProvider
) {
    val local = withContext(Dispatchers.IO) { resolveLocalFile(attachment, fileAccess) }
    if (local == null) {
        Toast.makeText(context, context.getString(R.string.chat_open_file_missing), Toast.LENGTH_SHORT).show()
        return
    }
    // APK 安装包：统一走 ApkInstaller（含「允许安装未知应用」的授权判定与设置页引导）。
    // 外部本地目录工作区、自定义挂载源的文件不在 FileProvider 目录树内，先拷进 cacheDir 再授权。
    if (isApk(attachment)) {
        val installable = withContext(Dispatchers.IO) {
            if (isShareable(context, local)) local else copyToShareCache(context, local)
        }
        if (installable == null) {
            Toast.makeText(context, context.getString(R.string.chat_open_file_unshareable), Toast.LENGTH_SHORT).show()
            return
        }
        when (ApkInstaller.install(context, installable)) {
            ApkInstaller.Result.STARTED -> Unit
            ApkInstaller.Result.NEED_PERMISSION -> {
                Toast.makeText(context, context.getString(R.string.chat_open_apk_permission), Toast.LENGTH_LONG).show()
                if (!ApkInstaller.openInstallPermissionSettings(context)) {
                    Toast.makeText(context, context.getString(R.string.chat_open_file_no_app), Toast.LENGTH_SHORT).show()
                }
            }
            ApkInstaller.Result.NO_HANDLER ->
                Toast.makeText(context, context.getString(R.string.chat_open_file_no_app), Toast.LENGTH_SHORT).show()
        }
        return
    }
    val shareable = withContext(Dispatchers.IO) {
        if (isShareable(context, local)) local else copyToShareCache(context, local)
    }
    val uri = shareable?.let {
        runCatching { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it) }.getOrNull()
    }
    if (uri == null) {
        Toast.makeText(context, context.getString(R.string.chat_open_file_unshareable), Toast.LENGTH_SHORT).show()
        return
    }
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, attachment.mimeType.ifBlank { "*/*" })
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(context, context.getString(R.string.chat_open_file_no_app), Toast.LENGTH_SHORT).show()
    }
}

/** 卡片记录的宿主路径失效（远程临时副本被清、文件被删或移动）时，退回容器路径重取。 */
private suspend fun resolveLocalFile(attachment: AgentAttachment, fileAccess: FileAccessProvider): File? {
    attachment.localPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }?.let { return it }
    val containerPath = attachment.containerPath
    if (containerPath.isBlank()) return null
    return runCatching { fileAccess.copyToLocal(containerPath) }.getOrNull()?.takeIf { it.isFile }
}

/** 路径落在 FileProvider 声明的目录树内时可直接授权；不能就抛异常，故按能否取到 URI 判定。 */
private fun isShareable(context: Context, file: File): Boolean =
    runCatching { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file) }.isSuccess

/**
 * 把无法直接授权的文件（外部本地目录工作区、自定义挂载源、SD 卡等）复制进 cacheDir 再分享。
 * 目标目录按源路径散列分隔：既避开同名文件互相覆盖，也不把散列值挂进分享出去的文件名。
 */
private fun copyToShareCache(context: Context, source: File): File? = runCatching {
    val dir = File(File(context.cacheDir, SHARE_CACHE_DIR), source.absolutePath.hashCode().toString())
    dir.mkdirs()
    val target = File(dir, source.name.ifBlank { "file" })
    source.copyTo(target, overwrite = true)
    target
}.getOrNull()

private const val SHARE_CACHE_DIR = "sent_files"

private fun isApk(attachment: AgentAttachment): Boolean {
    if (attachment.mimeType.equals("application/vnd.android.package-archive", ignoreCase = true)) return true
    val name = attachment.fileName.lowercase()
    return name.endsWith(".apk") || name.endsWith(".apks") || name.endsWith(".xapk")
}
