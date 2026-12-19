package com.aicode.feature.agreement.presentation

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import com.aicode.R
import com.aicode.feature.settings.presentation.component.AppDocumentDialog
import com.aicode.feature.settings.presentation.component.privacyDocument
import com.aicode.feature.settings.presentation.component.termsDocument
import com.aicode.core.theme.semanticColors

@Composable
fun AgreementDialog(onAccept: () -> Unit, onDecline: () -> Unit) {
    var openDocument by remember { mutableStateOf<com.aicode.feature.settings.presentation.component.AppDocument?>(null) }
    val languageTag = LocalConfiguration.current.locales[0].toLanguageTag()
    val linkStyles = TextLinkStyles(
        style = SpanStyle(
            color = MaterialTheme.semanticColors.info,
            textDecoration = TextDecoration.Underline
        )
    )
    val notice = buildAnnotatedString {
        append(stringResource(R.string.agreement_notice_prefix))
        withLink(
            LinkAnnotation.Clickable("terms", linkStyles) {
                openDocument = termsDocument(languageTag)
            }
        ) {
            append(stringResource(R.string.agreement_terms_link))
        }
        append(stringResource(R.string.agreement_notice_conjunction))
        withLink(
            LinkAnnotation.Clickable("privacy", linkStyles) {
                openDocument = privacyDocument(languageTag)
            }
        ) {
            append(stringResource(R.string.agreement_privacy_link))
        }
        append(stringResource(R.string.agreement_notice_suffix))
    }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.agreement_title)) },
        text = {
            Text(
                text = notice,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        confirmButton = {
            TextButton(onClick = onAccept) {
                Text(stringResource(R.string.agreement_accept))
            }
        },
        dismissButton = {
            TextButton(onClick = onDecline) {
                Text(stringResource(R.string.agreement_decline))
            }
        }
    )
    openDocument?.let { document ->
        AppDocumentDialog(
            document = document,
            languageTag = languageTag,
            onNavigate = { openDocument = it },
            onDismiss = { openDocument = null }
        )
    }
}
