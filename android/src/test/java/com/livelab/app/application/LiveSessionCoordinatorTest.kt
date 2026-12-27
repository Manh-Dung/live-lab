package com.livelab.app.application

import com.livelab.app.adapter.publishRequiredTracks
import com.livelab.app.domain.CameraFacing
import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FrameDebugInfo
import com.livelab.app.domain.GiftEvent
import com.livelab.app.domain.InteractionKind
import com.livelab.app.domain.MessageDelivery
import com.livelab.app.domain.ParticipantSummary
import com.livelab.app.domain.PublishCodec
import com.livelab.app.domain.PublishProfile
import com.livelab.app.domain.RoomInteraction
import com.livelab.app.domain.SessionCredentials
import com.livelab.app.domain.SessionError
import com.livelab.app.domain.SessionEvent
import com.livelab.app.domain.SessionPhase
import com.livelab.app.domain.SessionRole
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveSessionCoordinatorTest {

    @Test
    fun startPreview_withoutPermission_reportsErrorAndDoesNotOpenCamera() = runTest {
        val access = FakeSessionAccess(granted = false)
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(access, live, scope = backgroundScope)

        coordinator.startPreview()

        assertEquals(SessionPhase.ERROR, coordinator.state.value.phase)
        assertEquals(SessionError.PERMISSION_DENIED, coordinator.state.value.error)
        assertEquals(0, live.startPreviewCalls)
    }

    @Test
    fun joinRoom_stopWhileAcquiringToken_ignoresLateCredentials() = runTest {
        val gate = CompletableDeferred<Result<SessionCredentials>>()
        val access = FakeSessionAccess(granted = true, pendingCredentials = gate)
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(access, live, scope = backgroundScope)

        val joinJob = launch {
            coordinator.joinRoom("wss://live-lab-qvxfqksb.livekit.cloud", "temp-token")
        }
        runCurrent()
        assertEquals(SessionPhase.CONNECTING, coordinator.state.value.phase)

        coordinator.stop()
        assertEquals(SessionPhase.STOPPED, coordinator.state.value.phase)

        gate.complete(Result.success(SessionCredentials("wss://live-lab-qvxfqksb.livekit.cloud", "temp-token")))
        joinJob.join()

        assertEquals(SessionPhase.STOPPED, coordinator.state.value.phase)
        assertEquals(0, live.connectCalls)
    }

    @Test
    fun stop_calledTwice_isIdempotent() = runTest {
        val access = FakeSessionAccess(granted = true)
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(access, live, scope = backgroundScope)

        coordinator.joinRoom("wss://live-lab-qvxfqksb.livekit.cloud", "temp-token")
        assertEquals(SessionPhase.LIVE, coordinator.state.value.phase)

        coordinator.stop()
        coordinator.stop()

        assertEquals(SessionPhase.STOPPED, coordinator.state.value.phase)
        assertEquals(1, live.stopCalls)
    }

    @Test
    fun switchCamera_incrementsSourceGenerationAndTogglesFacing() = runTest {
        val access = FakeSessionAccess(granted = true)
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(access, live, scope = backgroundScope)

        coordinator.startPreview()
        val initialGen = coordinator.state.value.sourceGeneration
        assertEquals(CameraFacing.FRONT, coordinator.state.value.cameraFacing)
        assertTrue(coordinator.state.value.mirrorPreview)

        coordinator.switchCamera()
        assertEquals(CameraFacing.BACK, coordinator.state.value.cameraFacing)
        assertFalse(coordinator.state.value.mirrorPreview)
        assertEquals(initialGen + 1L, coordinator.state.value.sourceGeneration)
    }

    @Test
    fun onAppBackgrounded_stopsActiveSession() = runTest {
        val access = FakeSessionAccess(granted = true)
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(access, live, scope = backgroundScope)

        coordinator.joinRoom("wss://live-lab-qvxfqksb.livekit.cloud", "temp-token")
        assertEquals(SessionPhase.LIVE, coordinator.state.value.phase)

        coordinator.onAppBackgrounded()
        assertEquals(SessionPhase.STOPPED, coordinator.state.value.phase)
        assertEquals(1, live.stopCalls)
    }

    @Test
    fun connectFailure_stopsAndCleansUp() = runTest {
        val access = FakeSessionAccess(granted = true)
        val live = FakeLiveSession(connectResult = Result.failure(RuntimeException("boom")))
        val coordinator = LiveSessionCoordinator(access, live, scope = backgroundScope)

        coordinator.joinRoom("wss://live-lab-qvxfqksb.livekit.cloud", "temp-token")
        assertEquals(SessionPhase.ERROR, coordinator.state.value.phase)
        assertEquals(SessionError.CONNECT_FAILED, coordinator.state.value.error)
        assertEquals(1, live.stopCalls)
    }

    @Test
    fun setGrayscaleIntensity_clampsAndForwardsToEffectControl() = runTest {
        val access = FakeSessionAccess(granted = true)
        val live = FakeLiveSession()
        var applied = EffectConfig()
        val coordinator = LiveSessionCoordinator(
            access = access,
            liveSession = live,
            effectControl = EffectControl { applied = it },
            scope = backgroundScope,
        )

        coordinator.setGrayscaleIntensity(1.5f)
        assertEquals(1f, coordinator.state.value.effectConfig.grayscaleIntensity)
        assertEquals(1f, applied.grayscaleIntensity)

        coordinator.setGrayscaleIntensity(-0.2f)
        assertEquals(0f, coordinator.state.value.effectConfig.grayscaleIntensity)
        assertEquals(0f, applied.grayscaleIntensity)
    }

    @Test
    fun stopDuringConnect_cancelsWorkAndIgnoresDuplicateStart() = runTest {
        val live = FakeLiveSession()
        val gate = CompletableDeferred<Unit>()
        live.onConnect = { gate.await() }
        val coordinator = LiveSessionCoordinator(FakeSessionAccess(true), live, scope = backgroundScope)
        val first = launch { coordinator.joinRoom("wss://test", "one") }
        runCurrent()
        launch { coordinator.joinRoom("wss://test", "duplicate") }
        launch { coordinator.stop() }
        runCurrent()
        val stoppedBeforeNetwork = first.isCompleted && coordinator.state.value.phase == SessionPhase.STOPPED
        gate.complete(Unit)
        runCurrent()
        assertTrue(stoppedBeforeNetwork)
        assertEquals(1, live.connectCalls)
        assertEquals(1, live.stopCalls)
    }

    @Test
    fun cancelledCaller_releasesPreviewAndDoesNotReportFailure() = runTest {
        val live = FakeLiveSession()
        live.onConnect = { awaitCancellation() }
        val coordinator = LiveSessionCoordinator(FakeSessionAccess(true), live, scope = backgroundScope)
        coordinator.startPreview()
        val join = launch { coordinator.joinRoom("wss://test", "one") }
        runCurrent()
        join.cancel()
        join.join()
        assertEquals(SessionPhase.STOPPED, coordinator.state.value.phase)
        assertEquals(1, live.stopCalls)
    }

    @Test
    fun lateSuccessAfterBackground_cannotStopNewSession() = runTest {
        val live = FakeLiveSession()
        val gate = CompletableDeferred<Unit>()
        live.onConnect = { withContext(NonCancellable) { gate.await() } }
        val coordinator = LiveSessionCoordinator(FakeSessionAccess(true), live, scope = backgroundScope)
        launch { coordinator.joinRoom("wss://test", "one") }
        runCurrent()
        launch { coordinator.onAppBackgrounded() }
        runCurrent()
        val stopped = coordinator.state.value.phase == SessionPhase.STOPPED
        live.onConnect = {}
        launch { coordinator.joinRoom("wss://test", "two") }
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertTrue(stopped)
        assertEquals(2L, coordinator.state.value.sessionId)
        assertEquals(SessionPhase.LIVE, coordinator.state.value.phase)
        assertEquals(1, live.stopCalls)
    }

    @Test
    fun unexpectedConnectException_rollsBackOnce() = runTest {
        val live = FakeLiveSession()
        live.onConnect = { error("connect") }
        val coordinator = LiveSessionCoordinator(FakeSessionAccess(true), live, scope = backgroundScope)
        coordinator.joinRoom("wss://test", "one")
        assertEquals(SessionError.CONNECT_FAILED, coordinator.state.value.error)
        assertEquals(1, live.stopCalls)
    }

    @Test
    fun publishFailure_rollsBackEvenAfterVideoSucceeded() = runTest {
        for (failure in listOf("video", "audio", "exception")) {
            val live = FakeLiveSession()
            var audioOpened = false
            live.onConnect = {
                publishRequiredTracks(
                    video = { failure != "video" },
                    audio = {
                        audioOpened = true
                        if (failure == "exception") error("audio")
                        false
                    },
                )
            }
            val coordinator = LiveSessionCoordinator(FakeSessionAccess(true), live, scope = backgroundScope)
            coordinator.startPreview()
            coordinator.joinRoom("wss://test", "one")
            assertEquals(failure != "video", audioOpened)
            assertEquals(SessionPhase.ERROR, coordinator.state.value.phase)
            assertEquals(SessionError.PUBLISH_FAILED, coordinator.state.value.error)
            live.emitParticipants(emptyList())
            coordinator.stop()
            assertEquals(1, live.stopCalls)
        }
    }

    @Test
    fun stopDuringEitherPublication_doesNotContinueAfterLateReturn() = runTest {
        for (pauseVideo in listOf(true, false)) {
            val gate = CompletableDeferred<Unit>()
            var audioOpened = false
            val live = FakeLiveSession()
            live.onConnect = {
                publishRequiredTracks(
                    video = {
                        if (pauseVideo) withContext(NonCancellable) { gate.await() }
                        true
                    },
                    audio = {
                        audioOpened = true
                        withContext(NonCancellable) { gate.await() }
                        true
                    },
                )
            }
            val coordinator = LiveSessionCoordinator(FakeSessionAccess(true), live, scope = backgroundScope)
            val join = launch { coordinator.joinRoom("wss://test", "one") }
            runCurrent()
            live.emitParticipants(emptyList())
            coordinator.stop()
            gate.complete(Unit)
            join.join()
            assertEquals(!pauseVideo, audioOpened)
            assertEquals(1, live.stopCalls)
            assertEquals(SessionPhase.STOPPED, coordinator.state.value.phase)
        }
    }

    @Test
    fun oldDisconnectAfterRestart_doesNotCloseCurrentRoom() = runTest {
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(FakeSessionAccess(true), live, scope = backgroundScope)
        runCurrent()
        repeat(5) {
            coordinator.startPreview()
            coordinator.switchCamera()
            coordinator.joinRoom("wss://test", "one")
            live.disconnect(coordinator.state.value.sessionId - 1)
            runCurrent()
            assertEquals(SessionPhase.LIVE, coordinator.state.value.phase)
            live.emitParticipants(emptyList())
            coordinator.stop()
            live.emitParticipants(emptyList())
            coordinator.stop()
        }
        assertEquals(5, live.stopCalls)
        assertEquals(5, live.connectCalls)
    }

    @Test
    fun unavailableCamera_releasesRoomAndAllowsRetry() = runTest {
        val live = FakeLiveSession()
        live.previewResult = Result.failure(NotImplementedError())
        val coordinator = LiveSessionCoordinator(FakeSessionAccess(true), live, scope = backgroundScope)
        coordinator.startPreview()
        assertEquals(SessionError.PUBLISH_FAILED, coordinator.state.value.error)
        assertEquals(1, live.stopCalls)
        live.previewResult = Result.success(Unit)
        coordinator.startPreview()
        assertEquals(SessionPhase.PREVIEW, coordinator.state.value.phase)
        assertEquals(2L, coordinator.state.value.sessionId)
        coordinator.stop()
        assertEquals(2, live.stopCalls)
    }

    @Test
    fun permanentPermissionDenial_setsFlagAndClearsWhenGranted() = runTest {
        val access = FakeSessionAccess(false)
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(access, live, scope = backgroundScope)
        coordinator.refreshPermissions(permanentlyDenied = true)
        assertTrue(coordinator.state.value.permissionsPermanentlyDenied)
        access.granted = true
        coordinator.refreshPermissions()
        assertTrue(coordinator.state.value.hasPermissions)
        assertEquals(false, coordinator.state.value.permissionsPermanentlyDenied)
    }

    @Test
    fun reconnect_reconcilesMicMuteAndStopsOnMismatch() = runTest {
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(FakeSessionAccess(true), live, scope = backgroundScope)
        runCurrent()
        coordinator.joinRoom("wss://test", "one")
        coordinator.toggleMicMute()
        val sid = coordinator.state.value.sessionId
        live.emit(SessionEvent.Reconnecting(sid))
        runCurrent()
        assertEquals(SessionPhase.RECONNECTING, coordinator.state.value.phase)
        live.emit(SessionEvent.Reconnected(sid))
        runCurrent()
        assertEquals(SessionPhase.LIVE, coordinator.state.value.phase)
        assertEquals(listOf(sid to true), live.reconcileCalls)

        live.reconcileResult = Result.failure(IllegalStateException("missing track"))
        live.emit(SessionEvent.Reconnecting(sid))
        runCurrent()
        live.emit(SessionEvent.Reconnected(sid))
        runCurrent()
        assertEquals(SessionPhase.ERROR, coordinator.state.value.phase)
        assertEquals(SessionError.PUBLISH_FAILED, coordinator.state.value.error)
        assertEquals(1, live.stopCalls)
    }

    @Test
    fun stopDuringReconnect_ignoresLateReconnectedEvent() = runTest {
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(FakeSessionAccess(true), live, scope = backgroundScope)
        runCurrent()
        coordinator.joinRoom("wss://test", "one")
        val sid = coordinator.state.value.sessionId
        live.emit(SessionEvent.Reconnecting(sid))
        runCurrent()
        assertEquals(SessionPhase.RECONNECTING, coordinator.state.value.phase)
        coordinator.stop()
        live.emit(SessionEvent.Reconnected(sid))
        runCurrent()
        assertEquals(SessionPhase.STOPPED, coordinator.state.value.phase)
        assertEquals(1, live.stopCalls)
        assertTrue(live.reconcileCalls.isEmpty())
    }

    @Test
    fun twentyHeartTapsInOneSecond_countsLocallyAndSendsAtMostFourBatches() = runTest {
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(
            access = FakeSessionAccess(true),
            liveSession = live,
            scope = backgroundScope,
            clockMs = { testScheduler.currentTime },
        )
        runCurrent()
        coordinator.joinRoom("wss://test", "one")
        runCurrent()

        repeat(20) {
            coordinator.sendHeart()
            advanceTimeBy(50L)
            runCurrent()
        }
        advanceTimeBy(300L)
        runCurrent()

        assertEquals(20, coordinator.state.value.interactionState.heartCount)
        assertTrue("Expected <= 4 heart batches, got ${live.sentInteractions.size}", live.sentInteractions.size <= 4)
        assertEquals(20, live.sentInteractions.sumOf { it.count })
    }

    @Test
    fun incomingChatFlood_capsQueueExpiresSilentlyAndIgnoresStaleSession() = runTest {
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(
            access = FakeSessionAccess(true),
            liveSession = live,
            scope = backgroundScope,
            clockMs = { testScheduler.currentTime },
        )
        runCurrent()
        coordinator.joinRoom("wss://test", "one")
        val sid = coordinator.state.value.sessionId
        runCurrent()

        repeat(100) { idx ->
            live.emitInteraction(
                RoomInteraction("c-$idx", InteractionKind.CHAT, "viewer", "msg $idx", testScheduler.currentTime, sid),
            )
        }
        live.emitInteraction(
            RoomInteraction("old-1", InteractionKind.CHAT, "viewer", "stale", testScheduler.currentTime, sid - 1),
        )
        runCurrent()
        advanceTimeBy(120L)
        runCurrent()

        val stateAfterBurst = coordinator.state.value.interactionState
        assertEquals(6, stateAfterBurst.messages.size)
        assertTrue(stateAfterBurst.droppedOverflow > 0)

        advanceTimeBy(30_100L)
        runCurrent()
        assertTrue(coordinator.state.value.interactionState.messages.isEmpty())
    }

    @Test
    fun failedChat_marksFailedAndRetriesWithSameId() = runTest {
        val live = FakeLiveSession()
        live.sendInteractionResult = Result.failure(IllegalStateException("network down"))
        val coordinator = LiveSessionCoordinator(
            access = FakeSessionAccess(true),
            liveSession = live,
            scope = backgroundScope,
            clockMs = { testScheduler.currentTime },
        )
        runCurrent()
        coordinator.joinRoom("wss://test", "one")
        runCurrent()

        assertTrue(coordinator.sendChat("hello 10d"))
        val failedMsg = coordinator.state.value.interactionState.messages.single()
        assertEquals(MessageDelivery.FAILED, failedMsg.delivery)

        live.sendInteractionResult = Result.success(Unit)
        advanceTimeBy(600L)
        assertTrue(coordinator.sendChat(failedMsg.text, retryId = failedMsg.id))
        val retriedMsg = coordinator.state.value.interactionState.messages.single()
        assertEquals(MessageDelivery.SENT, retriedMsg.delivery)
        assertEquals(failedMsg.id, retriedMsg.id)
        assertEquals(2, live.sentInteractions.size)
        assertEquals(live.sentInteractions[0].id, live.sentInteractions[1].id)
    }

    @Test
    fun viewerRole_joinsWithoutPermissionsAndHandlesFiveRejoins() = runTest {
        val access = FakeSessionAccess(granted = false)
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(access, live, scope = backgroundScope)
        runCurrent()
        coordinator.setRole(SessionRole.VIEWER)
        assertFalse(coordinator.state.value.capabilities.canPublish)
        assertTrue(coordinator.state.value.capabilities.canSubscribe)

        repeat(5) {
            coordinator.joinRoom("wss://test", "viewer-token")
            runCurrent()
            assertEquals(SessionPhase.LIVE, coordinator.state.value.phase)
            coordinator.startPreview()
            coordinator.switchCamera()
            live.emitParticipants(
                listOf(ParticipantSummary("host-1", isHost = true, hasVideo = true, hasAudio = true)),
            )
            runCurrent()
            assertTrue(coordinator.state.value.hostConnected)
            assertEquals(1, coordinator.state.value.participants.size)
            live.emitParticipants(emptyList())
            coordinator.stop()
            runCurrent()
            assertFalse(coordinator.state.value.hostConnected)
            assertTrue(coordinator.state.value.participants.isEmpty())
        }
        assertEquals(5, live.viewerConnectCalls)
        assertEquals(0, live.connectCalls)
        assertEquals(0, live.startPreviewCalls)
        assertEquals(5, live.stopCalls)
    }

    @Test
    fun publishProfile_defaultsToSingleLayerVp8AndLocksWhileInRoom() = runTest {
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(FakeSessionAccess(true), live, scope = backgroundScope)
        runCurrent()
        assertEquals(PublishProfile(PublishCodec.VP8, simulcast = false, dynacast = false, adaptiveStream = false), coordinator.state.value.publishProfile)

        val h264Single = PublishProfile(PublishCodec.H264, simulcast = false, dynacast = false, adaptiveStream = false)
        coordinator.setPublishProfile(h264Single)
        coordinator.joinRoom("wss://test", "one")
        runCurrent()
        assertEquals(h264Single, live.lastPublishProfile)

        coordinator.setPublishProfile(PublishProfile(PublishCodec.VP8, simulcast = true))
        assertEquals(h264Single, coordinator.state.value.publishProfile)
        coordinator.stop()
    }

    private class FakeSessionAccess(
        var granted: Boolean,
        private val pendingCredentials: CompletableDeferred<Result<SessionCredentials>>? = null,
    ) : SessionAccess {
        override fun hasMediaPermissions(): Boolean = granted

        override suspend fun acquireCredentials(
            serverUrl: String,
            rawToken: String,
        ): Result<SessionCredentials> {
            return pendingCredentials?.await()
                ?: Result.success(SessionCredentials(serverUrl, rawToken))
        }
    }

    private class FakeLiveSession(
        private val connectResult: Result<Unit> = Result.success(Unit),
    ) : LiveSession {
        private val _events = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 8)
        override val events: Flow<SessionEvent> = _events

        suspend fun disconnect(id: Long) {
            _events.emit(SessionEvent.Disconnected(id))
        }

        suspend fun emit(event: SessionEvent) {
            _events.emit(event)
        }

        private val _interactions = MutableSharedFlow<RoomInteraction>(extraBufferCapacity = 128)
        override val interactions: Flow<RoomInteraction> = _interactions

        suspend fun emitInteraction(interaction: RoomInteraction) {
            _interactions.emit(interaction)
        }

        private val _participants = MutableStateFlow<List<ParticipantSummary>>(emptyList())
        override val participants: Flow<List<ParticipantSummary>> = _participants

        fun emitParticipants(list: List<ParticipantSummary>) {
            _participants.value = list
        }

        var viewerConnectCalls = 0

        override suspend fun connectAsViewer(
            sessionId: Long,
            credentials: SessionCredentials,
        ): Result<Unit> {
            viewerConnectCalls += 1
            return Result.success(Unit)
        }

        var sendInteractionResult = Result.success(Unit)
        val sentInteractions = mutableListOf<RoomInteraction>()
        val incomingGifts = MutableSharedFlow<GiftEvent>(extraBufferCapacity = 16)
        override val gifts: Flow<GiftEvent> = incomingGifts
        val sentGifts = mutableListOf<GiftEvent>()

        override suspend fun sendInteraction(
            sessionId: Long,
            interaction: RoomInteraction,
        ): Result<Unit> {
            sentInteractions += interaction
            return sendInteractionResult
        }

        override suspend fun sendGift(
            sessionId: Long,
            gift: GiftEvent,
        ): Result<Unit> {
            sentGifts += gift
            return Result.success(Unit)
        }

        private val _frameInfo = MutableStateFlow<FrameDebugInfo?>(null)
        override val frameInfo: Flow<FrameDebugInfo?> = _frameInfo

        var previewResult = Result.success(Unit)
        var reconcileResult = Result.success(Unit)
        val reconcileCalls = mutableListOf<Pair<Long, Boolean>>()
        var startPreviewCalls = 0
        var onConnect: suspend () -> Unit = {}
        var connectCalls = 0
        var stopCalls = 0

        override suspend fun startPreview(
            sessionId: Long,
            sourceGeneration: Long,
            facing: CameraFacing,
        ): Result<Unit> {
            startPreviewCalls += 1
            return previewResult
        }

        var lastPublishProfile: PublishProfile? = null

        override suspend fun connectAndPublish(
            sessionId: Long,
            sourceGeneration: Long,
            credentials: SessionCredentials,
            facing: CameraFacing,
            micMuted: Boolean,
            publishProfile: PublishProfile,
        ): Result<Unit> {
            connectCalls += 1
            lastPublishProfile = publishProfile
            onConnect()
            return connectResult
        }

        override suspend fun switchCamera(
            sessionId: Long,
            sourceGeneration: Long,
            targetFacing: CameraFacing,
        ): Result<Unit> = Result.success(Unit)

        override suspend fun setMicMuted(sessionId: Long, muted: Boolean) = Unit

        override suspend fun reconcileAfterReconnect(
            sessionId: Long,
            micMuted: Boolean,
        ): Result<Unit> {
            reconcileCalls += sessionId to micMuted
            return reconcileResult
        }

        override suspend fun stop() {
            stopCalls += 1
        }
    }

    @Test
    fun pkGifts_deduplicateBlockLocallyAndResetOnStop() = runTest {
        val access = FakeSessionAccess(granted = true)
        val live = FakeLiveSession()
        val coordinator = LiveSessionCoordinator(access, live, scope = backgroundScope)

        coordinator.joinRoom("wss://live-lab-qvxfqksb.livekit.cloud", "temp-token")
        val sid = coordinator.state.value.sessionId
        runCurrent()

        val g1 = GiftEvent(id = "gift-1", sessionId = sid, sender = "guest-a", targetIdentity = "host", points = 5)
        live.incomingGifts.emit(g1)
        live.incomingGifts.emit(g1) // duplicate ignored
        live.incomingGifts.emit(g1.copy(id = "gift-stale", sessionId = sid + 99L)) // wrong session ignored
        runCurrent()

        assertEquals(5, coordinator.state.value.pkState.scoresByTarget["host"])
        assertEquals(1, coordinator.state.value.pkState.droppedDuplicates)

        // Local block drops subsequent gifts from guest-a without touching service moderation set.
        coordinator.toggleLocalBlock("guest-a")
        live.incomingGifts.emit(g1.copy(id = "gift-2"))
        runCurrent()
        assertEquals(5, coordinator.state.value.pkState.scoresByTarget["host"])
        assertTrue("guest-a" in coordinator.state.value.pkState.blockedLocalIdentities)
        assertTrue(coordinator.state.value.pkState.mutedServiceIdentities.isEmpty())

        // Sending a gift records locally and emits through adapter.
        assertTrue(coordinator.sendGift(targetIdentity = "host", points = 5))
        assertEquals(10, coordinator.state.value.pkState.scoresByTarget["host"])
        assertEquals(1, live.sentGifts.size)

        // Stop clears PK score and block state.
        coordinator.stop()
        assertTrue(coordinator.state.value.pkState.scoresByTarget.isEmpty())
        assertEquals(0, coordinator.state.value.pkState.droppedDuplicates)
    }
}
