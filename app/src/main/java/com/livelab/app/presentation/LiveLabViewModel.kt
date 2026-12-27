package com.livelab.app.presentation

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.livelab.app.adapter.AndroidSessionAccess
import com.livelab.app.adapter.LiveKitLiveSession
import com.livelab.app.application.LiveSessionCoordinator
import com.livelab.app.domain.ColorPreset
import com.livelab.app.domain.FaceOverlayMode
import com.livelab.app.domain.InteractionState
import com.livelab.app.domain.PublishProfile
import com.livelab.app.domain.SessionRole
import com.livelab.app.domain.SessionState
import io.livekit.android.room.Room
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.RemoteVideoTrack
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LiveLabViewModel(application: Application) : AndroidViewModel(application) {
    private val access = AndroidSessionAccess(application.applicationContext)
    private val liveSession = LiveKitLiveSession(
        context = application.applicationContext,
        scope = viewModelScope,
    )
    private val coordinator = LiveSessionCoordinator(
        access = access,
        liveSession = liveSession,
        effectControl = liveSession,
        scope = viewModelScope,
        clockMs = { SystemClock.elapsedRealtime() },
    )

    val state: StateFlow<SessionState> = coordinator.state
    val uiState: StateFlow<SessionState> = coordinator.state
        .map { it.copy(interactionState = EMPTY_INTERACTION_STATE) }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = coordinator.state.value.copy(interactionState = EMPTY_INTERACTION_STATE),
        )
    val interactionState: StateFlow<InteractionState> = coordinator.state
        .map { it.interactionState }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = coordinator.state.value.interactionState,
        )
    val previewTrack: StateFlow<LocalVideoTrack?> = liveSession.previewTrack
    val remoteVideoTrack: StateFlow<RemoteVideoTrack?> = liveSession.remoteVideoTrack
    val remoteVideoTracks: StateFlow<List<RemoteVideoTrack>> = liveSession.remoteVideoTracks
    val activeRoom: StateFlow<Room?> = liveSession.activeRoom

    fun setRole(role: SessionRole) {
        viewModelScope.launch {
            coordinator.setRole(role)
        }
    }

    fun setPublishProfile(profile: PublishProfile) {
        viewModelScope.launch {
            coordinator.setPublishProfile(profile)
        }
    }

    fun refreshPermissions(permanentlyDenied: Boolean? = null) {
        viewModelScope.launch {
            coordinator.refreshPermissions(permanentlyDenied)
        }
    }

    fun startPreview() {
        viewModelScope.launch {
            coordinator.startPreview()
        }
    }

    fun joinRoom(serverUrl: String, token: String) {
        viewModelScope.launch {
            coordinator.joinRoom(serverUrl = serverUrl, rawToken = token)
        }
    }

    fun leaveOrStop() {
        viewModelScope.launch {
            coordinator.stop()
        }
    }

    fun switchCamera() {
        viewModelScope.launch {
            coordinator.switchCamera()
        }
    }

    fun toggleMicMute() {
        viewModelScope.launch {
            coordinator.toggleMicMute()
        }
    }

    fun setGrayscaleIntensity(intensity: Float) {
        coordinator.setGrayscaleIntensity(intensity)
    }

    fun setContrast(contrast: Float) {
        coordinator.setContrast(contrast)
    }

    fun setSkinSmoothing(intensity: Float) {
        coordinator.setSkinSmoothing(intensity)
    }

    fun setColorPreset(preset: ColorPreset) {
        coordinator.setColorPreset(preset)
    }

    fun setFaceOverlayMode(mode: FaceOverlayMode) {
        coordinator.setFaceOverlayMode(mode)
    }

    fun setMicGain(gain: Float) {
        coordinator.setMicGain(gain)
    }

    fun setMusicGain(gain: Float) {
        coordinator.setMusicGain(gain)
    }

    fun sendChat(text: String, retryId: String? = null) {
        viewModelScope.launch {
            coordinator.sendChat(text, retryId)
        }
    }

    fun sendHeart() {
        viewModelScope.launch {
            coordinator.sendHeart()
        }
    }

    fun sendGift(targetIdentity: String = "host", points: Int = 5) {
        viewModelScope.launch {
            coordinator.sendGift(targetIdentity = targetIdentity, points = points)
        }
    }

    fun toggleLocalBlock(identity: String) {
        viewModelScope.launch {
            coordinator.toggleLocalBlock(identity)
        }
    }

    fun onAppBackgrounded() {
        viewModelScope.launch {
            coordinator.onAppBackgrounded()
        }
    }

    override fun onCleared() {
        liveSession.close()
    }

    companion object {
        private val EMPTY_INTERACTION_STATE = InteractionState()
    }
}
