package com.thaitrungtin.docthongbao.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.thaitrungtin.docthongbao.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val notes: String
)

object UpdateParser {

    private val INT_FIELD_CACHE = mutableMapOf<String, Regex>()
    private val STR_FIELD_CACHE = mutableMapOf<String, Regex>()

    /**
     * Pure-Kotlin flat JSON parser for release/version.json so it works identically on Android
     * and in JVM unit tests without extra dependencies.
     */
    fun parseVersionJson(rawJson: String): UpdateInfo? {
        val code = extractInt(rawJson, "versionCode") ?: return null
        val name = extractString(rawJson, "versionName")?.takeIf { it.isNotEmpty() } ?: return null
        val url = extractString(rawJson, "apkUrl")?.takeIf { it.startsWith("https://") } ?: return null
        val notes = extractString(rawJson, "notes").orEmpty()
        return UpdateInfo(
            versionCode = code,
            versionName = name,
            apkUrl = url,
            notes = notes
        )
    }

    private fun extractInt(json: String, field: String): Int? {
        val regex = INT_FIELD_CACHE.getOrPut(field) {
            Regex(""""$field"\s*:\s*(\d+)""")
        }
        return regex.find(json)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun extractString(json: String, field: String): String? {
        val regex = STR_FIELD_CACHE.getOrPut(field) {
            Regex(""""$field"\s*:\s*"((?:\\.|[^"\\])*)"""")
        }
        val raw = regex.find(json)?.groupValues?.getOrNull(1) ?: return null
        return raw
            .replace("\\n", "\n")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
    }
}

sealed class UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult()
    data class UpToDate(val currentVersion: String) : UpdateCheckResult()
    data class Failed(val message: String) : UpdateCheckResult()
}

object AppUpdater {

    const val VERSION_API_URL =
        "https://api.github.com/repos/ThaiTrungTin/appdienthoai/contents/release/version.json"
    const val VERSION_JSON_URL =
        "https://raw.githubusercontent.com/ThaiTrungTin/appdienthoai/main/release/version.json"

    private const val MIN_VALID_APK_BYTES = 100_000L

    fun checkForUpdate(): UpdateCheckResult {
        return try {
            val body = fetchVersionText(VERSION_API_URL, acceptHeader = "application/vnd.github.raw")
                ?: fetchVersionText(VERSION_JSON_URL, acceptHeader = null)
                ?: return UpdateCheckResult.Failed("Không kết nối được GitHub")

            val info = UpdateParser.parseVersionJson(body)
                ?: return UpdateCheckResult.Failed("Dữ liệu phiên bản không hợp lệ")

            if (info.versionCode > BuildConfig.VERSION_CODE) {
                UpdateCheckResult.Available(info)
            } else {
                UpdateCheckResult.UpToDate(BuildConfig.VERSION_NAME)
            }
        } catch (e: Exception) {
            UpdateCheckResult.Failed("Không kiểm tra được cập nhật (${e.javaClass.simpleName})")
        }
    }

    private fun fetchVersionText(url: String, acceptHeader: String?): String? {
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("User-Agent", "DocThongBao-Android")
                if (acceptHeader != null) {
                    setRequestProperty("Accept", acceptHeader)
                }
            }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                conn.disconnect()
                return null
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()
            text
        } catch (_: Exception) {
            null
        }
    }

    fun downloadApk(
        context: Context,
        apkUrl: String,
        onProgress: (Int) -> Unit
    ): Result<File> {
        return runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val outFile = File(dir, "DocThongBao-update.apk")
            if (outFile.exists()) outFile.delete()

            val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            val status = conn.responseCode
            if (status != HttpURLConnection.HTTP_OK) {
                conn.disconnect()
                error("Tải file thất bại (HTTP $status)")
            }

            val total = conn.contentLengthLong
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                        downloaded += read
                        if (total > 0) {
                            onProgress(((downloaded * 100) / total).toInt().coerceIn(0, 100))
                        }
                    }
                    output.flush()
                }
            }
            conn.disconnect()

            if (outFile.length() < MIN_VALID_APK_BYTES) {
                outFile.delete()
                error("File tải về không hợp lệ")
            }
            outFile
        }
    }

    fun canInstallApks(context: Context): Boolean {
        return context.packageManager.canRequestPackageInstalls()
    }

    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun launchInstaller(context: Context, apkFile: File): Boolean {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
