package com.livelab.app.adapter

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.livelab.app.application.EffectControl
import com.livelab.app.application.LiveSession
import com.livelab.app.application.PublishFailure
import com.livelab.app.application.requirePreview
import com.livelab.app.domain.AudioBands
import com.livelab.app.domain.AudioSpectrum
import com.livelab.app.domain.BitrateBaseline
import com.livelab.app.domain.CameraFacing
import com.livelab.app.domain.CubeLut
import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FrameDebugInfo
import com.livelab.app.domain.GiftEvent
import com.livelab.app.domain.InteractionKind
import com.livelab.app.domain.InteractionPolicy
import com.livelab.app.domain.MetricSource
import com.livelab.app.domain.ParticipantSummary
import com.livelab.app.domain.PkScoreLedger
import com.livelab.app.domain.PublishCodec
import com.livelab.app.domain.PublishProfile
import com.livelab.app.domain.RoomInteraction
import com.livelab.app.domain.RtcStatEntry
import com.livelab.app.domain.SessionCredentials
import com.livelab.app.domain.SessionEvent
import com.livelab.app.domain.SessionStatsSnapshot
import com.livelab.app.domain.ThermalLevel
import com.livelab.app.domain.parseRtcStatsSample
import org.json.JSONObject
import io.livekit.android.LiveKit
import io.livekit.android.RoomOptions
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.participant.AudioTrackPublishOptions
import io.livekit.android.room.participant.VideoTrackPublishOptions
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.DataPublishReliability
import io.livekit.android.room.track.LocalAudioTrack
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.LocalVideoTrackOptions
import io.livekit.android.room.track.RemoteVideoTrack
import io.livekit.android.room.track.VideoCaptureParameter
import io.livekit.android.room.track.VideoCodec
import io.livekit.android.room.track.VideoEncoding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlin.math.sqrt

class LiveKitLiveSession(
    private val context: Context,
    private val scope: CoroutineScope,
) : LiveSession, EffectControl {

    private val _events = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 16)
    override val events: Flow<SessionEvent> = _events.asSharedFlow()

    private val _interactions = MutableSharedFlow<RoomInteraction>(extraBufferCapacity = 32)
    override val interactions: Flow<RoomInteraction> = _interactions.asSharedFlow()

    private val _gifts = MutableSharedFlow<GiftEvent>(extraBufferCapacity = 32)
    override val gifts: Flow<GiftEvent> = _gifts.asSharedFlow()

    private val _frameInfo = MutableStateFlow<FrameDebugInfo?>(null)
    override val frameInfo: Flow<FrameDebugInfo?> = _frameInfo.asStateFlow()

    private val _stats = MutableStateFlow<SessionStatsSnapshot?>(null)
    override val stats: Flow<SessionStatsSnapshot?> = _stats.asStateFlow()

    private val faceAnalyzer = MediaPipeFaceAnalyzer(context = context.applicationContext)
    private val poseAnalyzer = MediaPipePoseAnalyzer(context = context.applicationContext)
    private val segmenterAnalyzer = MediaPipeSegmenterAnalyzer(context = context.applicationContext)
    private val audioMixer = MixerCapturePostProcessor()

    private val _rejectedLut = MutableStateFlow<CubeLut?>(null)
    val rejectedLut = _rejectedLut.asStateFlow()

    val audioBands: Flow<AudioBands> = flow {
        val size = MixerCapturePostProcessor.FFT_SIZE
        val samples = FloatArray(size)
        val real = FloatArray(size)
        val imag = FloatArray(size)
        var startPosition = audioMixer.fftSamplePosition
        var lastPosition = startPosition
        val silence = AudioBands(0f, 0f, 0f)
        emit(silence)
        while (currentCoroutineContext().isActive) {
            delay(67L)
            if (lastThermalLevel == ThermalLevel.SEVERE) {
                startPosition = audioMixer.fftSamplePosition
                emit(silence)
                continue
            }
            val window = audioMixer.copyRecentSamples(samples, startPosition)
            if (window == null || window.position == lastPosition) {
                emit(silence)
                continue
            }
            lastPosition = window.position
            val bands = AudioSpectrum.analyzeBands(samples, window.sampleRateHz, real, imag)
            emit(AudioBands(meterLevel(bands.bass), meterLevel(bands.mid), meterLevel(bands.treble)))
        }
    }.flowOn(Dispatchers.Default)

    private fun meterLevel(magnitude: Float): Float =
        sqrt((magnitude * 8f).coerceIn(0f, 1f))

    private val videoProcessor = GpuGrayscaleVideoProcessor(
        onFrameInfo = { info -> _frameInfo.value = info },
        onLutRejected = { _rejectedLut.value = it },
        faceAnalyzer = faceAnalyzer,
        poseAnalyzer = poseAnalyzer,
        segmenterAnalyzer = segmenterAnalyzer,
    )

    @Volatile
    private var lastThermalLevel: ThermalLevel? = null
    @Volatile
    private var lastThermalTimestampMs: Long? = null

    private val thermalMonitor = AndroidThermalMonitor(
        context = context.applicationContext,
        onPlanChanged = { plan ->
            lastThermalLevel = plan.level
            lastThermalTimestampMs = SystemClock.elapsedRealtime()
            videoProcessor.applyThermalPlan(plan)
        },
    )

    override fun applyEffect(config: EffectConfig) {
        videoProcessor.applyEffect(config)
        audioMixer.updateConfig(config.audioMixConfig)
    }

    private val _previewTrack = MutableStateFlow<LocalVideoTrack?>(null)
    val previewTrack: StateFlow<LocalVideoTrack?> = _previewTrack.asStateFlow()

    private val _remoteVideoTrack = MutableStateFlow<RemoteVideoTrack?>(null)
    val remoteVideoTrack: StateFlow<RemoteVideoTrack?> = _remoteVideoTrack.asStateFlow()

    private val _remoteVideoTracks = MutableStateFlow<List<RemoteVideoTrack>>(emptyList())
    val remoteVideoTracks: StateFlow<List<RemoteVideoTrack>> = _remoteVideoTracks.asStateFlow()

    private val _participants = MutableStateFlow<List<ParticipantSummary>>(emptyList())
    override val participants: Flow<List<ParticipantSummary>> = _participants.asStateFlow()

    private val _activeRoom = MutableStateFlow<Room?>(null)
    val activeRoom: StateFlow<Room?> = _activeRoom.asStateFlow()

    private var room: Room? = null
    private var videoTrack: LocalVideoTrack? = null
    private var audioTrack: LocalAudioTrack? = null
    private var isViewerSession: Boolean = false
    private var roomEventsJob: Job? = null
    private var statsJob: Job? = null
    private var bitrateBaseline: BitrateBaseline? = null
    private var activeSessionId: Long = 0L

    override suspend fun startPreview(
        sessionId: Long,
        sourceGeneration: Long,
        facing: CameraFacing,
    ): Result<Unit> = runCatching {
        val currentRoom = ensureRoom(sessionId)
        faceAnalyzer.updateSessionContext(sessionId, sourceGeneration)
        poseAnalyzer.updateSessionContext(sessionId, sourceGeneration)
        segmenterAnalyzer.updateSessionContext(sessionId, sourceGeneration)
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
        videoTrack = track
        track.startCapture()
        _previewTrack.value = track
    }

    override suspend fun connectAndPublish(
        sessionId: Long,
        sourceGeneration: Long,
        credentials: SessionCredentials,
        facing: CameraFacing,
        micMuted: Boolean,
        publishProfile: PublishProfile,
    ): Result<Unit> {
        return try {
            currentCoroutineContext().ensureActive()
            if (room == null) {
                ensureRoom(sessionId, enableMediaMonitor = true, publishProfile = publishProfile)
            }
            startPreview(sessionId, sourceGeneration, facing).requirePreview()
            val currentRoom = checkNotNull(room)
            val existingVideo = checkNotNull(videoTrack)
            currentRoom.connect(
                url = credentials.serverUrl,
                token = credentials.token,
            )

            publishRequiredTracks(
                video = {
                    check(room === currentRoom && activeSessionId == sessionId)
                    currentRoom.localParticipant.publishVideoTrack(
                        existingVideo,
                        options = VideoTrackPublishOptions(
                            videoEncoding = VideoEncoding(
                                maxBitrate = PUBLISH_MAX_BITRATE_BPS,
                                maxFps = CAPTURE_FPS,
                            ),
                            simulcast = publishProfile.simulcast,
                            videoCodec = publishProfile.codec.toLiveKitCodecName(),
                        ),
                    )
                },
                audio = {
                    check(room === currentRoom && activeSessionId == sessionId)
                    val localAudio = currentRoom.localParticipant.createAudioTrack(name = MIC_TRACK_NAME)
                    audioTrack = localAudio
                    localAudio.enabled = !micMuted
                    currentRoom.localParticipant.publishAudioTrack(
                        localAudio,
                        options = AudioTrackPublishOptions(
                            dtx = false,
                            red = true,
                        ),
                    )
                },
            )
            startStatsPolling(sessionId = sessionId, isViewer = false)
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(STATS_TAG, "connectAndPublish failed: ${error.javaClass.simpleName}: ${error.message}")
            Result.failure(error)
        }
    }

    override suspend fun switchCamera(
        sessionId: Long,
        sourceGeneration: Long,
        targetFacing: CameraFacing,
    ): Result<Unit> = runCatching {
        check(activeSessionId == sessionId) { "Stale session" }
        val track = checkNotNull(videoTrack) { "No active video track" }
        videoProcessor.retireOutput()
        track.switchCamera(position = targetFacing.toCameraPosition())
        faceAnalyzer.updateSessionContext(sessionId, sourceGeneration)
        poseAnalyzer.updateSessionContext(sessionId, sourceGeneration)
        segmenterAnalyzer.updateSessionContext(sessionId, sourceGeneration)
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

    override suspend fun connectAsViewer(
        sessionId: Long,
        credentials: SessionCredentials,
    ): Result<Unit> = try {
        currentCoroutineContext().ensureActive()
        isViewerSession = true
        val currentRoom = ensureRoom(sessionId, enableMediaMonitor = false)
        currentRoom.connect(
            url = credentials.serverUrl,
            token = credentials.token,
        )
        refreshParticipants(currentRoom)
        startStatsPolling(sessionId = sessionId, isViewer = true)
        Result.success(Unit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    override suspend fun reconcileAfterReconnect(
        sessionId: Long,
        micMuted: Boolean,
    ): Result<Unit> = runCatching {
        check(activeSessionId == sessionId) { "Stale session" }
        val currentRoom = checkNotNull(room) { "No active room" }
        if (isViewerSession) {
            refreshParticipants(currentRoom)
            return@runCatching
        }
        val localVideo = checkNotNull(videoTrack) { "Missing video track" }
        val localAudio = checkNotNull(audioTrack) { "Missing audio track" }

        // Wait briefly for SDK full-reconnect track republishing before failing reconciliation.
        var hasVideo = false
        var hasAudio = false
        repeat(RECONCILE_MAX_ATTEMPTS) { attempt ->
            check(activeSessionId == sessionId && room === currentRoom) { "Stale session" }
            hasVideo = currentRoom.localParticipant.videoTrackPublications.any { it.second === localVideo }
            hasAudio = currentRoom.localParticipant.audioTrackPublications.any { it.second === localAudio }
            if (hasVideo && hasAudio) return@repeat
            if (attempt < RECONCILE_MAX_ATTEMPTS - 1) {
                kotlinx.coroutines.delay(RECONCILE_RETRY_DELAY_MS)
            }
        }
        check(hasVideo && hasAudio) {
            "Track mismatch after reconnect (video=$hasVideo, audio=$hasAudio)"
        }
        // Re-apply caller mute choice after SDK reconnect so audio state cannot drift.
        localAudio.enabled = !micMuted
    }

    override suspend fun sendInteraction(
        sessionId: Long,
        interaction: RoomInteraction,
    ): Result<Unit> {
        if (activeSessionId != sessionId) {
            return Result.failure(IllegalStateException("Stale session"))
        }
        val currentRoom = room ?: return Result.failure(IllegalStateException("No active room"))
        val payload = JSONObject()
            .put("v", InteractionPolicy.PACKET_VERSION)
            .put("id", interaction.id)
            .put("kind", interaction.kind.name)
            .put("text", interaction.text)
            .put("count", interaction.count.coerceIn(1, InteractionPolicy.MAX_HEART_DELTA))
            .toString()
            .toByteArray(Charsets.UTF_8)
        val reliability = if (interaction.kind == InteractionKind.CHAT) {
            DataPublishReliability.RELIABLE
        } else {
            DataPublishReliability.LOSSY
        }
        return currentRoom.localParticipant.publishData(
            data = payload,
            reliability = reliability,
            topic = INTERACTION_TOPIC,
        )
    }

    override suspend fun sendGift(
        sessionId: Long,
        gift: GiftEvent,
    ): Result<Unit> {
        if (activeSessionId != sessionId) {
            return Result.failure(IllegalStateException("Stale session"))
        }
        val currentRoom = room ?: return Result.failure(IllegalStateException("No active room"))
        val payload = JSONObject()
            .put("v", InteractionPolicy.PACKET_VERSION)
            .put("id", gift.id)
            .put("target", gift.targetIdentity)
            .put("points", gift.points.coerceIn(1, PkScoreLedger.MAX_GIFT_POINTS))
            .toString()
            .toByteArray(Charsets.UTF_8)
        return currentRoom.localParticipant.publishData(
            data = payload,
            reliability = DataPublishReliability.RELIABLE,
            topic = PK_TOPIC,
        )
    }

    override suspend fun stop() = releaseSession()

    // Called on the main thread even if viewModelScope has already been cancelled.
    fun close() {
        releaseSession()
        runQuietly { faceAnalyzer.release() }
        runQuietly { poseAnalyzer.release() }
        runQuietly { segmenterAnalyzer.release() }
    }

    private fun releaseSession() {
        if (activeSessionId == 0L && room == null) return
        activeSessionId = 0L
        runQuietly { thermalMonitor.stop() }
        statsJob?.cancel()
        statsJob = null
        bitrateBaseline = null
        lastThermalLevel = null
        lastThermalTimestampMs = null
        _stats.value = null
        faceAnalyzer.updateSessionContext(sessionId = 0L, sourceGeneration = 0L)
        poseAnalyzer.updateSessionContext(sessionId = 0L, sourceGeneration = 0L)
        segmenterAnalyzer.updateSessionContext(sessionId = 0L, sourceGeneration = 0L)
        roomEventsJob?.cancel()
        roomEventsJob = null

        val localVideo = videoTrack
        val localAudio = audioTrack
        val currentRoom = room

        videoTrack = null
        audioTrack = null
        isViewerSession = false
        _previewTrack.value = null
        _remoteVideoTrack.value = null
        _remoteVideoTracks.value = emptyList()
        _participants.value = emptyList()
        room = null
        _activeRoom.value = null

        runQuietly { localAudio?.enabled = false }
        runQuietly { localVideo?.stopCapture() }
        if (currentRoom != null) {
            runQuietly {
                if (localVideo != null) {
                    currentRoom.localParticipant.unpublishTrack(localVideo, false)
                }
            }
            runQuietly {
                if (localAudio != null) {
                    currentRoom.localParticipant.unpublishTrack(localAudio)
                }
            }
        }

        runQuietly { videoProcessor.release() }
        // Disconnect and release the room BEFORE disposing tracks so in-flight RTCEngine
        // reconnect/republish coroutines cannot touch a disposed MediaStreamTrack.
        runQuietly { currentRoom?.disconnect() }
        runQuietly { currentRoom?.release() }
        runQuietly { localVideo?.dispose() }
        runQuietly { localAudio?.dispose() }
        _frameInfo.value = null
    }

    private fun ensureRoom(
        sessionId: Long,
        enableMediaMonitor: Boolean = true,
        publishProfile: PublishProfile = PublishProfile(),
    ): Room {
        room?.let {
            check(activeSessionId == sessionId)
            return it
        }
        activeSessionId = sessionId

        val created = LiveKit.create(
            appContext = context.applicationContext,
            options = RoomOptions(
                adaptiveStream = publishProfile.adaptiveStream,
                dynacast = publishProfile.dynacast,
            ),
        )
        room = created
        if (enableMediaMonitor) {
            created.audioProcessingController.capturePostProcessor = audioMixer
            created.audioProcessingController.bypassCapturePostProcessing = false
            thermalMonitor.start()
        }
        _activeRoom.value = created

        roomEventsJob?.cancel()
        roomEventsJob = scope.launch {
            created.events.collect { event ->
                if (sessionId != activeSessionId || room !== created) return@collect

                when (event) {
                    is RoomEvent.Reconnecting -> {
                        _events.tryEmit(SessionEvent.Reconnecting(sessionId))
                    }

                    is RoomEvent.Reconnected -> {
                        _events.tryEmit(SessionEvent.Reconnected(sessionId))
                    }

                    is RoomEvent.Disconnected -> {
                        _events.tryEmit(
                            SessionEvent.Disconnected(
                                sessionId = sessionId,
                                reason = event.reason.name,
                            ),
                        )
                    }

                    is RoomEvent.DataReceived -> {
                        val sender = event.participant?.identity?.value
                        if (!sender.isNullOrBlank()) {
                            when (event.topic) {
                                INTERACTION_TOPIC -> parseInteraction(
                                    bytes = event.data,
                                    sender = sender,
                                    sessionId = sessionId,
                                )?.let { _interactions.tryEmit(it) }

                                PK_TOPIC -> parseGift(
                                    bytes = event.data,
                                    sender = sender,
                                    sessionId = sessionId,
                                )?.let { _gifts.tryEmit(it) }
                            }
                        }
                    }

                    is RoomEvent.ParticipantConnected,
                    is RoomEvent.ParticipantDisconnected,
                    is RoomEvent.TrackSubscribed,
                    is RoomEvent.TrackUnsubscribed,
                    is RoomEvent.TrackMuted,
                    is RoomEvent.TrackUnmuted -> {
                        refreshParticipants(created)
                    }

                    else -> Unit
                }
            }
        }
        return created
    }

    private fun startStatsPolling(sessionId: Long, isViewer: Boolean) {
        statsJob?.cancel()
        bitrateBaseline = null
        val source = if (isViewer) MetricSource.VIEWER_WEBRTC else MetricSource.HOST_LOCAL
        statsJob = scope.launch {
            while (isActive && activeSessionId == sessionId) {
                val track = if (isViewer) _remoteVideoTrack.value else videoTrack
                val nowMs = SystemClock.elapsedRealtime()
                val report = try {
                    track?.getRTCStats()
                } catch (_: Throwable) {
                    null
                }
                if (activeSessionId != sessionId) break
                val entries = report?.statsMap?.values?.map { stat ->
                    RtcStatEntry(
                        id = stat.id,
                        type = stat.type,
                        members = stat.members,
                    )
                }.orEmpty()
                val (snapshot, nextBaseline) = parseRtcStatsSample(
                    entries = entries,
                    prevBaseline = bitrateBaseline,
                    nowMs = nowMs,
                    source = source,
                    thermalLevel = lastThermalLevel,
                    thermalTimestampMs = lastThermalTimestampMs,
                )
                val diag = if (!isViewer) {
                    val outVideo = entries
                        .filter { it.type == "outbound-rtp" && (it.members["kind"] == "video" || it.members["mediaType"] == "video") }
                        .maxWithOrNull(
                            compareBy(
                                { ((it.members["frameWidth"] as? Number)?.toLong() ?: 0L) * ((it.members["frameHeight"] as? Number)?.toLong() ?: 0L) },
                                { (it.members["bytesSent"] as? Number)?.toLong() ?: 0L },
                            ),
                        )
                    val ql = outVideo?.members?.get("qualityLimitationReason") ?: "--"
                    val targetKbps = (outVideo?.members?.get("targetBitrate") as? Number)?.toDouble()?.let { "%.0f".format(it / 1000.0) } ?: "--"
                    val enc = outVideo?.members?.get("encoderImplementation") ?: "--"
                    val scale = outVideo?.members?.get("scaleResolutionDownBy") ?: "--"
                    " ql=$ql tKbps=$targetKbps scale=$scale enc=$enc"
                } else {
                    ""
                }
                bitrateBaseline = nextBaseline
                _stats.value = snapshot
                Log.i(
                    STATS_TAG,
                    "src=${snapshot.source} codec=${snapshot.codec.value ?: "--"} " +
                        "res=${snapshot.resolution.value ?: "--"} " +
                        "fps=${snapshot.fps.value?.let { "%.2f".format(it) } ?: "--"} " +
                        "kbps=${snapshot.bitrateKbps.value?.let { "%.1f".format(it) } ?: "--"} " +
                        "jitterMs=${snapshot.jitterMs.value?.let { "%.1f".format(it) } ?: "--"} " +
                        "rttMs=${snapshot.rttMs.value?.let { "%.1f".format(it) } ?: "--"} " +
                        "lost=${snapshot.packetsLost.value ?: "--"} " +
                        "drop=${snapshot.framesDropped.value ?: "--"} " +
                        "thermal=${snapshot.thermalLevel.value ?: "--"}$diag",
                )
                delay(STATS_INTERVAL_MS)
            }
        }
    }

    private fun refreshParticipants(currentRoom: Room) {
        val remotes = currentRoom.remoteParticipants.values
        val summaries = remotes.map { participant ->
            val hasVideo = participant.videoTrackPublications.any { it.second != null && !it.first.muted }
            val hasAudio = participant.audioTrackPublications.any { it.second != null && !it.first.muted }
            ParticipantSummary(
                identity = participant.identity?.value ?: participant.sid.value,
                isHost = hasVideo,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
            )
        }
        _participants.value = summaries
        val remoteVideos = remotes
            .flatMap { it.videoTrackPublications }
            .mapNotNull { it.second as? RemoteVideoTrack }
            .take(MAX_SPLIT_REMOTE_TRACKS)
        _remoteVideoTracks.value = remoteVideos
        _remoteVideoTrack.value = remoteVideos.firstOrNull()
    }

    private fun PublishCodec.toLiveKitCodecName(): String = when (this) {
        PublishCodec.VP8 -> VideoCodec.VP8.codecName
        PublishCodec.H264 -> VideoCodec.H264.codecName
    }

    private fun CameraFacing.toCameraPosition(): CameraPosition = when (this) {
        CameraFacing.FRONT -> CameraPosition.FRONT
        CameraFacing.BACK -> CameraPosition.BACK
    }

    private fun parseInteraction(
        bytes: ByteArray,
        sender: String,
        sessionId: Long,
    ): RoomInteraction? = try {
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        val version = json.optInt("v", InteractionPolicy.PACKET_VERSION)
        if (version != InteractionPolicy.PACKET_VERSION) return null
        val id = json.optString("id")
        if (id.isBlank()) return null
        val kind = when (json.optString("kind")) {
            InteractionKind.HEART.name -> InteractionKind.HEART
            InteractionKind.CHAT.name -> InteractionKind.CHAT
            else -> return null
        }
        val count = if (kind == InteractionKind.HEART) {
            val raw = json.optInt("count", 1)
            if (raw !in 1..InteractionPolicy.MAX_HEART_DELTA) return null
            raw
        } else {
            1
        }
        val text = if (kind == InteractionKind.CHAT) {
            val cleaned = json.optString("text", "").trim().take(InteractionPolicy.MAX_CHAT_LENGTH)
            if (cleaned.isEmpty()) return null
            cleaned
        } else {
            ""
        }
        RoomInteraction(
            id = id,
            kind = kind,
            sender = sender,
            text = text,
            timestampMs = SystemClock.elapsedRealtime(),
            sessionId = sessionId,
            count = count,
        )
    } catch (_: Throwable) {
        null
    }

    private fun parseGift(
        bytes: ByteArray,
        sender: String,
        sessionId: Long,
    ): GiftEvent? = try {
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        val version = json.optInt("v", InteractionPolicy.PACKET_VERSION)
        if (version != InteractionPolicy.PACKET_VERSION) return null
        val id = json.optString("id")
        val target = json.optString("target")
        val points = json.optInt("points", 0)
        if (id.isBlank() || target.isBlank() || points !in 1..PkScoreLedger.MAX_GIFT_POINTS) {
            return null
        }
        GiftEvent(
            id = id,
            sessionId = sessionId,
            sender = sender,
            targetIdentity = target,
            points = points,
        )
    } catch (_: Throwable) {
        null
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
        const val INTERACTION_TOPIC = "livelab-interaction"
        const val PK_TOPIC = "livelab-pk"
        private const val MAX_SPLIT_REMOTE_TRACKS = 2
        private const val STATS_TAG = "LiveLabStats"
        private const val STATS_INTERVAL_MS = 1_000L
        private const val RECONCILE_MAX_ATTEMPTS = 10
        private const val RECONCILE_RETRY_DELAY_MS = 200L
        const val CAPTURE_WIDTH = 1280
        const val CAPTURE_HEIGHT = 720
        const val CAPTURE_FPS = 30
        const val PUBLISH_MAX_BITRATE_BPS = 1_700_000
    }
}

internal suspend fun publishRequiredTracks(
    video: suspend () -> Boolean,
    audio: suspend () -> Boolean,
) {
    try {
        currentCoroutineContext().ensureActive()
        if (!video()) throw PublishFailure()
        currentCoroutineContext().ensureActive()
        if (!audio()) throw PublishFailure()
        currentCoroutineContext().ensureActive()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: PublishFailure) {
        throw failure
    } catch (error: Exception) {
        throw PublishFailure(error)
    }
}
