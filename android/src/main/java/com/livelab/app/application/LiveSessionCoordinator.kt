package com.livelab.app.application

import com.livelab.app.domain.ColorPreset
import com.livelab.app.domain.CubeLut
import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FaceOverlayMode
import com.livelab.app.domain.GiftEvent
import com.livelab.app.domain.InteractionKind
import com.livelab.app.domain.InteractionPolicy
import com.livelab.app.domain.InteractionState
import com.livelab.app.domain.MessageDelivery
import com.livelab.app.domain.ModerationScope
import com.livelab.app.domain.PkScoreLedger
import com.livelab.app.domain.PkScoreState
import com.livelab.app.domain.PublishProfile
import com.livelab.app.domain.RoomInteraction
import com.livelab.app.domain.SessionError
import com.livelab.app.domain.SessionEvent
import com.livelab.app.domain.SessionPhase
import com.livelab.app.domain.SessionRole
import com.livelab.app.domain.SessionState
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onEventLog: (String) -> Unit = {},
) {
    private val mutex = Mutex()
    private val interactionPolicy = InteractionPolicy()
    private val pkScoreLedger = PkScoreLedger()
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
            liveSession.stats.collect { snapshot ->
                mutex.withLock {
                    if (activeSessionId == 0L) return@withLock
                    _state.value = _state.value.copy(stats = snapshot)
                }
            }
        }
        scope.launch {
            liveSession.interactions.collect { incoming ->
                applyInteraction(incoming)
            }
        }
        scope.launch {
            liveSession.gifts.collect { gift ->
                mutex.withLock {
                    if (activeSessionId == 0L) return@withLock
                    val nextPk = pkScoreLedger.applyGift(_state.value.pkState, gift, activeSessionId)
                    _state.value = _state.value.copy(pkState = nextPk)
                }
            }
        }
        scope.launch {
            liveSession.participants.collect { list ->
                mutex.withLock {
                    if (activeSessionId == 0L) return@withLock
                    _state.value = _state.value.copy(
                        participants = list,
                        hostConnected = list.any { it.hasVideo || it.hasAudio },
                    )
                }
            }
        }
    }

    private var starting: Job? = null
    private var heartFlushJob: Job? = null
    private var chatBatchJob: Job? = null
    private var expiryJob: Job? = null
    private val pendingChatBatch = ArrayDeque<RoomInteraction>(InteractionPolicy.MAX_CHAT_BATCH)

    suspend fun setRole(role: SessionRole) = mutex.withLock {
        val current = _state.value
        if (starting != null || current.isPreviewActive || current.isInRoom) return@withLock
        _state.value = current.copy(
            role = role,
            capabilities = role.defaultCapabilities(),
            error = null,
        )
    }

    suspend fun setPublishProfile(profile: PublishProfile) = mutex.withLock {
        val current = _state.value
        if (starting != null || current.isPreviewActive || current.isInRoom) return@withLock
        _state.value = current.copy(publishProfile = profile)
    }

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
            val isViewer = current.role == SessionRole.VIEWER
            if (starting != null || current.isInRoom || current.phase == SessionPhase.STOPPING ||
                (previewOnly && (current.isPreviewActive || isViewer))
            ) return@coroutineScope

            val reusePreview = !isViewer && current.phase == SessionPhase.PREVIEW
            val next = current.copy(
                sessionId = if (reusePreview) current.sessionId else current.sessionId + 1,
                sourceGeneration = if (reusePreview) current.sourceGeneration else current.sourceGeneration + 1,
                phase = if (previewOnly) SessionPhase.PREPARING else SessionPhase.CONNECTING,
                hasPermissions = if (isViewer) current.hasPermissions else access.hasMediaPermissions(),
                capabilities = current.role.defaultCapabilities(),
                participants = emptyList(),
                hostConnected = false,
                statusDetail = null,
                error = null,
            )
            starting = attempt
            activeSessionId = next.sessionId
            _state.value = next
            next
        }

        val isViewer = pending.role == SessionRole.VIEWER
        var failure = SessionError.PERMISSION_DENIED
        try {
            if (!isViewer && !pending.hasPermissions) {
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
                if (isViewer) {
                    liveSession.connectAsViewer(pending.sessionId, credentials).getOrThrow()
                } else {
                    liveSession.connectAndPublish(
                        pending.sessionId, pending.sourceGeneration, credentials,
                        pending.cameraFacing, pending.isMicMuted, pending.publishProfile,
                    ).getOrThrow()
                }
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
        if (starting != null || _state.value.phase == SessionPhase.STOPPING || _state.value.role == SessionRole.VIEWER) {
            return@withLock
        }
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
        if (starting != null || _state.value.phase == SessionPhase.STOPPING || _state.value.role == SessionRole.VIEWER) {
            return@withLock
        }
        val current = _state.value
        val nextMuted = !current.isMicMuted
        if (current.isInRoom) {
            liveSession.setMicMuted(
                sessionId = current.sessionId,
                muted = nextMuted,
            )
        }
        _state.value = current.copy(isMicMuted = nextMuted)
        onEventLog("t=${clockMs()} sid=${current.sessionId} mic_muted=$nextMuted")
    }

    fun setGrayscaleIntensity(intensity: Float) {
        val current = _state.value
        val config = current.effectConfig.copy(grayscaleIntensity = intensity.coerceIn(0f, 1f))
        _state.value = current.copy(effectConfig = config)
        effectControl.applyEffect(config)
    }

    fun setContrast(contrast: Float) {
        val current = _state.value
        val clamped = contrast.coerceIn(EffectConfig.MIN_CONTRAST, EffectConfig.MAX_CONTRAST)
        val config = current.effectConfig.copy(contrast = clamped)
        _state.value = current.copy(effectConfig = config)
        effectControl.applyEffect(config)
    }

    fun setSkinSmoothing(intensity: Float) {
        val current = _state.value
        val config = current.effectConfig.copy(skinSmoothing = intensity.coerceIn(0f, 1f))
        _state.value = current.copy(effectConfig = config)
        effectControl.applyEffect(config)
    }

    fun setColorPreset(preset: ColorPreset) {
        val current = _state.value
        val config = current.effectConfig.copy(colorPreset = preset)
        _state.value = current.copy(effectConfig = config)
        effectControl.applyEffect(config)
    }

    fun setCubeLut(lut: CubeLut?) {
        val current = _state.value
        val config = current.effectConfig.copy(cubeLut = lut)
        _state.value = current.copy(effectConfig = config)
        effectControl.applyEffect(config)
    }

    fun setWarpStrength(strength: Float) {
        val current = _state.value
        val config = current.effectConfig.copy(
            warpStrength = strength.coerceIn(EffectConfig.MIN_WARP, EffectConfig.MAX_WARP),
        )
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

    suspend fun sendChat(rawText: String, retryId: String? = null): Boolean {
        val text = rawText.trim()
        if (text.isEmpty()) return false
        val nowMs = clockMs()
        val sessionId: Long
        val interaction: RoomInteraction
        val isInRoom: Boolean
        mutex.withLock {
            if (!_state.value.capabilities.canPublishData) return false
            if (!interactionPolicy.canSend(InteractionKind.CHAT, nowMs)) return false
            sessionId = activeSessionId
            isInRoom = _state.value.isInRoom
            val id = retryId ?: UUID.randomUUID().toString()
            interaction = RoomInteraction(
                id = id,
                kind = InteractionKind.CHAT,
                sender = if (_state.value.role == SessionRole.VIEWER) VIEWER_SENDER else LOCAL_SENDER,
                text = text.take(InteractionPolicy.MAX_CHAT_LENGTH),
                timestampMs = nowMs,
                sessionId = sessionId,
                delivery = if (isInRoom && sessionId != 0L) MessageDelivery.SENDING else MessageDelivery.SENT,
            )
            val currentInteraction = _state.value.interactionState
            val next = if (retryId != null && currentInteraction.messages.any { it.id == retryId }) {
                interactionPolicy.markDelivery(currentInteraction, retryId, interaction.delivery)
            } else {
                interactionPolicy.applyIncoming(currentInteraction, interaction, nowMs, sessionId)
            }
            _state.value = _state.value.copy(interactionState = next)
            scheduleExpiryLocked(next, nowMs)
        }
        if (sessionId != 0L && isInRoom) {
            val result = liveSession.sendInteraction(sessionId, interaction)
            val delivery = if (result.isSuccess) MessageDelivery.SENT else MessageDelivery.FAILED
            mutex.withLock {
                if (activeSessionId == sessionId) {
                    val updated = interactionPolicy.markDelivery(_state.value.interactionState, interaction.id, delivery)
                    _state.value = _state.value.copy(interactionState = updated)
                }
            }
        }
        return true
    }

    suspend fun sendHeart() {
        val sessionId: Long
        mutex.withLock {
            if (!_state.value.capabilities.canPublishData) return
            sessionId = activeSessionId
            val current = _state.value.interactionState
            _state.value = _state.value.copy(
                interactionState = current.copy(heartCount = current.heartCount + 1),
            )
            interactionPolicy.recordHeartTap()
            if (sessionId != 0L && _state.value.isInRoom && heartFlushJob?.isActive != true) {
                heartFlushJob = scope.launch {
                    delay(InteractionPolicy.HEART_WINDOW_MS)
                    flushPendingHearts()
                }
            }
        }
    }

    suspend fun sendGift(targetIdentity: String = LOCAL_SENDER, points: Int = 5): Boolean {
        val sessionId: Long
        val gift: GiftEvent
        val isInRoom: Boolean
        mutex.withLock {
            if (!_state.value.capabilities.canPublishData) return false
            if (targetIdentity.isBlank() || points !in 1..PkScoreLedger.MAX_GIFT_POINTS) return false
            sessionId = activeSessionId
            isInRoom = _state.value.isInRoom
            val sender = if (_state.value.role == SessionRole.VIEWER) VIEWER_SENDER else LOCAL_SENDER
            gift = GiftEvent(
                id = UUID.randomUUID().toString(),
                sessionId = sessionId,
                sender = sender,
                targetIdentity = targetIdentity,
                points = points,
            )
            if (sessionId != 0L) {
                val nextPk = pkScoreLedger.applyGift(_state.value.pkState, gift, sessionId)
                _state.value = _state.value.copy(pkState = nextPk)
            }
        }
        if (sessionId != 0L && isInRoom) {
            return liveSession.sendGift(sessionId, gift).isSuccess
        }
        return true
    }

    suspend fun toggleLocalBlock(identity: String) = mutex.withLock {
        if (identity.isBlank()) return@withLock
        val current = _state.value.pkState
        val isBlocked = identity in current.blockedLocalIdentities
        val next = pkScoreLedger.applyModeration(
            current = current,
            identity = identity,
            scope = ModerationScope.LOCAL_BLOCK,
            enabled = !isBlocked,
        )
        _state.value = _state.value.copy(pkState = next)
    }

    private suspend fun flushPendingHearts() {
        val payload: Pair<Long, RoomInteraction>? = mutex.withLock {
            val sessionId = activeSessionId
            if (sessionId == 0L || !_state.value.isInRoom) {
                heartFlushJob = null
                return@withLock null
            }
            val nowMs = clockMs()
            val delta = interactionPolicy.takePendingHearts(nowMs)
            if (delta <= 0) {
                heartFlushJob = null
                return@withLock null
            }
            val event = RoomInteraction(
                id = UUID.randomUUID().toString(),
                kind = InteractionKind.HEART,
                sender = LOCAL_SENDER,
                timestampMs = nowMs,
                sessionId = sessionId,
                count = delta,
            )
            heartFlushJob = if (interactionPolicy.pendingHeartCount() > 0) {
                scope.launch {
                    delay(InteractionPolicy.HEART_WINDOW_MS)
                    flushPendingHearts()
                }
            } else {
                null
            }
            sessionId to event
        }
        if (payload != null) {
            liveSession.sendInteraction(payload.first, payload.second)
        }
    }

    private suspend fun applyInteraction(event: RoomInteraction) = mutex.withLock {
        if (event.kind == InteractionKind.CHAT) {
            if (pendingChatBatch.size >= InteractionPolicy.MAX_CHAT_BATCH) {
                val current = _state.value.interactionState
                _state.value = _state.value.copy(
                    interactionState = current.copy(droppedOverflow = current.droppedOverflow + 1),
                )
                return@withLock
            }
            pendingChatBatch.addLast(event)
            if (chatBatchJob?.isActive != true) {
                chatBatchJob = scope.launch {
                    delay(InteractionPolicy.CHAT_BATCH_MS)
                    flushChatBatch()
                }
            }
            return@withLock
        }
        val nowMs = clockMs()
        val next = interactionPolicy.applyIncoming(_state.value.interactionState, event, nowMs, activeSessionId)
        _state.value = _state.value.copy(interactionState = next)
        scheduleExpiryLocked(next, nowMs)
    }

    private suspend fun flushChatBatch() = mutex.withLock {
        chatBatchJob = null
        if (pendingChatBatch.isEmpty()) return@withLock
        val nowMs = clockMs()
        var next = _state.value.interactionState
        while (pendingChatBatch.isNotEmpty()) {
            val event = pendingChatBatch.removeFirst()
            next = interactionPolicy.applyIncoming(next, event, nowMs, activeSessionId)
        }
        _state.value = _state.value.copy(interactionState = next)
        scheduleExpiryLocked(next, nowMs)
    }

    private fun scheduleExpiryLocked(interactionState: InteractionState, nowMs: Long) {
        expiryJob?.cancel()
        val delayMs = interactionPolicy.nextExpiryDelayMs(interactionState, nowMs) ?: run {
            expiryJob = null
            return
        }
        expiryJob = scope.launch {
            delay(delayMs)
            mutex.withLock {
                val currentNow = clockMs()
                val pruned = interactionPolicy.pruneExpired(_state.value.interactionState, currentNow)
                _state.value = _state.value.copy(interactionState = pruned)
                scheduleExpiryLocked(pruned, currentNow)
            }
        }
    }

    suspend fun stop(statusDetail: String? = null, error: SessionError? = null) =
        endSession(statusDetail, error)

    suspend fun onAppBackgrounded() = endSession("backgrounded", null)

    private suspend fun handleExternalEvent(event: SessionEvent) {
        if (event is SessionEvent.Disconnected) {
            onEventLog("t=${clockMs()} sid=${event.sessionId} event=DISCONNECTED reason=${event.reason ?: "none"}")
            endSession(event.reason, null, event.sessionId)
            return
        }
        val shouldReconcileMicMuted = mutex.withLock {
            if (activeSessionId == 0L || event.sessionId != activeSessionId) return
            val current = _state.value
            if (event is SessionEvent.Reconnecting && current.phase == SessionPhase.LIVE) {
                _state.value = current.copy(phase = SessionPhase.RECONNECTING)
                onEventLog("t=${clockMs()} sid=${event.sessionId} event=RECONNECTING mic_muted=${current.isMicMuted}")
                null
            } else if (event is SessionEvent.Reconnected && current.phase == SessionPhase.RECONNECTING) {
                onEventLog("t=${clockMs()} sid=${event.sessionId} event=RECONNECTED_START mic_muted=${current.isMicMuted}")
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
                    val current = _state.value
                    _state.value = current.copy(
                        phase = SessionPhase.LIVE,
                        error = null,
                        interactionState = current.interactionState.copy(hasReconnectGap = true),
                    )
                    onEventLog("t=${clockMs()} sid=${event.sessionId} event=RECONNECTED_LIVE mic_muted=${current.isMicMuted}")
                    false
                } else {
                    onEventLog("t=${clockMs()} sid=${event.sessionId} event=RECONNECTED_FAIL")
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
            heartFlushJob?.cancel()
            heartFlushJob = null
            chatBatchJob?.cancel()
            chatBatchJob = null
            expiryJob?.cancel()
            expiryJob = null
            pendingChatBatch.clear()
            interactionPolicy.reset()
            pkScoreLedger.reset()
            _state.value = _state.value.copy(phase = SessionPhase.STOPPING)
            onEventLog("t=${clockMs()} sid=${expectedId ?: _state.value.sessionId} phase=STOPPING detail=${detail ?: "none"} err=${error?.name ?: "none"}")
            pending
        }
        // STOPPING prevents reuse while the adapter detaches the old resources.
        if (pending !== owner) pending?.cancel()
        try {
            liveSession.stop()
        } finally {
            mutex.withLock {
                val finalPhase = if (error != null) SessionPhase.ERROR else SessionPhase.STOPPED
                _state.value = _state.value.copy(
                    phase = finalPhase,
                    interactionState = InteractionState(),
                    pkState = PkScoreState(),
                    participants = emptyList(),
                    hostConnected = false,
                    frameInfo = null,
                    stats = null,
                    statusDetail = detail,
                    error = error,
                )
                onEventLog("t=${clockMs()} sid=${expectedId ?: _state.value.sessionId} phase=${finalPhase.name} detail=${detail ?: "none"} err=${error?.name ?: "none"}")
            }
        }
    }

    companion object {
        private const val LOCAL_SENDER = "host"
        private const val VIEWER_SENDER = "viewer"
    }
}
