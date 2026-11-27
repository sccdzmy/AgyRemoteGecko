package com.agymac.agyremote.gecko.drive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.tasks.await

sealed class DriveAuthOutcome {
    data class Authorized(val accessToken: String) : DriveAuthOutcome()
    data class NeedsUserConsent(val pendingIntent: PendingIntent) : DriveAuthOutcome()
    data class Error(val message: String) : DriveAuthOutcome()
}

class DriveAuthManager(private val context: Context) {

    private val authorizationClient by lazy {
        Identity.getAuthorizationClient(context.applicationContext)
    }

    suspend fun authorize(): DriveAuthOutcome {
        return try {
            val request = AuthorizationRequest.Builder()
                .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file")))
                .build()
            val result: AuthorizationResult = authorizationClient.authorize(request).await()
            if (result.hasResolution()) {
                result.pendingIntent?.let { DriveAuthOutcome.NeedsUserConsent(it) }
                    ?: DriveAuthOutcome.Error("GMS 未返回授权弹窗")
            } else {
                val token = result.accessToken
                if (!token.isNullOrBlank()) DriveAuthOutcome.Authorized(token)
                else DriveAuthOutcome.Error("未获取到 Access Token")
            }
        } catch (e: Exception) {
            DriveAuthOutcome.Error(e.localizedMessage ?: "Drive 授权失败")
        }
    }

    fun extractTokenFromIntent(data: Intent?): DriveAuthOutcome {
        return try {
            val token = authorizationClient.getAuthorizationResultFromIntent(data).accessToken
            if (!token.isNullOrBlank()) DriveAuthOutcome.Authorized(token)
            else DriveAuthOutcome.Error("授权完成但未返回 Token")
        } catch (e: Exception) {
            DriveAuthOutcome.Error(e.localizedMessage ?: "解析授权失败")
        }
    }
}
