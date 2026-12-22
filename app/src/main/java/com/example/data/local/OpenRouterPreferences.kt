package com.example.data.local

import android.content.Context
import com.example.data.model.AiProviderMode
import com.example.data.model.OpenRouterConfigState
import com.example.data.model.OpenRouterModelInfo
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local device-only preferences for AI provider mode and OpenRouter free-model settings.
 * User-entered API keys live in a dedicated SharedPreferences file excluded from Android backups.
 */
class OpenRouterPreferences(context: Context) {

    private val generalPrefs = context.applicationContext.getSharedPreferences(
        PREFS_GENERAL,
        Context.MODE_PRIVATE
    )
    private val secretPrefs = context.applicationContext.getSharedPreferences(
        PREFS_SECRET,
        Context.MODE_PRIVATE
    )

    fun loadProviderMode(): AiProviderMode {
        val stored = generalPrefs.getString(KEY_PROVIDER_MODE, null)
        if (!stored.isNullOrBlank()) {
            return runCatching { AiProviderMode.valueOf(stored) }.getOrDefault(AiProviderMode.GEMINI)
        }
        // Migrate prior boolean toggle cleanly
        val legacyOffline = generalPrefs.getBoolean(KEY_LEGACY_OFFLINE_MODE, false)
        return if (legacyOffline) AiProviderMode.OFFLINE else AiProviderMode.GEMINI
    }

    fun saveProviderMode(mode: AiProviderMode) {
        generalPrefs.edit()
            .putString(KEY_PROVIDER_MODE, mode.name)
            .putBoolean(KEY_LEGACY_OFFLINE_MODE, mode == AiProviderMode.OFFLINE)
            .apply()
    }

    fun getUserApiKey(): String {
        val raw = secretPrefs.getString(KEY_OPENROUTER_API_KEY, "").orEmpty().trim()
        if (raw.isEmpty()) return ""
        if (KeystoreCipher.isEncryptedEnvelope(raw)) {
            return KeystoreCipher.decrypt(raw).orEmpty().trim()
        }
        // Migrate any earlier plain entry into Android Keystore encryption automatically.
        saveUserApiKey(raw)
        return raw
    }

    fun saveUserApiKey(apiKey: String) {
        val cleaned = apiKey.trim()
        secretPrefs.edit().apply {
            if (cleaned.isEmpty()) {
                remove(KEY_OPENROUTER_API_KEY)
            } else {
                val encrypted = runCatching { KeystoreCipher.encrypt(cleaned) }.getOrNull()
                if (encrypted != null) {
                    putString(KEY_OPENROUTER_API_KEY, encrypted)
                } else {
                    remove(KEY_OPENROUTER_API_KEY)
                }
            }
        }.apply()
    }

    fun clearUserApiKey() {
        secretPrefs.edit().remove(KEY_OPENROUTER_API_KEY).apply()
    }

    fun getEffectiveApiKey(): String = getUserApiKey()

    fun loadSelectedModelId(): String =
        generalPrefs.getString(KEY_SELECTED_MODEL, null)
            ?.takeIf { it.isNotBlank() }
            ?: OpenRouterConfigState.DEFAULT_OPENROUTER_MODEL

    fun saveSelectedModelId(modelId: String) {
        val cleaned = modelId.trim().ifEmpty { OpenRouterConfigState.DEFAULT_OPENROUTER_MODEL }
        generalPrefs.edit().putString(KEY_SELECTED_MODEL, cleaned).apply()
    }

    fun loadAutoSwitch(): Boolean = generalPrefs.getBoolean(KEY_AUTO_SWITCH, true)

    fun saveAutoSwitch(enabled: Boolean) {
        generalPrefs.edit().putBoolean(KEY_AUTO_SWITCH, enabled).apply()
    }

    fun loadCachedModels(): List<OpenRouterModelInfo> {
        val raw = generalPrefs.getString(KEY_CACHED_MODELS, null).orEmpty()
        if (raw.isBlank()) return OpenRouterConfigState.DEFAULT_OPENROUTER_MODELS
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    if (id.isEmpty()) continue
                    add(
                        OpenRouterModelInfo(
                            id = id,
                            displayName = obj.optString("name", id).ifBlank { id },
                            contextLength = obj.optInt("ctx", 0)
                        )
                    )
                }
            }.ifEmpty { OpenRouterConfigState.DEFAULT_OPENROUTER_MODELS }
        }.getOrDefault(OpenRouterConfigState.DEFAULT_OPENROUTER_MODELS)
    }

    fun saveCachedModels(models: List<OpenRouterModelInfo>, refreshedLabel: String) {
        val arr = JSONArray()
        models.forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("name", m.displayName)
                    .put("ctx", m.contextLength)
            )
        }
        generalPrefs.edit()
            .putString(KEY_CACHED_MODELS, arr.toString())
            .putString(KEY_REFRESHED_LABEL, refreshedLabel)
            .apply()
    }

    fun loadLastRefreshedLabel(): String =
        generalPrefs.getString(KEY_REFRESHED_LABEL, null)
            ?.takeIf { it.isNotBlank() }
            ?: "Built-in list — tap Refresh for live free models"

    fun buildConfigState(
        isRefreshingModels: Boolean = false,
        lastModelUsed: String? = null
    ): OpenRouterConfigState {
        val cached = loadCachedModels()
        val selected = loadSelectedModelId()
        return OpenRouterConfigState(
            hasUserKey = getUserApiKey().isNotEmpty(),
            selectedModelId = selected,
            autoSwitchFreeModels = loadAutoSwitch(),
            availableFreeModels = cached,
            isRefreshingModels = isRefreshingModels,
            lastRefreshedLabel = loadLastRefreshedLabel(),
            lastModelUsed = lastModelUsed
        )
    }

    private companion object {
        const val PREFS_GENERAL = "gmpilot_prefs"
        const val PREFS_SECRET = "gmpilot_openrouter_secrets"
        const val KEY_LEGACY_OFFLINE_MODE = "offline_search_mode"
        const val KEY_PROVIDER_MODE = "ai_provider_mode"
        const val KEY_OPENROUTER_API_KEY = "openrouter_api_key"
        const val KEY_SELECTED_MODEL = "openrouter_selected_model"
        const val KEY_AUTO_SWITCH = "openrouter_auto_switch"
        const val KEY_CACHED_MODELS = "openrouter_cached_models"
        const val KEY_REFRESHED_LABEL = "openrouter_refreshed_label"
    }
}
