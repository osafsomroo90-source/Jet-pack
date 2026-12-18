package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicNone
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.CopilotMessage
import com.example.session.AccessibilityScreenContext
import com.example.session.JoyrideSessionManager
import com.example.ui.CopilotUiState

@Composable
fun LiveCopilotScreen(
    isSessionActive: Boolean,
    isScreenShareActive: Boolean,
    remainingSeconds: Int,
    latestScreenFrame: Bitmap?,
    accessibilityContext: AccessibilityScreenContext?,
    messages: List<CopilotMessage>,
    copilotState: CopilotUiState,
    isListening: Boolean,
    voiceAmplitude: Float,
    liveTranscript: String,
    autoSpeakReplies: Boolean,
    handsFreeVoiceLoop: Boolean,
    onStartScreenShareSession: () -> Unit,
    onStopSession: () -> Unit,
    onToggleVoice: () -> Unit,
    onToggleHandsFreeLoop: (Boolean) -> Unit,
    onSendPrompt: (String) -> Unit,
    onAskAboutScreen: () -> Unit,
    onToggleAutoSpeak: (Boolean) -> Unit,
    onClearMessages: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier
) {
    var draftPrompt by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, copilotState) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
        ) {
            LiveTelemetryBar(
                isSessionActive = isSessionActive,
                isScreenShareActive = isScreenShareActive,
                remainingSeconds = remainingSeconds,
                latestScreenFrame = latestScreenFrame,
                accessibilityContext = accessibilityContext,
                autoSpeakReplies = autoSpeakReplies,
                hasMessages = messages.isNotEmpty(),
                onStartScreenShareSession = onStartScreenShareSession,
                onStopSession = onStopSession,
                onToggleAutoSpeak = onToggleAutoSpeak,
                onClearMessages = onClearMessages
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (messages.isEmpty() && copilotState is CopilotUiState.Idle) {
                    item {
                        EmptyCopilotState(
                            isScreenShareActive = isScreenShareActive,
                            onPromptChipClick = onSendPrompt,
                            onAskAboutScreen = onAskAboutScreen
                        )
                    }
                }

                items(messages, key = { it.id }) { msg ->
                    CopilotBubble(message = msg)
                }

                when (copilotState) {
                    is CopilotUiState.Loading -> {
                        item {
                            ThinkingBubble()
                        }
                    }
                    is CopilotUiState.Error -> {
                        item {
                            ErrorBanner(
                                message = copilotState.message,
                                onDismiss = onDismissError
                            )
                        }
                    }
                    is CopilotUiState.Idle -> Unit
                }
            }

            AnimatedVisibility(visible = isListening) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = "Listening",
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = liveTranscript.ifBlank {
                                    "Listening… say \"Go back\", \"Scroll down\", \"Tap Settings\", or ask anything"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        LinearProgressIndicator(
                            progress = { voiceAmplitude.coerceIn(0.12f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50)),
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }

            CopilotInputDock(
                draftPrompt = draftPrompt,
                isListening = isListening,
                handsFreeVoiceLoop = handsFreeVoiceLoop,
                isBusy = copilotState is CopilotUiState.Loading,
                onDraftChange = { draftPrompt = it },
                onToggleVoice = onToggleVoice,
                onToggleHandsFreeLoop = onToggleHandsFreeLoop,
                onAskAboutScreen = onAskAboutScreen,
                onSendPrompt = onSendPrompt,
                onSend = {
                    val toSend = draftPrompt.trim()
                    if (toSend.isNotEmpty()) {
                        draftPrompt = ""
                        onSendPrompt(toSend)
                    }
                }
            )
        }
    }
}

@Composable
private fun LiveTelemetryBar(
    isSessionActive: Boolean,
    isScreenShareActive: Boolean,
    remainingSeconds: Int,
    latestScreenFrame: Bitmap?,
    accessibilityContext: AccessibilityScreenContext?,
    autoSpeakReplies: Boolean,
    hasMessages: Boolean,
    onStartScreenShareSession: () -> Unit,
    onStopSession: () -> Unit,
    onToggleAutoSpeak: (Boolean) -> Unit,
    onClearMessages: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        shape = RoundedCornerShape(22.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (latestScreenFrame != null) {
                Image(
                    bitmap = latestScreenFrame.asImageBitmap(),
                    contentDescription = "Live shared screen frame",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 48.dp, height = 64.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.ScreenShare,
                            contentDescription = "Screen capture status",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Timer,
                        contentDescription = null,
                        tint = if (isSessionActive) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (isSessionActive) {
                            "LIVE • ${JoyrideSessionManager.formatCountdown(remainingSeconds)}"
                        } else {
                            "VOICE COPILOT READY"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                val subLabel = when {
                    isScreenShareActive && accessibilityContext != null ->
                        "Seeing screen + ${accessibilityContext.packageName.substringAfterLast('.')}"
                    isScreenShareActive ->
                        "Live screen frames active"
                    accessibilityContext != null ->
                        "Context: ${accessibilityContext.packageName.substringAfterLast('.')}"
                    isSessionActive ->
                        "Voice control active • Tap Screen for vision"
                    else ->
                        "Tap mic for hands-free voice or Go Live for screen share"
                }
                Text(
                    text = subLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = { onToggleAutoSpeak(!autoSpeakReplies) },
                modifier = Modifier.testTag("tts_toggle_button")
            ) {
                Icon(
                    imageVector = if (autoSpeakReplies) {
                        Icons.AutoMirrored.Rounded.VolumeUp
                    } else {
                        Icons.AutoMirrored.Rounded.VolumeOff
                    },
                    contentDescription = if (autoSpeakReplies) "Mute spoken replies" else "Speak replies aloud",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }

            if (hasMessages) {
                IconButton(
                    onClick = onClearMessages,
                    modifier = Modifier.testTag("clear_chat_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Clear conversation",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            if (!isScreenShareActive) {
                Button(
                    onClick = onStartScreenShareSession,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("share_screen_button")
                ) {
                    Text(
                        text = if (isSessionActive) "Screen" else "Go Live",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            } else if (isSessionActive) {
                Button(
                    onClick = onStopSession,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("copilot_stop_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = "Stop session",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Stop")
                }
            }
        }
    }
}

@Composable
private fun EmptyCopilotState(
    isScreenShareActive: Boolean,
    onPromptChipClick: (String) -> Unit,
    onAskAboutScreen: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = Color.White,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                modifier = Modifier.size(88.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_jetpack_logo),
                    contentDescription = "Jetpack logo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp)
                )
            }
            Text(
                text = "Full Voice Control with Jetpack",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (isScreenShareActive) {
                    "Your screen is live! Speak naturally to ask about your screen, or say \"Go back\", \"Scroll down\", \"Go home\", or \"Tap Settings\"."
                } else {
                    "Tap the mic to speak hands-free. Jetpack listens, answers aloud, re-arms the mic automatically, and can control your screen via Jetpack Controls."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AssistChip(
                    onClick = onAskAboutScreen,
                    label = { Text("What's on my screen?") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
                AssistChip(
                    onClick = { onPromptChipClick("Scroll down") },
                    label = { Text("Scroll down") },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun CopilotBubble(message: CopilotMessage) {
    val alignment = if (message.isUser) Alignment.End else Alignment.Start
    val bubbleColor = if (message.isUser) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surface
    }
    val textColor = if (message.isUser) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (message.isUser) 20.dp else 6.dp,
                bottomEnd = if (message.isUser) 6.dp else 20.dp
            ),
            color = bubbleColor,
            border = if (message.isUser) {
                null
            } else {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
            },
            modifier = Modifier.widthIn(max = 520.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (message.hasScreenSnapshot) {
                    Text(
                        text = "SCREEN CONTEXT ATTACHED",
                        style = MaterialTheme.typography.labelSmall,
                        color = textColor.copy(alpha = 0.78f)
                    )
                }
                if (!message.executedActionLabel.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Text(
                            text = message.executedActionLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = textColor
                )
            }
        }
    }
}

@Composable
private fun ThinkingBubble() {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.5.dp
            )
            Text(
                text = "Jetpack is understanding & acting…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ErrorBanner(
    message: String,
    onDismiss: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onDismiss) {
                Text("Dismiss")
            }
        }
    }
}

@Composable
private fun CopilotInputDock(
    draftPrompt: String,
    isListening: Boolean,
    handsFreeVoiceLoop: Boolean,
    isBusy: Boolean,
    onDraftChange: (String) -> Unit,
    onToggleVoice: () -> Unit,
    onToggleHandsFreeLoop: (Boolean) -> Unit,
    onAskAboutScreen: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onSend: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = handsFreeVoiceLoop,
                    onClick = { onToggleHandsFreeLoop(!handsFreeVoiceLoop) },
                    label = { Text(if (handsFreeVoiceLoop) "Hands-Free Loop" else "Single Turn") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Hearing,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    modifier = Modifier.testTag("hands_free_loop_chip")
                )

                AssistChip(
                    onClick = onAskAboutScreen,
                    enabled = !isBusy,
                    label = { Text(stringResource(R.string.action_ask_screen)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    modifier = Modifier.testTag("ask_screen_chip")
                )

                AssistChip(
                    onClick = { onSendPrompt("Go back") },
                    enabled = !isBusy,
                    label = { Text("Go back") },
                    modifier = Modifier.testTag("voice_cmd_back_chip")
                )

                AssistChip(
                    onClick = { onSendPrompt("Scroll down") },
                    enabled = !isBusy,
                    label = { Text("Scroll down") },
                    modifier = Modifier.testTag("voice_cmd_scroll_chip")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledIconButton(
                    onClick = onToggleVoice,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = if (isListening) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                        contentColor = if (isListening) {
                            Color.White
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        }
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("voice_mic_button")
                ) {
                    Icon(
                        imageVector = if (isListening) Icons.Rounded.Mic else Icons.Rounded.MicNone,
                        contentDescription = if (isListening) "Stop voice input" else "Speak command or question",
                        modifier = Modifier.size(22.dp)
                    )
                }

                OutlinedTextField(
                    value = draftPrompt,
                    onValueChange = onDraftChange,
                    placeholder = { Text("Speak or type a command…") },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (!isBusy) onSend() }),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("copilot_prompt_input")
                )

                FilledIconButton(
                    onClick = onSend,
                    enabled = draftPrompt.isNotBlank() && !isBusy,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("copilot_send_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send prompt",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
