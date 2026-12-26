package com.livelab.app.application

import com.livelab.app.domain.CameraFacing
import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FrameDebugInfo
import com.livelab.app.domain.SessionCredentials
import com.livelab.app.domain.SessionError
import com.livelab.app.domain.SessionEvent
import com.livelab.app.domain.SessionPhase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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

        private val _frameInfo = MutableStateFlow<FrameDebugInfo?>(null)
        override val frameInfo: Flow<FrameDebugInfo?> = _frameInfo

        var startPreviewCalls = 0
        var connectCalls = 0
        var stopCalls = 0

        override suspend fun startPreview(
            sessionId: Long,
            sourceGeneration: Long,
            facing: CameraFacing,
        ): Result<Unit> {
            startPreviewCalls += 1
            return Result.success(Unit)
        }

        override suspend fun connectAndPublish(
            sessionId: Long,
            sourceGeneration: Long,
            credentials: SessionCredentials,
            facing: CameraFacing,
            micMuted: Boolean,
        ): Result<Unit> {
            connectCalls += 1
            return connectResult
        }

        override suspend fun switchCamera(
            sessionId: Long,
            sourceGeneration: Long,
            targetFacing: CameraFacing,
        ): Result<Unit> = Result.success(Unit)

        override suspend fun setMicMuted(sessionId: Long, muted: Boolean) = Unit

        override suspend fun stop() {
            stopCalls += 1
        }
    }
}
