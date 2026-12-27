package com.livelab.app.adapter

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.livelab.app.application.SessionAccess
import com.livelab.app.domain.SessionCredentials

class AndroidSessionAccess(
    private val context: Context,
) : SessionAccess {

    override fun hasMediaPermissions(): Boolean {
        val cameraGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        val audioGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        return cameraGranted && audioGranted
    }

    override suspend fun acquireCredentials(
        serverUrl: String,
        rawToken: String,
    ): Result<SessionCredentials> {
        val trimmedUrl = serverUrl.trim()
        val trimmedToken = rawToken.trim()

        if (!trimmedUrl.startsWith("wss://") && !trimmedUrl.startsWith("ws://")) {
            return Result.failure(IllegalArgumentException("Server URL must start with wss:// or ws://"))
        }
        if (trimmedToken.isEmpty()) {
            return Result.failure(IllegalArgumentException("Access token is required"))
        }

        return Result.success(
            SessionCredentials(
                serverUrl = trimmedUrl,
                token = trimmedToken,
            ),
        )
    }
}
