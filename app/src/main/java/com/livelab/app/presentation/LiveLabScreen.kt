package com.livelab.app.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.livelab.app.R
import com.livelab.app.domain.AudioBands
import com.livelab.app.domain.CameraFacing
import com.livelab.app.domain.ColorPreset
import com.livelab.app.domain.CubeLut
import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FaceOverlayMode
import com.livelab.app.domain.InteractionState
import com.livelab.app.domain.MessageDelivery
import com.livelab.app.domain.MetricSource
import com.livelab.app.domain.MetricValue
import com.livelab.app.domain.PublishCodec
import com.livelab.app.domain.PublishProfile
import com.livelab.app.domain.RoomInteraction
import com.livelab.app.domain.SessionError
import com.livelab.app.domain.SessionPhase
import com.livelab.app.domain.SessionRole
import com.livelab.app.domain.SessionState
import com.livelab.app.domain.SessionStatsSnapshot
import io.livekit.android.room.Room
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.RemoteVideoTrack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

private const val DEFAULT_LIVEKIT_URL = "wss://live-lab-qvxfqksb.livekit.cloud"

@Composable
fun LiveLabScreen(
    state: SessionState,
    interactionStateFlow: StateFlow<InteractionState>,
    lutImportFlow: StateFlow<LutImportState>,
    rejectedLutFlow: StateFlow<CubeLut?>,
    audioBandsFlow: Flow<AudioBands>,
    activeRoom: Room?,
    previewTrack: LocalVideoTrack?,
    remoteVideoTracks: List<RemoteVideoTrack>,
    onRoleChange: (SessionRole) -> Unit,
    onPublishProfileChange: (PublishProfile) -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartPreview: () -> Unit,
    onJoinRoom: (String, String) -> Unit,
    onLeaveOrStop: () -> Unit,
    onSwitchCamera: () -> Unit,
    onToggleMicMute: () -> Unit,
    onGrayscaleChange: (Float) -> Unit,
    onContrastChange: (Float) -> Unit,
    onSkinSmoothingChange: (Float) -> Unit,
    onColorPresetChange: (ColorPreset) -> Unit,
    onSelectCube: () -> Unit,
    onClearCube: () -> Unit,
    onWarpStrengthChange: (Float) -> Unit,
    onFaceOverlayModeChange: (FaceOverlayMode) -> Unit,
    onMicGainChange: (Float) -> Unit,
    onMusicGainChange: (Float) -> Unit,
    onSendChat: (String, String?) -> Unit,
    onSendHeart: () -> Unit,
    onSendGift: () -> Unit,
) {
    var serverUrl by remember { mutableStateOf(DEFAULT_LIVEKIT_URL) }
    var chatDraft by remember { mutableStateOf("") }
    var showStats by remember { mutableStateOf(false) }
    val tokenState = rememberTextFieldState()
    val busy = state.phase == SessionPhase.PREPARING || state.phase == SessionPhase.CONNECTING ||
        state.phase == SessionPhase.STOPPING
    val isViewer = state.role == SessionRole.VIEWER

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0E1014),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (isViewer && state.isInRoom && remoteVideoTracks.isNotEmpty() && activeRoom != null) {
                // Keep the primary VideoPreview inside a fixed Row so joining/leaving a guest does not recreate its SurfaceView.
                Row(modifier = Modifier.fillMaxSize()) {
                    VideoPreview(
                        room = activeRoom,
                        videoTrack = remoteVideoTracks[0],
                        mirror = false,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize(),
                    )
                    if (remoteVideoTracks.size >= 2) {
                        VideoPreview(
                            room = activeRoom,
                            videoTrack = remoteVideoTracks[1],
                            mirror = false,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize(),
                        )
                    }
                }
            } else if (!isViewer && state.isPreviewActive && previewTrack != null && activeRoom != null) {
                // Keep host VideoPreview inside a fixed Row so guest join/leave never tears down the host SurfaceView.
                Row(modifier = Modifier.fillMaxSize()) {
                    VideoPreview(
                        room = activeRoom,
                        videoTrack = previewTrack,
                        mirror = state.mirrorPreview,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize(),
                    )
                    if (state.isInRoom && remoteVideoTracks.isNotEmpty()) {
                        VideoPreview(
                            room = activeRoom,
                            videoTrack = remoteVideoTracks[0],
                            mirror = false,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize(),
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF161A22)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (isViewer) R.string.viewer_waiting_host else R.string.hint_background_stop,
                        ),
                        color = Color(0xFFB8C0CC),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    StatusBanner(state = state)
                    FilterChip(
                        selected = showStats,
                        onClick = { showStats = !showStats },
                        label = {
                            Text(
                                stringResource(
                                    if (showStats) R.string.action_hide_stats else R.string.action_show_stats,
                                ),
                                maxLines = 1,
                            )
                        },
                    )
                }
                if (showStats) {
                    StatsPanel(
                        stats = state.stats,
                        role = state.role,
                    )
                }
                state.error?.let { error ->
                    ErrorBanner(error = error)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .align(Alignment.BottomCenter)
                    .background(Color(0xB30E1014))
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!state.isInRoom) {
                    if (!state.isPreviewActive) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = state.role == SessionRole.HOST,
                                onClick = { onRoleChange(SessionRole.HOST) },
                                label = { Text(stringResource(R.string.role_host), maxLines = 1) },
                            )
                            FilterChip(
                                selected = state.role == SessionRole.VIEWER,
                                onClick = { onRoleChange(SessionRole.VIEWER) },
                                label = { Text(stringResource(R.string.role_viewer), maxLines = 1) },
                            )
                        }
                        if (!isViewer) {
                            val profile = state.publishProfile
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilterChip(
                                    selected = profile.codec == PublishCodec.VP8,
                                    onClick = { onPublishProfileChange(profile.copy(codec = PublishCodec.VP8)) },
                                    label = { Text(stringResource(R.string.codec_vp8), maxLines = 1) },
                                )
                                FilterChip(
                                    selected = profile.codec == PublishCodec.H264,
                                    onClick = { onPublishProfileChange(profile.copy(codec = PublishCodec.H264)) },
                                    label = { Text(stringResource(R.string.codec_h264), maxLines = 1) },
                                )
                                FilterChip(
                                    selected = profile.simulcast,
                                    onClick = { onPublishProfileChange(profile.copy(simulcast = !profile.simulcast)) },
                                    label = { Text(stringResource(R.string.profile_simulcast), maxLines = 1) },
                                )
                                FilterChip(
                                    selected = profile.dynacast,
                                    onClick = { onPublishProfileChange(profile.copy(dynacast = !profile.dynacast)) },
                                    label = { Text(stringResource(R.string.profile_dynacast), maxLines = 1) },
                                )
                                FilterChip(
                                    selected = profile.adaptiveStream,
                                    onClick = { onPublishProfileChange(profile.copy(adaptiveStream = !profile.adaptiveStream)) },
                                    label = { Text(stringResource(R.string.profile_adaptive), maxLines = 1) },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text(stringResource(R.string.label_server_url)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedSecureTextField(
                        state = tokenState,
                        label = { Text(stringResource(R.string.label_access_token)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (!isViewer && !state.hasPermissions) {
                    Button(
                        onClick = if (state.permissionsPermanentlyDenied) onOpenSettings else onRequestPermissions,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stringResource(
                                if (state.permissionsPermanentlyDenied) {
                                    R.string.action_open_settings
                                } else {
                                    R.string.action_grant_permissions
                                },
                            ),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!isViewer && !state.isPreviewActive) {
                            OutlinedButton(
                                onClick = onStartPreview,
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(R.string.action_preview))
                            }
                        } else if (!isViewer && !state.isInRoom) {
                            OutlinedButton(
                                onClick = onLeaveOrStop,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(R.string.action_stop_preview))
                            }
                        }

                        if (!state.isInRoom) {
                            Button(
                                onClick = { onJoinRoom(serverUrl, tokenState.text.toString()) },
                                enabled = !busy && serverUrl.isNotBlank() && tokenState.text.isNotBlank(),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(R.string.action_join_room))
                            }
                        } else {
                            Button(
                                onClick = onLeaveOrStop,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFFC62828),
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.action_leave_room))
                            }
                        }
                    }

                    if (!isViewer) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = onSwitchCamera,
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(R.string.action_switch_camera))
                            }
                            OutlinedButton(
                                onClick = onToggleMicMute,
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    stringResource(
                                        if (state.isMicMuted) {
                                            R.string.action_unmute_mic
                                        } else {
                                            R.string.action_mute_mic
                                        },
                                    ),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val currentMode = state.effectConfig.faceOverlayMode
                            FilterChip(
                                selected = currentMode == FaceOverlayMode.OFF,
                                onClick = { onFaceOverlayModeChange(FaceOverlayMode.OFF) },
                                label = { Text(stringResource(R.string.overlay_off), maxLines = 1) },
                            )
                            FilterChip(
                                selected = currentMode == FaceOverlayMode.LANDMARKS,
                                onClick = { onFaceOverlayModeChange(FaceOverlayMode.LANDMARKS) },
                                label = { Text(stringResource(R.string.overlay_landmarks), maxLines = 1) },
                            )
                            FilterChip(
                                selected = currentMode == FaceOverlayMode.GLASSES,
                                onClick = { onFaceOverlayModeChange(FaceOverlayMode.GLASSES) },
                                label = { Text(stringResource(R.string.overlay_glasses), maxLines = 1) },
                            )
                            FilterChip(
                                selected = currentMode == FaceOverlayMode.WRIST_TRAILS,
                                onClick = { onFaceOverlayModeChange(FaceOverlayMode.WRIST_TRAILS) },
                                label = { Text(stringResource(R.string.overlay_trails), maxLines = 1) },
                            )
                            FilterChip(
                                selected = currentMode == FaceOverlayMode.BACKGROUND_REPLACE,
                                onClick = { onFaceOverlayModeChange(FaceOverlayMode.BACKGROUND_REPLACE) },
                                label = { Text(stringResource(R.string.overlay_bg_replace), maxLines = 1) },
                            )
                        }

                        val grayscaleSliderState = remember {
                            SliderState(value = state.effectConfig.clampedIntensity)
                        }
                        LaunchedEffect(state.effectConfig.clampedIntensity) {
                            if (grayscaleSliderState.value != state.effectConfig.clampedIntensity) {
                                grayscaleSliderState.value = state.effectConfig.clampedIntensity
                            }
                        }
                        val contrastNorm = (
                            (state.effectConfig.clampedContrast - EffectConfig.MIN_CONTRAST) /
                                (EffectConfig.MAX_CONTRAST - EffectConfig.MIN_CONTRAST)
                            ).coerceIn(0f, 1f)
                        val contrastSliderState = remember {
                            SliderState(value = contrastNorm)
                        }
                        LaunchedEffect(contrastNorm) {
                            if (contrastSliderState.value != contrastNorm) {
                                contrastSliderState.value = contrastNorm
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(
                                        R.string.label_grayscale_intensity,
                                        (state.effectConfig.clampedIntensity * 100).toInt(),
                                    ),
                                    color = Color(0xFFE5EAF0),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Slider(
                                    state = grayscaleSliderState,
                                    onValueChange = onGrayscaleChange,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(
                                        R.string.label_contrast,
                                        (state.effectConfig.clampedContrast * 100).toInt(),
                                    ),
                                    color = Color(0xFFE5EAF0),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Slider(
                                    state = contrastSliderState,
                                    onValueChange = { norm ->
                                        onContrastChange(
                                            EffectConfig.MIN_CONTRAST +
                                                norm * (EffectConfig.MAX_CONTRAST - EffectConfig.MIN_CONTRAST),
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        val smoothSliderState = remember {
                            SliderState(value = state.effectConfig.clampedSkinSmoothing)
                        }
                        LaunchedEffect(state.effectConfig.clampedSkinSmoothing) {
                            if (smoothSliderState.value != state.effectConfig.clampedSkinSmoothing) {
                                smoothSliderState.value = state.effectConfig.clampedSkinSmoothing
                            }
                        }
                        Text(
                            text = stringResource(
                                R.string.label_skin_smoothing,
                                (state.effectConfig.clampedSkinSmoothing * 100).toInt(),
                            ),
                            color = Color(0xFFE5EAF0),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Slider(
                            state = smoothSliderState,
                            onValueChange = onSkinSmoothingChange,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        val warpNorm = (
                            (state.effectConfig.clampedWarpStrength - EffectConfig.MIN_WARP) /
                                (EffectConfig.MAX_WARP - EffectConfig.MIN_WARP)
                            ).coerceIn(0f, 1f)
                        val warpSliderState = remember { SliderState(value = warpNorm) }
                        LaunchedEffect(warpNorm) {
                            if (warpSliderState.value != warpNorm) {
                                warpSliderState.value = warpNorm
                            }
                        }
                        Text(
                            text = stringResource(
                                R.string.label_warp,
                                (state.effectConfig.clampedWarpStrength * 200).toInt(),
                            ),
                            color = Color(0xFFE5EAF0),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Slider(
                            state = warpSliderState,
                            onValueChange = { norm ->
                                onWarpStrengthChange(
                                    EffectConfig.MIN_WARP + norm * (EffectConfig.MAX_WARP - EffectConfig.MIN_WARP),
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )

                        ColorPresetChips(
                            selected = state.effectConfig.colorPreset,
                            onSelect = onColorPresetChange,
                        )

                        LutFileControls(
                            selected = state.effectConfig.cubeLut,
                            importFlow = lutImportFlow,
                            rejectedFlow = rejectedLutFlow,
                            canOpenPicker = !state.isInRoom && !busy,
                            onSelect = onSelectCube,
                            onClear = onClearCube,
                        )

                        val mixConfig = state.effectConfig.audioMixConfig
                        val micSliderState = remember { SliderState(value = mixConfig.clampedMicGain) }
                        val musicSliderState = remember { SliderState(value = mixConfig.clampedMusicGain) }
                        LaunchedEffect(mixConfig.clampedMicGain) {
                            if (micSliderState.value != mixConfig.clampedMicGain) {
                                micSliderState.value = mixConfig.clampedMicGain
                            }
                        }
                        LaunchedEffect(mixConfig.clampedMusicGain) {
                            if (musicSliderState.value != mixConfig.clampedMusicGain) {
                                musicSliderState.value = mixConfig.clampedMusicGain
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.label_mic_gain, (mixConfig.clampedMicGain * 100).toInt()),
                                    color = Color(0xFFE5EAF0),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Slider(
                                    state = micSliderState,
                                    onValueChange = onMicGainChange,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.label_music_gain, (mixConfig.clampedMusicGain * 100).toInt()),
                                    color = Color(0xFFE5EAF0),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Slider(
                                    state = musicSliderState,
                                    onValueChange = onMusicGainChange,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        key(state.sessionId) {
                            AudioSpectrumMeter(
                                bandsFlow = audioBandsFlow,
                                active = state.phase == SessionPhase.LIVE && !state.isMicMuted,
                            )
                        }
                    } else if (state.isInRoom) {
                        Text(
                            text = stringResource(
                                if (state.hostConnected) R.string.viewer_host_live else R.string.viewer_waiting_host,
                            ),
                            color = Color(0xFFE5EAF0),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = stringResource(R.string.viewer_participants_count, state.participants.size),
                            color = Color(0xFFB8C0CC),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }

                    ChatMessageListContainer(
                        interactionStateFlow = interactionStateFlow,
                        onRetry = { text, id -> onSendChat(text, id) },
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = chatDraft,
                            onValueChange = { chatDraft = it },
                            placeholder = { Text(stringResource(R.string.label_chat_hint)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                if (chatDraft.isNotBlank()) {
                                    onSendChat(chatDraft, null)
                                    chatDraft = ""
                                }
                            },
                        ) {
                            Text(stringResource(R.string.action_send_chat))
                        }
                        HeartButtonContainer(
                            interactionStateFlow = interactionStateFlow,
                            onClick = onSendHeart,
                        )
                    }
                    if (state.isInRoom) {
                        val totalPk = state.pkState.scoresByTarget.values.sum()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.label_pk_score, totalPk),
                                color = Color(0xFFB8C0CC),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            TextButton(onClick = onSendGift) {
                                Text(stringResource(R.string.action_send_gift))
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
            }
        }
    }
}

@Composable
private fun ChatMessageListContainer(
    interactionStateFlow: StateFlow<InteractionState>,
    onRetry: (String, String) -> Unit,
) {
    val interaction by interactionStateFlow.collectAsStateWithLifecycle()
    ChatMessageList(
        messages = interaction.messages,
        onRetry = onRetry,
    )
}

@Composable
private fun HeartButtonContainer(
    interactionStateFlow: StateFlow<InteractionState>,
    onClick: () -> Unit,
) {
    val interaction by interactionStateFlow.collectAsStateWithLifecycle()
    HeartButton(
        heartCount = interaction.heartCount,
        onClick = onClick,
    )
}

@Composable
private fun LutFileControls(
    selected: CubeLut?,
    importFlow: StateFlow<LutImportState>,
    rejectedFlow: StateFlow<CubeLut?>,
    canOpenPicker: Boolean,
    onSelect: () -> Unit,
    onClear: () -> Unit,
) {
    val state by importFlow.collectAsStateWithLifecycle()
    val rejected by rejectedFlow.collectAsStateWithLifecycle()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onSelect, enabled = canOpenPicker && !state.loading) {
            Text(stringResource(if (state.loading) R.string.status_cube_loading else R.string.action_choose_cube))
        }
        if (state.fileName != null) {
            TextButton(onClick = onClear, enabled = !state.loading) {
                Text(stringResource(R.string.action_clear_cube))
            }
        }
    }
    state.fileName?.let { name ->
        Text(
            text = stringResource(R.string.label_cube_file, name),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    val errorRes = state.errorRes ?: R.string.error_cube_gpu.takeIf { selected != null && rejected === selected }
    if (errorRes != null) {
        Text(stringResource(errorRes), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun AudioSpectrumMeter(bandsFlow: Flow<AudioBands>, active: Boolean) {
    val silence = AudioBands(0f, 0f, 0f)
    val bands = if (active) {
        val current by bandsFlow.collectAsStateWithLifecycle(initialValue = silence)
        current
    } else {
        silence
    }
    Text(stringResource(R.string.label_audio_spectrum), style = MaterialTheme.typography.bodySmall)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AudioBandMeter(R.string.label_audio_bass, bands.bass, Modifier.weight(1f))
        AudioBandMeter(R.string.label_audio_mid, bands.mid, Modifier.weight(1f))
        AudioBandMeter(R.string.label_audio_treble, bands.treble, Modifier.weight(1f))
    }
}

@Composable
private fun AudioBandMeter(labelRes: Int, level: Float, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(labelRes), style = MaterialTheme.typography.bodySmall)
        LinearProgressIndicator(progress = { level }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun ColorPresetChips(
    selected: ColorPreset,
    onSelect: (ColorPreset) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val options = listOf(
            ColorPreset.NONE to R.string.color_preset_none,
            ColorPreset.WARM to R.string.color_preset_warm,
            ColorPreset.COOL to R.string.color_preset_cool,
            ColorPreset.VINTAGE to R.string.color_preset_vintage,
        )
        options.forEach { (preset, labelRes) ->
            FilterChip(
                selected = selected == preset,
                onClick = { onSelect(preset) },
                label = { Text(stringResource(labelRes)) },
            )
        }
    }
}

@Composable
private fun ChatMessageList(
    messages: List<RoomInteraction>,
    onRetry: (String, String) -> Unit,
) {
    messages.forEach { msg ->
        key(msg.id) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${msg.sender}: ${msg.text}",
                    color = Color(0xFFE5EAF0),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (msg.delivery == MessageDelivery.FAILED) {
                    TextButton(onClick = { onRetry(msg.text, msg.id) }) {
                        Text(stringResource(R.string.action_retry_chat))
                    }
                } else if (msg.delivery == MessageDelivery.SENDING) {
                    Text(
                        text = stringResource(R.string.status_chat_sending),
                        color = Color(0xFFB8C0CC),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeartButton(
    heartCount: Int,
    onClick: () -> Unit,
) {
    OutlinedButton(onClick = onClick) {
        Text(stringResource(R.string.action_send_heart, heartCount))
    }
}

@Composable
private fun StatusBanner(state: SessionState) {
    val phaseText = stringResource(
        when (state.phase) {
            SessionPhase.IDLE -> R.string.phase_idle
            SessionPhase.PREVIEW -> R.string.phase_preview
            SessionPhase.PREPARING -> R.string.phase_preparing
            SessionPhase.CONNECTING -> R.string.phase_connecting
            SessionPhase.LIVE -> R.string.phase_live
            SessionPhase.RECONNECTING -> R.string.phase_reconnecting
            SessionPhase.STOPPING -> R.string.phase_stopping
            SessionPhase.STOPPED -> R.string.phase_stopped
            SessionPhase.ERROR -> R.string.phase_error
        },
    )
    val cameraText = stringResource(
        if (state.cameraFacing == CameraFacing.FRONT) {
            R.string.label_camera_front
        } else {
            R.string.label_camera_back
        },
    )
    val indicatorColor = when (state.phase) {
        SessionPhase.LIVE -> Color(0xFF2E7D32)
        SessionPhase.CONNECTING, SessionPhase.RECONNECTING -> Color(0xFFEF6C00)
        SessionPhase.ERROR -> Color(0xFFC62828)
        else -> Color(0xFF2B3240)
    }

    Surface(
        color = indicatorColor,
        shape = RoundedCornerShape(10.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                text = phaseText,
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = cameraText,
                color = Color(0xFFE5EAF0),
                style = MaterialTheme.typography.bodySmall,
            )
            state.frameInfo?.let { info ->
                Text(
                    text = stringResource(
                        R.string.label_frame_info,
                        info.width,
                        info.height,
                        info.rotation,
                        info.bufferType,
                    ),
                    color = Color(0xFFB8C0CC),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun StatsPanel(
    stats: SessionStatsSnapshot?,
    role: SessionRole,
) {
    val missing = stringResource(R.string.stats_missing)
    val titleRes = if (stats?.source == MetricSource.VIEWER_WEBRTC || (stats == null && role == SessionRole.VIEWER)) {
        R.string.stats_title_viewer
    } else {
        R.string.stats_title_host
    }

    fun formatDouble(metric: MetricValue<Double>, decimals: Int = 1): String =
        metric.value?.let { "%.${decimals}f %s".format(it, metric.unit).trim() } ?: missing

    fun formatLong(metric: MetricValue<Long>): String =
        metric.value?.let { "$it ${metric.unit}".trim() } ?: missing

    fun formatText(metric: MetricValue<String>): String =
        metric.value?.let { if (metric.unit.isEmpty()) it else "$it ${metric.unit}" } ?: missing

    Surface(
        color = Color(0xD9161B26),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(titleRes),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
            )
            if (stats == null) {
                Text(
                    text = stringResource(R.string.stats_waiting),
                    color = Color(0xFFB8C0CC),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text(
                    text = stringResource(R.string.stats_row_codec, formatText(stats.codec)),
                    color = Color(0xFFE5EAF0),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = stringResource(R.string.stats_row_resolution, formatText(stats.resolution)),
                    color = Color(0xFFE5EAF0),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.stats_row_fps, formatDouble(stats.fps, decimals = 2)),
                        color = Color(0xFFE5EAF0),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.stats_row_bitrate, formatDouble(stats.bitrateKbps)),
                        color = Color(0xFFE5EAF0),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.stats_row_jitter, formatDouble(stats.jitterMs)),
                        color = Color(0xFFE5EAF0),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.stats_row_rtt, formatDouble(stats.rttMs)),
                        color = Color(0xFFE5EAF0),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.stats_row_loss, formatLong(stats.packetsLost)),
                        color = Color(0xFFE5EAF0),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.stats_row_dropped, formatLong(stats.framesDropped)),
                        color = Color(0xFFE5EAF0),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(
                            R.string.stats_row_thermal,
                            stats.thermalLevel.source.name,
                            stats.thermalLevel.value?.name ?: missing,
                        ),
                        color = Color(0xFFB8C0CC),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.stats_row_timestamp, stats.capturedAtMs),
                        color = Color(0xFFB8C0CC),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun ErrorBanner(error: SessionError) {
    val message = stringResource(
        when (error) {
            SessionError.PERMISSION_DENIED -> R.string.error_permission_denied
            SessionError.INVALID_CONFIG -> R.string.error_invalid_config
            SessionError.CONNECT_FAILED -> R.string.error_connect_failed
            SessionError.PUBLISH_FAILED -> R.string.error_publish_failed
            SessionError.CAMERA_SWITCH_FAILED -> R.string.error_publish_failed
        },
    )
    Surface(
        color = Color(0xFF7F1D1D),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = message,
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}
