package com.nuvio.app.features.linkplay

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioSurfaceCard
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.link_play_dialog_hint
import nuvio.composeapp.generated.resources.link_play_dialog_message
import nuvio.composeapp.generated.resources.link_play_dialog_play
import nuvio.composeapp.generated.resources.link_play_dialog_title
import nuvio.composeapp.generated.resources.link_play_error_empty
import nuvio.composeapp.generated.resources.link_play_error_invalid
import nuvio.composeapp.generated.resources.link_play_error_not_found
import nuvio.composeapp.generated.resources.link_play_error_not_video
import nuvio.composeapp.generated.resources.link_play_error_scheme
import nuvio.composeapp.generated.resources.link_play_error_timeout
import nuvio.composeapp.generated.resources.link_play_error_unknown
import nuvio.composeapp.generated.resources.link_play_error_unreachable
import nuvio.composeapp.generated.resources.library_play_from_link_subtitle
import nuvio.composeapp.generated.resources.library_play_from_link_title
import org.jetbrains.compose.resources.stringResource

/** Library entry that opens the "play from link" dialog. */
@Composable
fun PlayFromLinkEntry(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NuvioSurfaceCard(modifier = modifier.clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AddLink,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(26.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.library_play_from_link_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(Res.string.library_play_from_link_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** Paste a link, check it, then hand the resolved stream to the player. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayFromLinkDialog(
    onDismiss: () -> Unit,
    onPlay: (LinkPlaybackTarget) -> Unit,
) {
    var linkText by remember { mutableStateOf("") }
    var isResolving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<LinkPlaybackResult.Failed?>(null) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (isResolving) return
        val rawLink = linkText
        scope.launch {
            isResolving = true
            failure = null
            val result = runCatching { resolveLinkPlayback(rawLink) }
                .getOrElse { error ->
                    LinkPlaybackResult.Failed(LinkPlaybackFailureReason.Unknown, error.message)
                }
            isResolving = false
            when (result) {
                is LinkPlaybackResult.Ready -> {
                    onPlay(result.target)
                    onDismiss()
                }

                is LinkPlaybackResult.Failed -> failure = result
            }
        }
    }

    BasicAlertDialog(onDismissRequest = { if (!isResolving) onDismiss() }) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 440.dp)
                .heightIn(max = 560.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.link_play_dialog_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    IconButton(onClick = onDismiss, enabled = !isResolving) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(Res.string.action_cancel),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Text(
                    text = stringResource(Res.string.link_play_dialog_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedTextField(
                    value = linkText,
                    onValueChange = {
                        linkText = it
                        if (failure != null) failure = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isResolving,
                    placeholder = { Text(stringResource(Res.string.link_play_dialog_hint)) },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )

                val currentFailure = failure
                if (currentFailure != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = failureMessage(currentFailure),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        currentFailure.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, enabled = !isResolving) {
                        Text(stringResource(Res.string.action_cancel))
                    }
                    Button(
                        onClick = { submit() },
                        enabled = !isResolving && linkText.isNotBlank(),
                    ) {
                        if (isResolving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(stringResource(Res.string.link_play_dialog_play))
                    }
                }
            }
        }
    }
}

@Composable
private fun failureMessage(failure: LinkPlaybackResult.Failed): String = when (failure.reason) {
    LinkPlaybackFailureReason.EmptyLink -> stringResource(Res.string.link_play_error_empty)
    LinkPlaybackFailureReason.InvalidLink -> stringResource(Res.string.link_play_error_invalid)
    LinkPlaybackFailureReason.UnsupportedScheme -> stringResource(Res.string.link_play_error_scheme)
    LinkPlaybackFailureReason.Unreachable -> stringResource(Res.string.link_play_error_unreachable)
    LinkPlaybackFailureReason.NotFound -> stringResource(Res.string.link_play_error_not_found)
    LinkPlaybackFailureReason.NotAVideo -> stringResource(Res.string.link_play_error_not_video)
    LinkPlaybackFailureReason.Timeout -> stringResource(Res.string.link_play_error_timeout)
    LinkPlaybackFailureReason.Unknown -> stringResource(Res.string.link_play_error_unknown)
}
