package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aicode.R
import compose.icons.FeatherIcons
import compose.icons.feathericons.Cpu

@Composable
fun ModelLogoIcon(
    modelName: String,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp
) {
    Icon(
        imageVector = FeatherIcons.Cpu,
        contentDescription = stringResource(R.string.provider_model_icon),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.size(size)
    )
}
