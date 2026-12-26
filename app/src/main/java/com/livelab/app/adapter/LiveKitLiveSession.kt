package com.livelab.app.adapter

import android.content.Context
import com.livelab.app.application.EffectControl
import com.livelab.app.application.LiveSession
import com.livelab.app.domain.CameraFacing
import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FrameDebugInfo
import com.livelab.app.domain.SessionCredentials
import com.livelab.app.domain.SessionEvent
import io.livekit.android.LiveKit
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.participant.AudioTrackPublishOptions
import io.livekit.android.room.participant.VideoTrackPublishOptions
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.LocalAudioTrack
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.LocalVideoTrackOptions
import io.livekit.android.room.track.VideoCaptureParameter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class LiveKitLiveSession(
    private val context: Context,
    private val scope: CoroutineScope,
) : LiveSession, EffectControl {

    private val _events = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 16)
    override val events: Flow<SessionEvent> = _events.asSharedFlow()

    private val _frameInfo = MutableStateFlow<FrameDebugInfo?>(null)
    override val frameInfo: Flow<FrameDebugInfo?> = _frameInfo.asStateFlow()

    private val faceAnalyzer = MediaPipeFaceAnalyzer(context = context.applicationContext)
    private val poseAnalyzer = MediaPipePoseAnalyzer(context = context.applicationContext)
    private val audioMixer = MixerCapturePostProcessor()

    private val videoProcessor = GpuGrayscaleVideoProcessor(
        onFrameInfo = { info -> _frameInfo.value = info },
        faceAnalyzer = faceAnalyzer,
        poseAnalyzer = poseAnalyzer,
    )

    override fun applyEffect(config: EffectConfig) {
        videoProcessor.applyEffect(config)
        audioMixer.updateConfig(config.audioMixConfig)
    }

    private val _previewTrack = MutableStateFlow<LocalVideoTrack?>(null)
    val previewTrack: StateFlow<LocalVideoTrack?> = _previewTrack.asStateFlow()

    private val _activeRoom = MutableStateFlow<Room?>(null)
    val activeRoom: StateFlow<Room?> = _activeRoom.asStateFlow()

    private var room: Room? = null
    private var videoTrack: LocalVideoTrack? = null
    private var audioTrack: LocalAudioTrack? = null
    private var roomEventsJob: Job? = null
    private var activeSessionId: Long = 0L

    override suspend fun startPreview(
        sessionId: Long,
        sourceGeneration: Long,
        facing: CameraFacing,
    ): Result<Unit> = runCatching {
        val currentRoom = ensureRoom(sessionId)
        faceAnalyzer.updateSessionContext(sessionId, sourceGeneration)
        poseAnalyzer.updateSessionContext(sessionId, sourceGeneration)
        if (videoTrack != null) {
            return@runCatching
        }

        val track = currentRoom.localParticipant.createVideoTrack(
            name = CAMERA_TRACK_NAME,
            options = LocalVideoTrackOptions(
                position = facing.toCameraPosition(),
                captureParams = VideoCaptureParameter(
                    width = CAPTURE_WIDTH,
                    height = CAPTURE_HEIGHT,
                    maxFps = CAPTURE_FPS,
                    adaptOutputToDimensions = false,
                ),
            ),
            videoProcessor = videoProcessor,
        )
        track.startCapture()
        videoTrack = track
        _previewTrack.value = track
    }

    override suspend fun connectAndPublish(
        sessionId: Long,
        sourceGeneration: Long,
        credentials: SessionCredentials,
        facing: CameraFacing,
        micMuted: Boolean,
    ): Result<Unit> {
        val currentRoom = try {
            ensureRoom(sessionId)
        } catch (t: Throwable) {
            return Result.failure(t)
        }
        faceAnalyzer.updateSessionContext(sessionId, sourceGeneration)
        poseAnalyzer.updateSessionContext(sessionId, sourceGeneration)

        return try {
            if (videoTrack == null) {
                val track = currentRoom.localParticipant.createVideoTrack(
                    name = CAMERA_TRACK_NAME,
                    options = LocalVideoTrackOptions(
                        position = facing.toCameraPosition(),
                        captureParams = VideoCaptureParameter(
                            width = CAPTURE_WIDTH,
                            height = CAPTURE_HEIGHT,
                            maxFps = CAPTURE_FPS,
                            adaptOutputToDimensions = false,
                        ),
                    ),
                    videoProcessor = videoProcessor,
                )
                track.startCapture()
                videoTrack = track
                _previewTrack.value = track
            }

            currentRoom.connect(
                url = credentials.serverUrl,
                token = credentials.token,
            )

            val existingVideo = checkNotNull(videoTrack) { "Video track missing" }
            currentRoom.localParticipant.publishVideoTrack(
                existingVideo,
                options = VideoTrackPublishOptions(simulcast = false),
            )

            val localAudio = currentRoom.localParticipant.createAudioTrack(name = MIC_TRACK_NAME)
            localAudio.enabled = !micMuted
            audioTrack = localAudio
            currentRoom.localParticipant.publishAudioTrack(
                localAudio,
                options = AudioTrackPublishOptions(
                    dtx = false,
                    red = true,
                ),
            )

            Result.success(Unit)
        } catch (t: Throwable) {
            stop()
            Result.failure(t)
        }
    }

    override suspend fun switchCamera(
        sessionId: Long,
        sourceGeneration: Long,
        targetFacing: CameraFacing,
    ): Result<Unit> = runCatching {
        check(activeSessionId == sessionId) { "Stale session" }
        val track = checkNotNull(videoTrack) { "No active video track" }
        track.switchCamera(position = targetFacing.toCameraPosition())
        faceAnalyzer.updateSessionContext(sessionId, sourceGeneration)
        poseAnalyzer.updateSessionContext(sessionId, sourceGeneration)
    }

    override suspend fun setMicMuted(
        sessionId: Long,
        muted: Boolean,
    ) {
        if (activeSessionId != sessionId) {
            return
        }
        audioTrack?.enabled = !muted
    }

    override suspend fun stop() {
        activeSessionId = 0L
        faceAnalyzer.updateSessionContext(sessionId = 0L, sourceGeneration = 0L)
        poseAnalyzer.updateSessionContext(sessionId = 0L, sourceGeneration = 0L)
        roomEventsJob?.cancel()
        roomEventsJob = null

        val localVideo = videoTrack
        val localAudio = audioTrack
        val currentRoom = room

        videoTrack = null
        audioTrack = null
        _previewTrack.value = null
        room = null
        _activeRoom.value = null

        if (currentRoom != null) {
            runQuietly {
                if (localVideo != null) {
                    currentRoom.localParticipant.unpublishTrack(localVideo)
                }
            }
            runQuietly {
                if (localAudio != null) {
                    currentRoom.localParticipant.unpublishTrack(localAudio)
                }
            }
        }

        runQuietly { localVideo?.stopCapture() }
        runQuietly { videoProcessor.release() }
        runQuietly { localVideo?.dispose() }
        runQuietly { localAudio?.dispose() }
        runQuietly { currentRoom?.disconnect() }
        runQuietly { currentRoom?.release() }
        _frameInfo.value = null
    }

    private fun ensureRoom(sessionId: Long): Room {
        activeSessionId = sessionId
        room?.let { return it }

        val created = LiveKit.create(context.applicationContext)
        created.audioProcessingController.capturePostProcessor = audioMixer
        created.audioProcessingController.bypassCapturePostProcessing = false
        room = created
        _activeRoom.value = created

        roomEventsJob?.cancel()
        roomEventsJob = scope.launch {
            created.events.collect { event ->
                val boundSessionId = activeSessionId
                if (boundSessionId == 0L) return@collect

                when (event) {
                    is RoomEvent.Reconnecting -> {
                        _events.tryEmit(SessionEvent.Reconnecting(boundSessionId))
                    }

                    is RoomEvent.Reconnected -> {
                        _events.tryEmit(SessionEvent.Reconnected(boundSessionId))
                    }

                    is RoomEvent.Disconnected -> {
                        _events.tryEmit(
                            SessionEvent.Disconnected(
                                sessionId = boundSessionId,
                                reason = event.reason.name,
                            ),
                        )
                    }

                    else -> Unit
                }
            }
        }
        return created
    }

    private fun CameraFacing.toCameraPosition(): CameraPosition = when (this) {
        CameraFacing.FRONT -> CameraPosition.FRONT
        CameraFacing.BACK -> CameraPosition.BACK
    }

    private inline fun runQuietly(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            // Best-effort cleanup during stop/teardown.
        }
    }

    companion object {
        const val CAMERA_TRACK_NAME = "livelab-camera"
        const val MIC_TRACK_NAME = "livelab-mic"
        const val CAPTURE_WIDTH = 1280
        const val CAPTURE_HEIGHT = 720
        const val CAPTURE_FPS = 30
    }
}
