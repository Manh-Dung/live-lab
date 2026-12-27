package com.livelab.app.domain

enum class SessionPhase {
    IDLE,
    PREPARING,
    PREVIEW,
    CONNECTING,
    LIVE,
    RECONNECTING,
    STOPPING,
    STOPPED,
    ERROR,
}

enum class CameraFacing {
    FRONT,
    BACK,
    ;

    fun toggled(): CameraFacing = if (this == FRONT) BACK else FRONT
}

enum class SessionError {
    PERMISSION_DENIED,
    INVALID_CONFIG,
    CONNECT_FAILED,
    PUBLISH_FAILED,
    CAMERA_SWITCH_FAILED,
}

sealed interface SessionEvent {
    val sessionId: Long

    data class Reconnecting(override val sessionId: Long) : SessionEvent
    data class Reconnected(override val sessionId: Long) : SessionEvent
    data class Disconnected(override val sessionId: Long, val reason: String? = null) : SessionEvent
}

data class SessionCredentials(
    val serverUrl: String,
    val token: String,
)

enum class FaceOverlayMode {
    OFF,
    LANDMARKS,
    GLASSES,
    WRIST_TRAILS,
    BACKGROUND_REPLACE,
}

enum class ColorPreset {
    NONE,
    WARM,
    COOL,
    VINTAGE,
}

data class EffectConfig(
    val grayscaleIntensity: Float = 0f,
    val faceOverlayMode: FaceOverlayMode = FaceOverlayMode.GLASSES,
    val audioMixConfig: AudioMixConfig = AudioMixConfig(),
    val contrast: Float = DEFAULT_CONTRAST,
    val skinSmoothing: Float = 0f,
    val colorPreset: ColorPreset = ColorPreset.NONE,
    val warpStrength: Float = 0f,
    val cubeLut: CubeLut? = null,
) {
    val clampedIntensity: Float
        get() = grayscaleIntensity.coerceIn(0f, 1f)

    val clampedContrast: Float
        get() = contrast.coerceIn(MIN_CONTRAST, MAX_CONTRAST)

    val clampedSkinSmoothing: Float
        get() = skinSmoothing.coerceIn(0f, 1f)

    val clampedWarpStrength: Float
        get() = warpStrength.coerceIn(MIN_WARP, MAX_WARP)

    companion object {
        const val MIN_CONTRAST = 0.5f
        const val MAX_CONTRAST = 1.8f
        const val DEFAULT_CONTRAST = 1.0f
        const val MIN_WARP = -0.5f
        const val MAX_WARP = 0.5f
    }
}

data class FrameDebugInfo(
    val width: Int,
    val height: Int,
    val rotation: Int,
    val bufferType: String,
)

enum class SessionRole {
    HOST,
    VIEWER,
    ;

    fun defaultCapabilities(): RoleCapabilities = when (this) {
        HOST -> RoleCapabilities(
            canSubscribe = true,
            canPublish = true,
            canPublishData = true,
            canModerate = false,
        )
        VIEWER -> RoleCapabilities(
            canSubscribe = true,
            canPublish = false,
            canPublishData = true,
            canModerate = false,
        )
    }
}

data class RoleCapabilities(
    val canSubscribe: Boolean,
    val canPublish: Boolean,
    val canPublishData: Boolean,
    val canModerate: Boolean,
)

data class ParticipantSummary(
    val identity: String,
    val isHost: Boolean,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
)

enum class PublishCodec {
    VP8,
    H264,
}

data class PublishProfile(
    val codec: PublishCodec = PublishCodec.VP8,
    val simulcast: Boolean = false,
    val dynacast: Boolean = false,
    val adaptiveStream: Boolean = false,
)

data class SessionState(
    val sessionId: Long = 0L,
    val sourceGeneration: Long = 0L,
    val role: SessionRole = SessionRole.HOST,
    val capabilities: RoleCapabilities = SessionRole.HOST.defaultCapabilities(),
    val publishProfile: PublishProfile = PublishProfile(),
    val phase: SessionPhase = SessionPhase.IDLE,
    val cameraFacing: CameraFacing = CameraFacing.FRONT,
    val isMicMuted: Boolean = false,
    val hasPermissions: Boolean = false,
    val permissionsPermanentlyDenied: Boolean = false,
    val effectConfig: EffectConfig = EffectConfig(),
    val frameInfo: FrameDebugInfo? = null,
    val stats: SessionStatsSnapshot? = null,
    val participants: List<ParticipantSummary> = emptyList(),
    val hostConnected: Boolean = false,
    val interactionState: InteractionState = InteractionState(),
    val pkState: PkScoreState = PkScoreState(),
    val statusDetail: String? = null,
    val error: SessionError? = null,
) {
    val isPreviewActive: Boolean
        get() = phase == SessionPhase.PREPARING ||
            phase == SessionPhase.PREVIEW ||
            phase == SessionPhase.CONNECTING ||
            phase == SessionPhase.LIVE ||
            phase == SessionPhase.RECONNECTING

    val isInRoom: Boolean
        get() = phase == SessionPhase.CONNECTING ||
            phase == SessionPhase.LIVE ||
            phase == SessionPhase.RECONNECTING

    val mirrorPreview: Boolean
        get() = cameraFacing == CameraFacing.FRONT
}
