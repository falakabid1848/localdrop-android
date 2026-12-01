package org.localsend.android.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.localsend.android.protocol.DeviceSettings
import org.localsend.android.protocol.TransferHistoryItem
import kotlin.random.Random

class SettingsRepository(
    context: Context,
    defaultFingerprint: String
) {
    private val prefs = context.getSharedPreferences("localsend_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _settings = MutableStateFlow(loadSettings(defaultFingerprint))
    val settings: StateFlow<DeviceSettings> = _settings.asStateFlow()

    private val _history = MutableStateFlow(loadHistory())
    val history: StateFlow<List<TransferHistoryItem>> = _history.asStateFlow()

    private fun loadSettings(defaultFingerprint: String): DeviceSettings {
        val existingAlias = prefs.getString(KEY_ALIAS, null)
        val alias = existingAlias ?: generateRandomAlias().also {
            prefs.edit().putString(KEY_ALIAS, it).apply()
        }
        val fingerprint = prefs.getString(KEY_FINGERPRINT, null) ?: defaultFingerprint.also {
            prefs.edit().putString(KEY_FINGERPRINT, it).apply()
        }
        val useHttps = if (!prefs.getBoolean(KEY_WEB_HTTP_MIGRATED, false)) {
            prefs.edit().putBoolean(KEY_USE_HTTPS, false).putBoolean(KEY_WEB_HTTP_MIGRATED, true).apply()
            false
        } else {
            prefs.getBoolean(KEY_USE_HTTPS, false)
        }
        return DeviceSettings(
            alias = alias,
            fingerprint = fingerprint,
            port = prefs.getInt(KEY_PORT, 53317),
            useHttps = useHttps,
            quickSave = prefs.getBoolean(KEY_QUICK_SAVE, false),
            pin = prefs.getString(KEY_PIN, "") ?: "",
            saveToDownloads = prefs.getBoolean(KEY_SAVE_TO_DOWNLOADS, true),
            saveMediaToGallery = prefs.getBoolean(KEY_SAVE_MEDIA_TO_GALLERY, true),
            customSaveFolderUri = prefs.getString(KEY_CUSTOM_FOLDER_URI, null),
            customSaveFolderLabel = prefs.getString(KEY_CUSTOM_FOLDER_LABEL, null),
            adFreeUntilMs = prefs.getLong(KEY_AD_FREE_UNTIL, 0L)
        )
    }

    fun updateSettings(transform: (DeviceSettings) -> DeviceSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        prefs.edit()
            .putString(KEY_ALIAS, updated.alias)
            .putString(KEY_FINGERPRINT, updated.fingerprint)
            .putInt(KEY_PORT, updated.port)
            .putBoolean(KEY_USE_HTTPS, updated.useHttps)
            .putBoolean(KEY_QUICK_SAVE, updated.quickSave)
            .putString(KEY_PIN, updated.pin)
            .putBoolean(KEY_SAVE_TO_DOWNLOADS, updated.saveToDownloads)
            .putBoolean(KEY_SAVE_MEDIA_TO_GALLERY, updated.saveMediaToGallery)
            .putString(KEY_CUSTOM_FOLDER_URI, updated.customSaveFolderUri)
            .putString(KEY_CUSTOM_FOLDER_LABEL, updated.customSaveFolderLabel)
            .putLong(KEY_AD_FREE_UNTIL, updated.adFreeUntilMs)
            .apply()
    }

    fun addHistoryItem(item: TransferHistoryItem) {
        val updated = (listOf(item) + _history.value).take(100)
        _history.value = updated
        prefs.edit().putString(KEY_HISTORY, json.encodeToString(updated)).apply()
    }

    fun clearHistory() {
        _history.value = emptyList()
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    private fun loadHistory(): List<TransferHistoryItem> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<TransferHistoryItem>>(raw) }.getOrDefault(emptyList())
    }

    companion object {
        private const val KEY_ALIAS = "alias"
        private const val KEY_FINGERPRINT = "fingerprint"
        private const val KEY_PORT = "port"
        private const val KEY_USE_HTTPS = "use_https"
        private const val KEY_WEB_HTTP_MIGRATED = "web_http_migrated_v1"
        private const val KEY_QUICK_SAVE = "quick_save"
        private const val KEY_PIN = "pin"
        private const val KEY_SAVE_TO_DOWNLOADS = "save_to_downloads"
        private const val KEY_SAVE_MEDIA_TO_GALLERY = "save_media_to_gallery"
        private const val KEY_CUSTOM_FOLDER_URI = "custom_folder_uri"
        private const val KEY_CUSTOM_FOLDER_LABEL = "custom_folder_label"
        private const val KEY_AD_FREE_UNTIL = "ad_free_until_ms"
        private const val KEY_HISTORY = "transfer_history"

        private val ADJECTIVES = listOf(
            "Swift", "Crisp", "Bright", "Calm", "Clever", "Cool", "Fresh",
            "Gentle", "Happy", "Keen", "Lively", "Neat", "Noble", "Quick", "Sunny"
        )
        private val NOUNS = listOf(
            "Mango", "Panda", "Falcon", "Cedar", "Breeze", "Comet", "Dolphin",
            "Ember", "Finch", "Harbor", "Lotus", "Maple", "Otter", "Pebble", "Spark"
        )

        fun generateRandomAlias(): String {
            val adj = ADJECTIVES[Random.nextInt(ADJECTIVES.size)]
            val noun = NOUNS[Random.nextInt(NOUNS.size)]
            return "$adj $noun"
        }
    }
}
