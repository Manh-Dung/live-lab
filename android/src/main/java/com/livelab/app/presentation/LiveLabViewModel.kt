package com.livelab.app.presentation

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.livelab.app.R
import com.livelab.app.adapter.AndroidSessionAccess
import com.livelab.app.adapter.LiveKitLiveSession
import com.livelab.app.application.LiveSessionCoordinator
import com.livelab.app.domain.ColorPreset
import com.livelab.app.domain.CubeLut
import com.livelab.app.domain.FaceOverlayMode
import com.livelab.app.domain.InteractionState
import com.livelab.app.domain.PublishProfile
import com.livelab.app.domain.SessionRole
import com.livelab.app.domain.SessionState
import io.livekit.android.room.Room
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.RemoteVideoTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LutImportState(
    val fileName: String? = null,
    val loading: Boolean = false,
    val errorRes: Int? = null,
)

class LiveLabViewModel(application: Application) : AndroidViewModel(application) {
    private val access = AndroidSessionAccess(application.applicationContext)
    private val liveSession = LiveKitLiveSession(
        context = application.applicationContext,
        scope = viewModelScope,
    )
    private val eventLogFile = File(application.applicationContext.filesDir, EVENT_LOG_FILE)
    private val eventLogLock = Any()
    private val coordinator = LiveSessionCoordinator(
        access = access,
        liveSession = liveSession,
        effectControl = liveSession,
        scope = viewModelScope,
        clockMs = { SystemClock.elapsedRealtime() },
        onEventLog = ::recordEvent,
    )

    private fun recordEvent(entry: String) {
        val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val line = "$stamp $entry"
        Log.i(EVENT_LOG_TAG, line)
        synchronized(eventLogLock) {
            runCatching {
                if (eventLogFile.exists() && eventLogFile.length() > MAX_EVENT_LOG_BYTES) {
                    eventLogFile.writeText("")
                }
                eventLogFile.appendText("$line\n")
            }
        }
    }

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

    val audioBands = liveSession.audioBands
    val rejectedLut = liveSession.rejectedLut
    private val _lutImport = MutableStateFlow(LutImportState())
    val lutImport = _lutImport.asStateFlow()

    fun importCubeLut(uri: Uri) {
        if (_lutImport.value.loading) return
        _lutImport.value = _lutImport.value.copy(loading = true, errorRes = null)
        viewModelScope.launch {
            try {
                val (name, lut) = withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                    require(name != null && name.endsWith(".cube", ignoreCase = true))
                    val stream = resolver.openInputStream(uri) ?: throw IOException("Missing LUT stream")
                    val text = stream.bufferedReader().use { reader ->
                        val chunk = CharArray(8192)
                        val content = StringBuilder()
                        while (true) {
                            ensureActive()
                            val count = reader.read(chunk)
                            if (count < 0) break
                            require(content.length + count <= MAX_CUBE_CHARS)
                            content.append(chunk, 0, count)
                        }
                        content.toString()
                    }
                    name to CubeLut.parseCube(text)
                }
                coordinator.setCubeLut(lut)
                _lutImport.value = LutImportState(fileName = name)
            } catch (_: IllegalArgumentException) {
                reportLutError(R.string.error_cube_format)
            } catch (_: IOException) {
                reportLutError(R.string.error_cube_read)
            } catch (_: SecurityException) {
                reportLutError(R.string.error_cube_read)
            }
        }
    }

    fun reportLutError(errorRes: Int) {
        _lutImport.value = _lutImport.value.copy(loading = false, errorRes = errorRes)
    }

    fun clearCubeLut() {
        if (_lutImport.value.loading) return
        coordinator.setCubeLut(null)
        _lutImport.value = LutImportState()
    }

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

    fun setWarpStrength(strength: Float) {
        coordinator.setWarpStrength(strength)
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
        private const val EVENT_LOG_TAG = "LiveLab10C"
        private const val EVENT_LOG_FILE = "session_events.log"
        private const val MAX_CUBE_CHARS = 16 * 1024 * 1024
        private const val MAX_EVENT_LOG_BYTES = 65_536L
    }
}
