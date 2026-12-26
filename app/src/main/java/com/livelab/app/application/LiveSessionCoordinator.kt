package com.livelab.app.application

import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FaceOverlayMode
import com.livelab.app.domain.InteractionKind
import com.livelab.app.domain.InteractionPolicy
import com.livelab.app.domain.InteractionState
import com.livelab.app.domain.RoomInteraction
import com.livelab.app.domain.SessionError
import com.livelab.app.domain.SessionEvent
import com.livelab.app.domain.SessionPhase
import com.livelab.app.domain.SessionState
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class LiveSessionCoordinator(
    private val access: SessionAccess,
    private val liveSession: LiveSession,
    private val effectControl: EffectControl = EffectControl { },
    scope: CoroutineScope,
) {
    private val mutex = Mutex()
    private val interactionPolicy = InteractionPolicy()
    private val _state = MutableStateFlow(
        SessionState(hasPermissions = access.hasMediaPermissions()),
    )
    val state: StateFlow<SessionState> = _state.asStateFlow()

    @Volatile
    private var activeSessionId: Long = 0L

    init {
        scope.launch {
            liveSession.events.collect { event ->
                handleExternalEvent(event)
            }
        }
        scope.launch {
            liveSession.frameInfo.collect { info ->
                _state.value = _state.value.copy(frameInfo = info)
            }
        }
        scope.launch {
            liveSession.interactions.collect { incoming ->
                applyInteraction(incoming)
            }
        }
    }

    suspend fun refreshPermissions() = mutex.withLock {
        val granted = access.hasMediaPermissions()
        val current = _state.value
        _state.value = current.copy(hasPermissions = granted)
        if (!granted && current.isPreviewActive) {
            stopLocked(
                statusDetail = "permission_revoked",
                error = SessionError.PERMISSION_DENIED,
            )
        }
    }

    suspend fun startPreview() = mutex.withLock {
        val hasPermissions = access.hasMediaPermissions()
        if (!hasPermissions) {
            _state.value = _state.value.copy(
                hasPermissions = false,
                phase = SessionPhase.ERROR,
                error = SessionError.PERMISSION_DENIED,
            )
            return@withLock
        }

        val current = _state.value
        if (current.isPreviewActive) {
            return@withLock
        }

        val newSessionId = current.sessionId + 1L
        val newGeneration = current.sourceGeneration + 1L
        activeSessionId = newSessionId

        val result = liveSession.startPreview(
            sessionId = newSessionId,
            sourceGeneration = newGeneration,
            facing = current.cameraFacing,
        )

        if (activeSessionId != newSessionId) {
            liveSession.stop()
            return@withLock
        }

        if (result.isSuccess) {
            _state.value = current.copy(
                sessionId = newSessionId,
                sourceGeneration = newGeneration,
                phase = SessionPhase.PREVIEW,
                hasPermissions = true,
                statusDetail = null,
                error = null,
            )
        } else {
            activeSessionId = 0L
            liveSession.stop()
            _state.value = current.copy(
                sessionId = newSessionId,
                sourceGeneration = newGeneration,
                phase = SessionPhase.ERROR,
                hasPermissions = true,
                statusDetail = null,
                error = SessionError.PUBLISH_FAILED,
            )
        }
    }

    suspend fun joinRoom(
        serverUrl: String,
        rawToken: String,
    ) {
        val pendingSessionId: Long
        val pendingGeneration: Long
        val facing: com.livelab.app.domain.CameraFacing
        val micMuted: Boolean

        mutex.withLock {
            val hasPermissions = access.hasMediaPermissions()
            if (!hasPermissions) {
                _state.value = _state.value.copy(
                    hasPermissions = false,
                    phase = SessionPhase.ERROR,
                    error = SessionError.PERMISSION_DENIED,
                )
                return
            }

            val current = _state.value
            if (current.isInRoom) {
                return
            }

            pendingSessionId = if (current.phase == SessionPhase.PREVIEW) {
                current.sessionId
            } else {
                current.sessionId + 1L
            }
            pendingGeneration = if (current.phase == SessionPhase.PREVIEW) {
                current.sourceGeneration
            } else {
                current.sourceGeneration + 1L
            }
            activeSessionId = pendingSessionId
            facing = current.cameraFacing
            micMuted = current.isMicMuted

            _state.value = current.copy(
                sessionId = pendingSessionId,
                sourceGeneration = pendingGeneration,
                phase = SessionPhase.CONNECTING,
                hasPermissions = true,
                statusDetail = null,
                error = null,
            )
        }

        val credentialsResult = access.acquireCredentials(serverUrl, rawToken)

        mutex.withLock {
            // Drop stale result if user stopped or started a newer session while fetching token.
            if (activeSessionId != pendingSessionId || _state.value.phase != SessionPhase.CONNECTING) {
                return
            }

            val credentials = credentialsResult.getOrElse {
                stopLocked(statusDetail = null, error = SessionError.INVALID_CONFIG)
                return
            }

            val connectResult = liveSession.connectAndPublish(
                sessionId = pendingSessionId,
                sourceGeneration = pendingGeneration,
                credentials = credentials,
                facing = facing,
                micMuted = micMuted,
            )

            if (activeSessionId != pendingSessionId) {
                liveSession.stop()
                return
            }

            if (connectResult.isSuccess) {
                _state.value = _state.value.copy(
                    phase = SessionPhase.LIVE,
                    statusDetail = null,
                    error = null,
                )
            } else {
                stopLocked(
                    statusDetail = null,
                    error = SessionError.CONNECT_FAILED,
                )
            }
        }
    }

    suspend fun switchCamera() = mutex.withLock {
        val current = _state.value
        val targetFacing = current.cameraFacing.toggled()
        if (!current.isPreviewActive) {
            _state.value = current.copy(cameraFacing = targetFacing)
            return@withLock
        }

        val nextGeneration = current.sourceGeneration + 1L
        val result = liveSession.switchCamera(
            sessionId = current.sessionId,
            sourceGeneration = nextGeneration,
            targetFacing = targetFacing,
        )

        if (activeSessionId != current.sessionId) {
            return@withLock
        }

        if (result.isSuccess) {
            _state.value = current.copy(
                sourceGeneration = nextGeneration,
                cameraFacing = targetFacing,
                error = null,
            )
        } else {
            _state.value = current.copy(
                error = SessionError.CAMERA_SWITCH_FAILED,
            )
        }
    }

    suspend fun toggleMicMute() = mutex.withLock {
        val current = _state.value
        val nextMuted = !current.isMicMuted
        if (current.isInRoom) {
            liveSession.setMicMuted(
                sessionId = current.sessionId,
                muted = nextMuted,
            )
        }
        _state.value = current.copy(isMicMuted = nextMuted)
    }

    fun setGrayscaleIntensity(intensity: Float) {
        val current = _state.value
        val config = current.effectConfig.copy(grayscaleIntensity = intensity.coerceIn(0f, 1f))
        _state.value = current.copy(effectConfig = config)
        effectControl.applyEffect(config)
    }

    fun setFaceOverlayMode(mode: FaceOverlayMode) {
        val current = _state.value
        val config = current.effectConfig.copy(faceOverlayMode = mode)
        _state.value = current.copy(effectConfig = config)
        effectControl.applyEffect(config)
    }

    fun setMicGain(gain: Float) {
        val current = _state.value
        val mix = current.effectConfig.audioMixConfig.copy(micGain = gain.coerceIn(0f, 1f))
        val config = current.effectConfig.copy(audioMixConfig = mix)
        _state.value = current.copy(effectConfig = config)
        effectControl.applyEffect(config)
    }

    fun setMusicGain(gain: Float) {
        val current = _state.value
        val mix = current.effectConfig.audioMixConfig.copy(musicGain = gain.coerceIn(0f, 1f))
        val config = current.effectConfig.copy(audioMixConfig = mix)
        _state.value = current.copy(effectConfig = config)
        effectControl.applyEffect(config)
    }

    suspend fun sendChat(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        val sessionId: Long
        val interaction: RoomInteraction
        mutex.withLock {
            if (!interactionPolicy.canSend(InteractionKind.CHAT, nowMs)) return
            sessionId = activeSessionId
            interaction = RoomInteraction(
                id = UUID.randomUUID().toString(),
                kind = InteractionKind.CHAT,
                sender = LOCAL_SENDER,
                text = text.take(InteractionPolicy.MAX_CHAT_LENGTH),
                timestampMs = nowMs,
            )
            val next = interactionPolicy.applyIncoming(_state.value.interactionState, interaction, nowMs)
            _state.value = _state.value.copy(interactionState = next)
        }
        if (sessionId != 0L && _state.value.isInRoom) {
            liveSession.sendInteraction(sessionId, interaction)
        }
    }

    suspend fun sendHeart() {
        val nowMs = System.currentTimeMillis()
        val sessionId: Long
        val interaction: RoomInteraction
        mutex.withLock {
            if (!interactionPolicy.canSend(InteractionKind.HEART, nowMs)) return
            sessionId = activeSessionId
            interaction = RoomInteraction(
                id = UUID.randomUUID().toString(),
                kind = InteractionKind.HEART,
                sender = LOCAL_SENDER,
                timestampMs = nowMs,
            )
            val next = interactionPolicy.applyIncoming(_state.value.interactionState, interaction, nowMs)
            _state.value = _state.value.copy(interactionState = next)
        }
        if (sessionId != 0L && _state.value.isInRoom) {
            liveSession.sendInteraction(sessionId, interaction)
        }
    }

    private suspend fun applyInteraction(event: RoomInteraction) = mutex.withLock {
        val nowMs = System.currentTimeMillis()
        val next = interactionPolicy.applyIncoming(_state.value.interactionState, event, nowMs)
        _state.value = _state.value.copy(interactionState = next)
    }

    suspend fun stop(
        statusDetail: String? = null,
        error: SessionError? = null,
    ) = mutex.withLock {
        stopLocked(statusDetail = statusDetail, error = error)
    }

    suspend fun onAppBackgrounded() = mutex.withLock {
        if (_state.value.isPreviewActive) {
            stopLocked(statusDetail = "backgrounded", error = null)
        }
    }

    private suspend fun handleExternalEvent(event: SessionEvent) = mutex.withLock {
        val current = _state.value
        if (event.sessionId != activeSessionId || activeSessionId == 0L) {
            return@withLock
        }

        when (event) {
            is SessionEvent.Reconnecting -> {
                if (current.phase == SessionPhase.LIVE) {
                    _state.value = current.copy(phase = SessionPhase.RECONNECTING)
                }
            }

            is SessionEvent.Reconnected -> {
                if (current.phase == SessionPhase.RECONNECTING) {
                    _state.value = current.copy(
                        phase = SessionPhase.LIVE,
                        error = null,
                    )
                }
            }

            is SessionEvent.Disconnected -> {
                stopLocked(statusDetail = event.reason, error = null)
            }
        }
    }

    private suspend fun stopLocked(
        statusDetail: String?,
        error: SessionError?,
    ) {
        val current = _state.value
        if (current.phase == SessionPhase.IDLE ||
            current.phase == SessionPhase.STOPPED ||
            current.phase == SessionPhase.STOPPING
        ) {
            if (error != null && current.error != error) {
                _state.value = current.copy(phase = SessionPhase.ERROR, error = error)
            }
            return
        }

        activeSessionId = 0L
        interactionPolicy.reset()
        _state.value = current.copy(phase = SessionPhase.STOPPING)
        liveSession.stop()
        _state.value = _state.value.copy(
            phase = if (error != null) SessionPhase.ERROR else SessionPhase.STOPPED,
            interactionState = InteractionState(),
            statusDetail = statusDetail,
            error = error,
        )
    }

    companion object {
        private const val LOCAL_SENDER = "host"
    }
}
