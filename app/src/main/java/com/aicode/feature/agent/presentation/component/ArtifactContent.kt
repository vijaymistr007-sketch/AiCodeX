package com.aicode.feature.agent.presentation.component

import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.viewinterop.AndroidView
import com.aicode.core.theme.Spacing
import com.aicode.feature.agent.presentation.AgentAttachment
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ArtifactContent(file: File, attachment: AgentAttachment, modifier: Modifier) {
    val mime = attachment.mimeType
    val name = attachment.fileName
    if (mime == "application/pdf" || name.endsWith(".pdf", true)) {
        AttachmentPdf(file, modifier)
        return
    }
    key(file, name, mime) {
        var failed by remember { mutableStateOf(false) }
        Box(modifier, contentAlignment = Alignment.Center) {
            if (failed) {
                Text("此文件暂时无法预览，可从右上角菜单另存或用其他应用打开。", Modifier.padding(Spacing.lg))
            } else if (mime.startsWith("audio/") || mime.startsWith("video/")) {
                val context = androidx.compose.ui.platform.LocalContext.current
                val player = remember { VideoView(context) }
                DisposableEffect(player) { onDispose { player.stopPlayback() } }
                AndroidView(modifier = Modifier.fillMaxSize(), factory = {
                    player.apply {
                        val controller = MediaController(context)
                        setMediaController(controller)
                        controller.setAnchorView(this)
                        setOnErrorListener { _, _, _ -> failed = true; true }
                        setOnPreparedListener { start(); controller.show() }
                        setVideoPath(file.path)
                    }
                })
            } else {
                var text by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(file) {
                    text = withContext(Dispatchers.IO) { attachmentDocumentText(file, name, mime) }
                    failed = text == null
                }
                val body = text
                if (body == null) CircularProgressIndicator()
                else SelectionContainer(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.lg)) {
                    Text(body.ifEmpty { "空文件" }, style = MaterialTheme.typography.bodyMedium,
                        fontFamily = if (mime.startsWith("text/") || mime == "application/json") FontFamily.Monospace else null)
                }
            }
        }
    }
}
