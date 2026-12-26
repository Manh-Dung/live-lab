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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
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

    private var starting: Job? = null

    suspend fun refreshPermissions(permanentlyDenied: Boolean? = null) {
        val revokedId = mutex.withLock {
            val granted = access.hasMediaPermissions()
            val deniedFlag = when {
                granted -> false
                permanentlyDenied != null -> permanentlyDenied
                else -> _state.value.permissionsPermanentlyDenied
            }
            _state.value = _state.value.copy(
                hasPermissions = granted,
                permissionsPermanentlyDenied = deniedFlag,
            )
            activeSessionId.takeIf { !granted && it != 0L }
        }
        if (revokedId != null) {
            endSession("permission_revoked", SessionError.PERMISSION_DENIED, revokedId)
        }
    }

    suspend fun startPreview() = start(null, "")

    suspend fun joinRoom(serverUrl: String, rawToken: String) = start(serverUrl, rawToken)

    private suspend fun start(serverUrl: String?, rawToken: String) = coroutineScope {
        // A child scope lets stop cancel this attempt without cancelling its caller's scope.
        val attempt = coroutineContext.job
        val previewOnly = serverUrl == null
        val pending = mutex.withLock {
            val current = _state.value
            if (starting != null || current.isInRoom || current.phase == SessionPhase.STOPPING ||
                (previewOnly && current.isPreviewActive)
            ) return@coroutineScope

            val reusePreview = current.phase == SessionPhase.PREVIEW
            val next = current.copy(
                sessionId = if (reusePreview) current.sessionId else current.sessionId + 1,
                sourceGeneration = if (reusePreview) current.sourceGeneration else current.sourceGeneration + 1,
                phase = if (previewOnly) SessionPhase.PREPARING else SessionPhase.CONNECTING,
                hasPermissions = access.hasMediaPermissions(),
                statusDetail = null,
                error = null,
            )
            starting = attempt
            activeSessionId = next.sessionId
            _state.value = next
            next
        }

        var failure = SessionError.PERMISSION_DENIED
        try {
            if (!pending.hasPermissions) {
                endSession(null, failure, pending.sessionId, attempt)
                return@coroutineScope
            }
            if (serverUrl == null) {
                failure = SessionError.PUBLISH_FAILED
                liveSession.startPreview(pending.sessionId, pending.sourceGeneration, pending.cameraFacing)
                    .requirePreview()
            } else {
                failure = SessionError.INVALID_CONFIG
                val credentials = access.acquireCredentials(serverUrl, rawToken).getOrThrow()
                ensureActive()
                failure = SessionError.CONNECT_FAILED
                liveSession.connectAndPublish(
                    pending.sessionId, pending.sourceGeneration, credentials,
                    pending.cameraFacing, pending.isMicMuted,
                ).getOrThrow()
            }
            mutex.withLock {
                ensureActive()
                if (starting !== attempt) return@withLock
                starting = null
                _state.value = _state.value.copy(
                    phase = if (previewOnly) SessionPhase.PREVIEW else SessionPhase.LIVE,
                )
            }
        } catch (cancelled: CancellationException) {
            endSession(null, null, pending.sessionId, attempt)
            throw cancelled
        } catch (error: Exception) {
            val reason = if (error is PublishFailure) SessionError.PUBLISH_FAILED else failure
            endSession(null, reason, pending.sessionId, attempt)
        }
    }

    suspend fun switchCamera() = mutex.withLock {
        if (starting != null || _state.value.phase == SessionPhase.STOPPING) return@withLock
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
        if (starting != null || _state.value.phase == SessionPhase.STOPPING) return@withLock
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

    suspend fun stop(statusDetail: String? = null, error: SessionError? = null) =
        endSession(statusDetail, error)

    suspend fun onAppBackgrounded() = endSession("backgrounded", null)

    private suspend fun handleExternalEvent(event: SessionEvent) {
        if (event is SessionEvent.Disconnected) {
            endSession(event.reason, null, event.sessionId)
            return
        }
        val shouldReconcileMicMuted = mutex.withLock {
            if (activeSessionId == 0L || event.sessionId != activeSessionId) return
            val current = _state.value
            if (event is SessionEvent.Reconnecting && current.phase == SessionPhase.LIVE) {
                _state.value = current.copy(phase = SessionPhase.RECONNECTING)
                null
            } else if (event is SessionEvent.Reconnected && current.phase == SessionPhase.RECONNECTING) {
                current.isMicMuted
            } else {
                null
            }
        }
        if (shouldReconcileMicMuted != null) {
            val reconciled = liveSession.reconcileAfterReconnect(event.sessionId, shouldReconcileMicMuted)
            val failed = mutex.withLock {
                if (activeSessionId != event.sessionId || _state.value.phase != SessionPhase.RECONNECTING) {
                    return
                }
                if (reconciled.isSuccess) {
                    _state.value = _state.value.copy(phase = SessionPhase.LIVE, error = null)
                    false
                } else {
                    true
                }
            }
            if (failed) {
                endSession("reconnect_reconcile_failed", SessionError.PUBLISH_FAILED, event.sessionId)
            }
        }
    }

    private suspend fun endSession(
        detail: String?,
        error: SessionError?,
        expectedId: Long? = null,
        owner: Job? = null,
    ) = withContext(NonCancellable) {
        val pending = mutex.withLock {
            if (activeSessionId == 0L || (expectedId != null && expectedId != activeSessionId) ||
                (owner != null && starting !== owner)
            ) return@withContext
            activeSessionId = 0L
            val pending = starting
            starting = null
            interactionPolicy.reset()
            _state.value = _state.value.copy(phase = SessionPhase.STOPPING)
            pending
        }
        // STOPPING prevents reuse while the adapter detaches the old resources.
        if (pending !== owner) pending?.cancel()
        try {
            liveSession.stop()
        } finally {
            mutex.withLock {
                _state.value = _state.value.copy(
                    phase = if (error != null) SessionPhase.ERROR else SessionPhase.STOPPED,
                    interactionState = InteractionState(),
                    frameInfo = null,
                    statusDetail = detail,
                    error = error,
                )
            }
        }
    }

    companion object {
        private const val LOCAL_SENDER = "host"
    }
}
