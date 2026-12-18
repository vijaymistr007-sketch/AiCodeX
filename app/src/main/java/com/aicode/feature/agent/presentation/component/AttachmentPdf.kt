package com.aicode.feature.agent.presentation.component

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import com.aicode.R
import com.aicode.core.theme.Spacing
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MaxPdfPixels = 2_097_152
private const val MaxPdfEdge = 3072

// Native rendering can outlive cancellation during a resize or a viewer switch.
private val pdfRenderLock = Mutex()

@Composable
internal fun AttachmentPdf(file: File, modifier: Modifier = Modifier) {
    var index by rememberSaveable(file.path) { mutableIntStateOf(0) }
    var count by remember(file) { mutableIntStateOf(0) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var bitmap by remember(file, index, size) { mutableStateOf<Bitmap?>(null) }
    var error by remember(file, index, size) { mutableStateOf<String?>(null) }
    val pageIndex = index
    val viewport = size

    LaunchedEffect(file, pageIndex, viewport) {
        if (viewport.width <= 0 || viewport.height <= 0) return@LaunchedEffect
        try {
            val result = withContext(Dispatchers.IO) {
                pdfRenderLock.withLock {
                    ensureActive()
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                        PdfRenderer(fd).use { renderer ->
                            val total = renderer.pageCount
                            require(total > 0)
                            ensureActive()
                            renderer.openPage(pageIndex).use { page ->
                                total to page.renderPreview(viewport)
                            }
                        }
                    }
                }
            }
            count = result.first
            bitmap = result.second
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            error = "PDF 已加密或访问受限，无法预览。"
        } catch (_: OutOfMemoryError) {
            error = "内存不足，无法预览此页。"
        } catch (_: Exception) {
            error = "无法读取 PDF 页面，请检查文件是否完整。"
        }
    }

    Column(modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxWidth().weight(1f).onSizeChanged { size = it },
            contentAlignment = Alignment.Center
        ) {
            val image = bitmap
            val message = error
            when {
                image != null -> Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = "PDF ${index + 1} / $count",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
                message != null -> Text(message, Modifier.padding(Spacing.sm), color = MaterialTheme.colorScheme.error)
                else -> Text(stringResource(R.string.common_loading))
            }
        }
        val ready = bitmap != null || error != null
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { index = pageIndex - 1 }, enabled = ready && index > 0) {
                Text(stringResource(R.string.common_prev))
            }
            Text(if (count > 0) "${index + 1} / $count" else "— / —", style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { index = pageIndex + 1 }, enabled = ready && index + 1 < count) {
                Text(stringResource(R.string.common_next))
            }
        }
    }
}

private fun PdfRenderer.Page.renderPreview(size: IntSize): Bitmap {
    require(width > 0 && height > 0)
    val scale = minOf(
        size.width.coerceAtMost(MaxPdfEdge).toDouble() / width,
        size.height.coerceAtMost(MaxPdfEdge).toDouble() / height,
        sqrt(MaxPdfPixels.toDouble() / width / height)
    )
    val w = (width * scale).roundToInt().coerceAtLeast(1)
    val h = (height * scale).roundToInt().coerceIn(1, MaxPdfPixels / w)
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.WHITE)
        this@renderPreview.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
    }
}
