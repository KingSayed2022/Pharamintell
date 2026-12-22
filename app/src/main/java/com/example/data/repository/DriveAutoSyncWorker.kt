package com.example.data.repository

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.core.AppErrorLogger
import com.example.core.GoogleDriveAuthHelper
import com.example.data.local.DriveSyncPreferences
import com.example.data.local.PdfStorageManager
import java.util.concurrent.TimeUnit

class DriveAutoSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = DriveSyncPreferences(applicationContext)
        if (!prefs.isAutoSyncEnabled() || !prefs.isConnected()) {
            return Result.success()
        }

        val authOutcome = GoogleDriveAuthHelper.authorize(
            context = applicationContext,
            allowInteractivePrompt = false
        )
        val token = (authOutcome as? GoogleDriveAuthHelper.AuthOutcome.Authorized)?.accessToken
            ?: return Result.success()

        val coordinator = DriveAutoSyncCoordinator(
            context = applicationContext,
            repository = ComplianceRepository(applicationContext),
            pdfStorage = PdfStorageManager(applicationContext),
            drivePrefs = prefs
        )

        val syncRes = coordinator.runSync(token)
        if (syncRes.isFailure) {
            val err = syncRes.exceptionOrNull()
            if (err is GoogleApiHttpException && err.code == 401) {
                GoogleDriveAuthHelper.clearToken(applicationContext, token)
            }
            AppErrorLogger.log("DriveWorker", "Background Drive auto-sync failed", err ?: Exception("Unknown"))
            return Result.retry()
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "gmpilot_drive_auto_sync"

        fun schedule(context: Context, enabled: Boolean) {
            val manager = WorkManager.getInstance(context.applicationContext)
            if (!enabled) {
                manager.cancelUniqueWork(WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<DriveAutoSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            manager.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
