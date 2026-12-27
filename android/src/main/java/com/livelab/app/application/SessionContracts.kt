package com.livelab.app.application

import com.livelab.app.domain.CameraFacing
import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FrameDebugInfo
import com.livelab.app.domain.GiftEvent
import com.livelab.app.domain.ParticipantSummary
import com.livelab.app.domain.PublishProfile
import com.livelab.app.domain.RoomInteraction
import com.livelab.app.domain.SessionCredentials
import com.livelab.app.domain.SessionEvent
import com.livelab.app.domain.SessionStatsSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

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

class PublishFailure(cause: Throwable? = null) : Exception("Required track publication failed", cause)

// Camera setup can return a non-Exception failure (LiveKit 2.32.0 has a
// NotImplementedError path when the camera capturer is unavailable).
internal fun Result<Unit>.requirePreview() {
    getOrElse { error ->
        if (error is CancellationException) throw error
        if (error is Error && error !is NotImplementedError) throw error
        throw PublishFailure(error)
    }
}

interface LiveSession {
    val events: Flow<SessionEvent>
    val frameInfo: Flow<FrameDebugInfo?>
    val stats: Flow<SessionStatsSnapshot?>
        get() = emptyFlow()
    val participants: Flow<List<ParticipantSummary>>
        get() = emptyFlow()
    val interactions: Flow<RoomInteraction>
        get() = emptyFlow()
    val gifts: Flow<GiftEvent>
        get() = emptyFlow()

    suspend fun sendInteraction(
        sessionId: Long,
        interaction: RoomInteraction,
    ): Result<Unit> = Result.success(Unit)

    suspend fun sendGift(
        sessionId: Long,
        gift: GiftEvent,
    ): Result<Unit> = Result.success(Unit)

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
        publishProfile: PublishProfile = PublishProfile(),
    ): Result<Unit>

    suspend fun connectAsViewer(
        sessionId: Long,
        credentials: SessionCredentials,
    ): Result<Unit> = Result.success(Unit)

    suspend fun switchCamera(
        sessionId: Long,
        sourceGeneration: Long,
        targetFacing: CameraFacing,
    ): Result<Unit>

    suspend fun setMicMuted(
        sessionId: Long,
        muted: Boolean,
    )

    suspend fun reconcileAfterReconnect(
        sessionId: Long,
        micMuted: Boolean,
    ): Result<Unit> = Result.success(Unit)

    suspend fun stop()
}
