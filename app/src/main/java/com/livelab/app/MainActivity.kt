package com.livelab.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.livelab.app.adapter.MotionBenchmark
import com.livelab.app.presentation.LiveLabScreen
import com.livelab.app.presentation.LiveLabViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: LiveLabViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val denied = results.filterValues { granted -> !granted }.keys
        val permanentlyDenied = denied.isNotEmpty() &&
            denied.any { perm -> !shouldShowRequestPermissionRationale(perm) }
        viewModel.refreshPermissions(permanentlyDenied = permanentlyDenied)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (intent.getBooleanExtra(EXTRA_RUN_MOTION_BENCH, false)) {
            Thread { MotionBenchmark.runAndLog() }.start()
        }

        lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> viewModel.refreshPermissions()
                    Lifecycle.Event.ON_STOP -> viewModel.onAppBackgrounded()
                    else -> Unit
                }
            },
        )

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val previewTrack by viewModel.previewTrack.collectAsStateWithLifecycle()
            val remoteVideoTracks by viewModel.remoteVideoTracks.collectAsStateWithLifecycle()
            val activeRoom by viewModel.activeRoom.collectAsStateWithLifecycle()

            DisposableEffect(state.isPreviewActive) {
                if (state.isPreviewActive) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            MaterialTheme(colorScheme = darkColorScheme()) {
                LiveLabScreen(
                    state = state,
                    interactionStateFlow = viewModel.interactionState,
                    activeRoom = activeRoom,
                    previewTrack = previewTrack,
                    remoteVideoTracks = remoteVideoTracks,
                    onRoleChange = viewModel::setRole,
                    onPublishProfileChange = viewModel::setPublishProfile,
                    onRequestPermissions = ::requestMediaPermissions,
                    onOpenSettings = ::openAppSettings,
                    onStartPreview = viewModel::startPreview,
                    onJoinRoom = viewModel::joinRoom,
                    onLeaveOrStop = viewModel::leaveOrStop,
                    onSwitchCamera = viewModel::switchCamera,
                    onToggleMicMute = viewModel::toggleMicMute,
                    onGrayscaleChange = viewModel::setGrayscaleIntensity,
                    onContrastChange = viewModel::setContrast,
                    onSkinSmoothingChange = viewModel::setSkinSmoothing,
                    onColorPresetChange = viewModel::setColorPreset,
                    onWarpStrengthChange = viewModel::setWarpStrength,
                    onFaceOverlayModeChange = viewModel::setFaceOverlayMode,
                    onMicGainChange = viewModel::setMicGain,
                    onMusicGainChange = viewModel::setMusicGain,
                    onSendChat = viewModel::sendChat,
                    onSendHeart = viewModel::sendHeart,
                    onSendGift = { viewModel.sendGift() },
                )
            }
        }
    }

    private fun requestMediaPermissions() {
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO,
            ),
        )
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        startActivity(intent)
    }

    companion object {
        const val EXTRA_RUN_MOTION_BENCH = "run_motion_bench"
    }
}
