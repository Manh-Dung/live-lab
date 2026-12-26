package com.livelab.app.application

import com.livelab.app.domain.CameraFacing
import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FrameDebugInfo
import com.livelab.app.domain.SessionCredentials
import com.livelab.app.domain.SessionEvent
import kotlinx.coroutines.flow.Flow

fun interface EffectControl {
    fun applyEffect(config: EffectConfig)
}

interface SessionAccess {
    fun hasMediaPermissions(): Boolean
    suspend fun acquireCredentials(
        serverUrl: String,
        rawToken: String,
    ): Result<SessionCredentials>
}

interface LiveSession {
    val events: Flow<SessionEvent>
    val frameInfo: Flow<FrameDebugInfo?>

    suspend fun startPreview(
        sessionId: Long,
        sourceGeneration: Long,
        facing: CameraFacing,
    ): Result<Unit>

    suspend fun connectAndPublish(
        sessionId: Long,
        sourceGeneration: Long,
        credentials: SessionCredentials,
        facing: CameraFacing,
        micMuted: Boolean,
    ): Result<Unit>

    suspend fun switchCamera(
        sessionId: Long,
        sourceGeneration: Long,
        targetFacing: CameraFacing,
    ): Result<Unit>

    suspend fun setMicMuted(
        sessionId: Long,
        muted: Boolean,
    )

    suspend fun stop()
}
