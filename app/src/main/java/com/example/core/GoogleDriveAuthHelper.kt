package com.example.core

import android.content.Context
import android.content.Intent
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

object GoogleDriveAuthHelper {

    const val SCOPE_DRIVE_READONLY = "https://www.googleapis.com/auth/drive.readonly"
    const val SCOPE_SHEETS = "https://www.googleapis.com/auth/spreadsheets"

    private val requestedScopes = listOf(
        Scope(SCOPE_DRIVE_READONLY),
        Scope(SCOPE_SHEETS)
    )

    sealed interface AuthOutcome {
        data class Authorized(val accessToken: String) : AuthOutcome
        data class NeedsConsent(val intentSenderRequest: IntentSenderRequest) : AuthOutcome
        data class Failed(val message: String) : AuthOutcome
    }

    /**
     * Attempts to retrieve an OAuth access token for Drive (read-only) & Sheets.
     * In silent mode (background sync / app launch), returns Failed quietly when user consent is required.
     */
    suspend fun authorize(context: Context, allowInteractivePrompt: Boolean): AuthOutcome {
        return try {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(requestedScopes)
                .build()
            val result = Identity.getAuthorizationClient(context).authorize(request).await()
            if (result.hasResolution()) {
                val pendingIntent = result.pendingIntent
                if (allowInteractivePrompt && pendingIntent != null) {
                    AuthOutcome.NeedsConsent(
                        IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                    )
                } else {
                    AuthOutcome.Failed("Google Drive authorization required.")
                }
            } else {
                val token = result.accessToken
                if (!token.isNullOrBlank()) {
                    AuthOutcome.Authorized(token)
                } else {
                    AuthOutcome.Failed("Google returned an empty access token.")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppErrorLogger.log("DriveAuth", "Drive/Sheets authorization failed", e)
            AuthOutcome.Failed(e.localizedMessage ?: "Google Drive authorization failed.")
        }
    }

    fun extractTokenFromIntent(context: Context, data: Intent?): Result<String> {
        return try {
            val result = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (!token.isNullOrBlank()) {
                Result.success(token)
            } else {
                Result.failure(IllegalStateException("No access token returned by Google."))
            }
        } catch (e: Exception) {
            AppErrorLogger.log("DriveAuth", "Failed to read OAuth consent result", e)
            Result.failure(e)
        }
    }

    suspend fun clearToken(context: Context, token: String) {
        if (token.isBlank()) return
        withContext(Dispatchers.IO) {
            runCatching {
                GoogleAuthUtil.clearToken(context.applicationContext, token)
            }
        }
    }
}
