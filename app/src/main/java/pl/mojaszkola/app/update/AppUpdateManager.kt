package pl.mojaszkola.app.update

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal const val APP_RELEASES_API = "https://api.github.com/repos/servitantgit/MojaSkola-releases/releases/latest"

 data class AppUpdateRelease(
    val version: String,
    val name: String,
    val releaseUrl: String,
    val apkUrl: String,
    val apkName: String,
    val apkSize: Long,
    val sha256: String?
)

sealed interface AppUpdateCheckResult {
    data class Available(val release: AppUpdateRelease) : AppUpdateCheckResult
    data object UpToDate : AppUpdateCheckResult
    data class Failed(val message: String) : AppUpdateCheckResult
}

sealed interface AppUpdateDownloadState {
    data class Downloading(val id: Long, val progressPercent: Int?) : AppUpdateDownloadState
    data class Downloaded(val id: Long, val version: String) : AppUpdateDownloadState
    data class Failed(val id: Long, val message: String) : AppUpdateDownloadState
}

internal data class ParsedAppVersion(
    val major: Long,
    val minor: Long,
    val patch: Long,
    val prerelease: List<String>?
) : Comparable<ParsedAppVersion> {
    override fun compareTo(other: ParsedAppVersion): Int {
        compareValues(major, other.major).takeIf { it != 0 }?.let { return it }
        compareValues(minor, other.minor).takeIf { it != 0 }?.let { return it }
        compareValues(patch, other.patch).takeIf { it != 0 }?.let { return it }
        if (prerelease == null && other.prerelease == null) return 0
        if (prerelease == null) return 1
        if (other.prerelease == null) return -1
        for (index in 0 until maxOf(prerelease.size, other.prerelease.size)) {
            val left = prerelease.getOrNull(index) ?: return -1
            val right = other.prerelease.getOrNull(index) ?: return 1
            if (left == right) continue
            val leftNumber = left.toLongOrNull()
            val rightNumber = right.toLongOrNull()
            val comparison = when {
                leftNumber != null && rightNumber != null -> leftNumber.compareTo(rightNumber)
                leftNumber != null -> -1
                rightNumber != null -> 1
                else -> left.compareTo(right)
            }
            if (comparison != 0) return comparison
        }
        return 0
    }

    companion object {
        private val pattern = Regex(
            """^v?(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$"""
        )

        fun parse(value: String): ParsedAppVersion? {
            val match = pattern.matchEntire(value.trim()) ?: return null
            val major = match.groupValues[1].toLongOrNull() ?: return null
            val minor = match.groupValues[2].toLongOrNull() ?: return null
            val patch = match.groupValues[3].toLongOrNull() ?: return null
            val prerelease = match.groupValues[4].takeIf { it.isNotEmpty() }?.split(".")
                ?.takeIf { parts -> parts.all { it.isNotEmpty() } }
            return ParsedAppVersion(major, minor, patch, prerelease)
        }
    }
}

internal fun compareAppVersions(left: String, right: String): Int? {
    val parsedLeft = ParsedAppVersion.parse(left) ?: return null
    val parsedRight = ParsedAppVersion.parse(right) ?: return null
    return parsedLeft.compareTo(parsedRight)
}

class AppUpdateManager(context: Context) {
    private val appContext = context.applicationContext
    private val downloadManager = appContext.getSystemService(DownloadManager::class.java)
    private val preferences = appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun checkForUpdate(currentVersion: String): AppUpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(APP_RELEASES_API)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "MojaSzkola-Android")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext AppUpdateCheckResult.Failed(
                        if (response.code == 403 || response.code == 429) {
                            "GitHub тимчасово обмежив перевірку оновлень. Спробуйте пізніше."
                        } else {
                            "Не вдалося перевірити оновлення (HTTP ${response.code})."
                        }
                    )
                }
                val body = response.body?.string().orEmpty()
                if (body.length > MAX_RELEASES_RESPONSE_CHARS) {
                    return@withContext AppUpdateCheckResult.Failed("Відповідь сервера оновлень завелика.")
                }
                val latestRelease = json.parseToJsonElement(body) as? JsonObject
                val releases = parseReleases(
                    latestRelease?.let { JsonArray(listOf(it)) },
                    currentVersion
                )
                val latest = releases.maxWithOrNull { left, right ->
                    compareAppVersions(left.version, right.version) ?: 0
                }
                if (latest == null) AppUpdateCheckResult.UpToDate
                else AppUpdateCheckResult.Available(latest)
            }
        } catch (_: IOException) {
            AppUpdateCheckResult.Failed("Немає з’єднання з GitHub. Перевірте інтернет і повторіть спробу.")
        } catch (_: Exception) {
            AppUpdateCheckResult.Failed("Не вдалося прочитати інформацію про оновлення.")
        }
    }

    fun startDownload(release: AppUpdateRelease): AppUpdateDownloadState {
        val request = DownloadManager.Request(Uri.parse(release.apkUrl))
            .setTitle("Оновлення MojaSzkola")
            .setDescription("Завантаження версії ${release.version}")
            .setMimeType(APK_MIME_TYPE)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
            .setDestinationInExternalFilesDir(
                appContext,
                Environment.DIRECTORY_DOWNLOADS,
                release.apkName
            )
        val id = downloadManager.enqueue(request)
        preferences.edit()
            .putLong(KEY_DOWNLOAD_ID, id)
            .putString(KEY_DOWNLOAD_VERSION, release.version)
            .putString(KEY_DOWNLOAD_SHA256, release.sha256)
            .putBoolean(KEY_AUTO_INSTALL, true)
            .apply()
        return downloadState() ?: AppUpdateDownloadState.Downloading(id, null)
    }

    fun downloadState(): AppUpdateDownloadState? {
        val id = preferences.getLong(KEY_DOWNLOAD_ID, INVALID_DOWNLOAD_ID)
        if (id == INVALID_DOWNLOAD_ID) return null
        val version = preferences.getString(KEY_DOWNLOAD_VERSION, "").orEmpty()
        val query = DownloadManager.Query().setFilterById(id)
        val cursor = downloadManager.query(query) ?: return AppUpdateDownloadState.Failed(id, "Не вдалося перевірити завантаження.")
        cursor.use {
            if (!it.moveToFirst()) {
                preferences.edit().putBoolean(KEY_AUTO_INSTALL, false).apply()
                return AppUpdateDownloadState.Failed(id, "Завантаження не знайдено.")
            }
            return when (it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                DownloadManager.STATUS_PENDING,
                DownloadManager.STATUS_RUNNING,
                DownloadManager.STATUS_PAUSED -> {
                    val downloaded = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    val progress = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else null
                    AppUpdateDownloadState.Downloading(id, progress)
                }
                DownloadManager.STATUS_SUCCESSFUL -> AppUpdateDownloadState.Downloaded(id, version)
                else -> {
                    val reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    preferences.edit().putBoolean(KEY_AUTO_INSTALL, false).apply()
                    AppUpdateDownloadState.Failed(id, "Завантаження не вдалося (код $reason).")
                }
            }
        }
    }

    fun openInstaller(activity: Activity): String? {
        val state = downloadState() as? AppUpdateDownloadState.Downloaded
            ?: return "APK ще не завантажено."
        val uri = downloadManager.getUriForDownloadedFile(state.id) ?: run {
            preferences.edit().putBoolean(KEY_AUTO_INSTALL, false).apply()
            return "Завантажений APK не знайдено."
        }
        val expectedSha256 = preferences.getString(KEY_DOWNLOAD_SHA256, null)
        if (!expectedSha256.isNullOrBlank() && !verifySha256(uri, expectedSha256)) {
            downloadManager.remove(state.id)
            preferences.edit().remove(KEY_DOWNLOAD_ID).remove(KEY_DOWNLOAD_VERSION).remove(KEY_DOWNLOAD_SHA256)
                .putBoolean(KEY_AUTO_INSTALL, false).apply()
            return "Контрольна сума APK не збігається. Файл видалено."
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            activity.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
            )
            return "Дозвольте встановлення для MojaSzkola. Після повернення до застосунку інсталятор відкриється автоматично."
        }
        return try {
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, APK_MIME_TYPE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            activity.startActivity(intent)
            preferences.edit().putBoolean(KEY_AUTO_INSTALL, false).apply()
            null
        } catch (_: Exception) {
            preferences.edit().putBoolean(KEY_AUTO_INSTALL, false).apply()
            "Android не зміг відкрити системний інсталятор."
        }
    }

    fun hasPendingAutoInstall(): Boolean = preferences.getBoolean(KEY_AUTO_INSTALL, false)

    private fun parseReleases(array: JsonArray?, currentVersion: String): List<AppUpdateRelease> {
        val current = ParsedAppVersion.parse(currentVersion) ?: return emptyList()
        return array.orEmpty().mapNotNull { element ->
            val release = element as? JsonObject ?: return@mapNotNull null
            if (release["draft"]?.jsonPrimitive?.contentOrNull != "false") return@mapNotNull null
            val tag = release["tag_name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val version = tag.removePrefix("v")
            val parsedVersion = ParsedAppVersion.parse(version) ?: return@mapNotNull null
            if (parsedVersion <= current) return@mapNotNull null
            val assets = release["assets"] as? JsonArray ?: return@mapNotNull null
            val asset = assets.mapNotNull { it as? JsonObject }.firstOrNull { candidate ->
                val name = candidate["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                name.matches(APK_NAME_PATTERN)
            } ?: return@mapNotNull null
            val apkName = asset["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val apkUrl = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val parsedUrl = Uri.parse(apkUrl)
            if (parsedUrl.scheme != "https" || parsedUrl.host != "github.com" ||
                !parsedUrl.path.orEmpty().contains("/releases/download/")) return@mapNotNull null
            val assetVersion = APK_NAME_PATTERN.matchEntire(apkName)?.groupValues?.getOrNull(1)
            if (assetVersion != version) return@mapNotNull null
            val digest = asset["digest"]?.jsonPrimitive?.contentOrNull
                ?.removePrefix("sha256:")
                ?.takeIf { it.matches(Regex("^[a-fA-F0-9]{64}$")) }
            AppUpdateRelease(
                version = version,
                name = release["name"]?.jsonPrimitive?.contentOrNull ?: "MojaSzkola $version",
                releaseUrl = release["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                apkUrl = apkUrl,
                apkName = apkName,
                apkSize = asset["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                sha256 = digest
            )
        }
    }

    private fun verifySha256(uri: Uri, expected: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val input = appContext.contentResolver.openInputStream(uri) ?: return false
        val actual = input.use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            digest.digest().joinToString("") { byte -> "%02x".format(byte) }
        }
        return actual.equals(expected, ignoreCase = true)
    }

    companion object {
        private const val PREFERENCES = "app_update"
        private const val KEY_DOWNLOAD_ID = "download_id"
        private const val KEY_DOWNLOAD_VERSION = "download_version"
        private const val KEY_DOWNLOAD_SHA256 = "download_sha256"
        private const val KEY_AUTO_INSTALL = "auto_install_after_download"
        private const val INVALID_DOWNLOAD_ID = -1L
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val MAX_RELEASES_RESPONSE_CHARS = 2 * 1024 * 1024
        private val APK_NAME_PATTERN = Regex("""^mojaszkola-([0-9A-Za-z.+-]+)\.apk$""")
    }
}
