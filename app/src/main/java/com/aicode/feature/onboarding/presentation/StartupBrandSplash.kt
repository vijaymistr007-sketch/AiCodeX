package com.aicode.feature.onboarding.presentation

import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.aicode.R
import kotlinx.coroutines.delay

@Composable
internal fun StartupBrandSplash(onFinished: () -> Unit) {
    val context = LocalContext.current
    var titleVisible by remember { mutableStateOf(false) }
    val finishCallback = rememberUpdatedState(onFinished)
    val titleCallback = rememberUpdatedState<() -> Unit>({ titleVisible = true })
    val player = remember(context) {
        VideoView(context).apply {
            setOnPreparedListener { mediaPlayer: MediaPlayer ->
                mediaPlayer.isLooping = false
                mediaPlayer.setVolume(0f, 0f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    mediaPlayer.playbackParams = mediaPlayer.playbackParams.setSpeed(1.5f)
                }
                start()
                titleCallback.value.invoke()
            }
            setOnCompletionListener { finishCallback.value.invoke() }
            setOnErrorListener { _, _, _ ->
                finishCallback.value.invoke()
                true
            }
        }
    }
    DisposableEffect(player) {
        player.setVideoURI(Uri.parse("android.resource://${context.packageName}/${R.raw.aicodex_intro}"))
        onDispose { player.stopPlayback() }
    }
    LaunchedEffect(player) {
        delay(4_000L)
        finishCallback.value.invoke()
    }

    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.size(280.dp), contentAlignment = Alignment.Center) {
                AndroidView(factory = { player }, modifier = Modifier.fillMaxSize())
            }
            AnimatedVisibility(
                visible = titleVisible,
                enter = fadeIn(tween(450)) + slideInVertically(tween(450)) { it / 5 }
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        buildAnnotatedString {
                            val brand = stringResource(R.string.app_name)
                            append(brand.dropLast(1))
                            withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)) {
                                append(brand.takeLast(1))
                            }
                        },
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        stringResource(R.string.splash_tagline),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
