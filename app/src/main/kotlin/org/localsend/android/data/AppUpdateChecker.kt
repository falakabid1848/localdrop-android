package org.localsend.android.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

@Serializable
data class RemoteUpdateConfig(
    val minVersionCode: Long = 1L,
    val latestVersionCode: Long = 1L,
    val forceUpdate: Boolean = false,
    val title: String = "Update Available",
    val message: String = "A newer version of LocalDrop is available on Google Play.",
    val storeUrl: String = "https://play.google.com/store/apps/details?id=org.localsend.android"
)

data class AppUpdatePrompt(
    val title: String,
    val message: String,
    val storeUrl: String,
    val isForced: Boolean
)

object AppUpdateChecker {
    /**
     * Point this to your hosted web dashboard JSON endpoint (e.g. https://yourdomain.com/localdrop-version.json)
     * Example JSON:
     * {
     *   "minVersionCode": 2,
     *   "latestVersionCode": 2,
     *   "forceUpdate": true,
     *   "title": "Update Required",
     *   "message": "Please update LocalDrop to continue.",
     *   "storeUrl": "https://play.google.com/store/apps/details?id=org.localsend.android"
     * }
     */
    const val UPDATE_DASHBOARD_JSON_URL =
        "https://raw.githubusercontent.com/falakabid1848/localdrop-android/main/docs/update.json"

    private val json = Json { ignoreUnknownKeys = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    suspend fun checkForUpdate(
        context: Context,
        configUrl: String = UPDATE_DASHBOARD_JSON_URL
    ): AppUpdatePrompt? = withContext(Dispatchers.IO) {
        if (configUrl.isBlank()) return@withContext null

        val currentVersionCode = getCurrentVersionCode(context)
        val request = Request.Builder().url(configUrl).get().build()

        val config = runCatching {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                json.decodeFromString<RemoteUpdateConfig>(body)
            }
        }.getOrNull() ?: return@withContext null

        val mustForce = config.forceUpdate || currentVersionCode < config.minVersionCode
        if (mustForce || currentVersionCode < config.latestVersionCode) {
            AppUpdatePrompt(
                title = config.title,
                message = config.message,
                storeUrl = config.storeUrl,
                isForced = mustForce
            )
        } else {
            null
        }
    }

    fun openStoreForUpdate(context: Context, storeUrl: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(storeUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun getCurrentVersionCode(context: Context): Long {
        return runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        }.getOrDefault(1L)
    }
}
