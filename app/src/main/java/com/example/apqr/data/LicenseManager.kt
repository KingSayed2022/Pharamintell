package com.example.apqr.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import com.example.apqr.domain.LicensePlan
import com.example.apqr.domain.LicenseState
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

class LicenseManager(private val context: Context) {
    private val prefs = context.getSharedPreferences("pharmaqlines_license_vault", Context.MODE_PRIVATE)

    @SuppressLint("HardwareIds")
    fun computeMachineId(): String {
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "UNKNOWN_ID"
        val raw = "PHARMAQLINES_SALT_V1|$androidId|${Build.BOARD}|${Build.HARDWARE}|${Build.MANUFACTURER}|${Build.MODEL}"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02X".format(it) }.take(20).chunked(4).joinToString("-")
    }

    fun load(): LicenseState {
        val machineId = computeMachineId()
        val storedMachine = prefs.getString("machine_id", "") ?: ""
        val planName = prefs.getString("plan", LicensePlan.TRIAL_15_DAYS.name) ?: LicensePlan.TRIAL_15_DAYS.name
        val plan = runCatching { LicensePlan.valueOf(planName) }.getOrDefault(LicensePlan.TRIAL_15_DAYS)
        val now = System.currentTimeMillis()
        val lastSeen = prefs.getLong("last_seen_ms", 0L)
        if (!prefs.contains("initialized")) return startOneShotTrial(machineId, "Evaluation Preview Org")
        if (storedMachine.isNotEmpty() && storedMachine != machineId) {
            return LicenseState(machineId, LicensePlan.UNLICENSED, trialConsumedOnDevice = true, clockTamperDetected = true)
        }
        val tampered = lastSeen > 0L && now + 7_200_000L < lastSeen
        val expStored = prefs.getLong("expires_ms", -1L)
        prefs.edit().putLong("last_seen_ms", maxOf(now, lastSeen)).apply()
        return LicenseState(
            machineId = machineId, plan = plan,
            licensedOrg = prefs.getString("org", "Evaluation Preview Org") ?: "",
            activatedAtMillis = prefs.getLong("activated_ms", now),
            expiresAtMillis = if (expStored > 0L) expStored else null,
            lastSeenMillis = maxOf(now, lastSeen),
            trialConsumedOnDevice = prefs.getBoolean("trial_consumed", false),
            licenseKeyOrToken = prefs.getString("token", "") ?: "",
            clockTamperDetected = tampered,
            simulatedExpired = prefs.getBoolean("sim_expired", false)
        )
    }

    fun startOneShotTrial(machineId: String = computeMachineId(), orgName: String = "Evaluation Preview Org"): LicenseState {
        if (prefs.getBoolean("trial_consumed", false)) return load()
        val now = System.currentTimeMillis()
        val exp = now + 15L * 86_400_000L
        val token = "PQTRIAL-${machineId.take(9)}-${UUID.randomUUID().toString().take(8).uppercase(Locale.US)}"
        prefs.edit()
            .putBoolean("initialized", true).putBoolean("trial_consumed", true)
            .putString("machine_id", machineId).putString("plan", LicensePlan.TRIAL_15_DAYS.name)
            .putString("org", orgName).putLong("activated_ms", now).putLong("expires_ms", exp)
            .putLong("last_seen_ms", now).putString("token", token).putBoolean("sim_expired", false)
            .apply()
        return load()
    }

    fun activatePaidDemoKey(rawKey: String, orgName: String): Result<LicenseState> {
        val cleaned = rawKey.trim().uppercase(Locale.US)
        val plan = when {
            cleaned.startsWith("PQ2Y-") && cleaned.length >= 10 -> LicensePlan.SUBSCRIPTION_2_YEARS
            cleaned.startsWith("PQFV-") && cleaned.length >= 10 -> LicensePlan.PERPETUAL_FOREVER
            else -> return Result.failure(IllegalArgumentException("Use format PQ2Y-XXXXX (2-Year) or PQFV-XXXXX (Forever Perpetual)."))
        }
        val now = System.currentTimeMillis()
        val exp = plan.durationDays?.let { now + it.toLong() * 86_400_000L } ?: -1L
        prefs.edit()
            .putBoolean("initialized", true).putString("machine_id", computeMachineId())
            .putString("plan", plan.name).putString("org", orgName.ifBlank { "Licensed Pharma Org" })
            .putLong("activated_ms", now).putLong("expires_ms", exp).putLong("last_seen_ms", now)
            .putString("token", cleaned).putBoolean("sim_expired", false)
            .apply()
        return Result.success(load())
    }

    fun setSimulatedExpired(expired: Boolean): LicenseState {
        prefs.edit().putBoolean("sim_expired", expired).apply()
        return load()
    }

    fun generateOfflineRequestPayload(orgName: String): String = """{
  "format": "pharmaqlines.pqreq.v1",
  "machine_id": "${computeMachineId()}",
  "organization": "${orgName.ifBlank { "Your Pharma Organization" }}",
  "platform": "Preview (Target: Windows 7 SP1 / 10 / 11)",
  "requested_at_ms": ${System.currentTimeMillis()}
}"""
}
