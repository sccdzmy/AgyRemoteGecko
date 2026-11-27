package com.agymac.agyremote.gecko.drive

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.agymac.agyremote.gecko.data.AppPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class DriveUploadResult(
    val fileId: String,
    val fileName: String,
    val webViewLink: String
)

class DriveUploader(
    private val context: Context,
    private val prefs: AppPreferences
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    suspend fun uploadUri(
        uri: Uri,
        accessToken: String,
        onProgress: (Float) -> Unit
    ): DriveUploadResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val (originalName, fileSize) = queryFileMeta(resolver, uri)
        val mimeType = resolver.getType(uri) ?: "application/octet-stream"
        val prefix = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val finalName = "${prefix}_$originalName"
        val folderId = ensureInboxFolder(accessToken)
        performUpload(resolver, uri, finalName, mimeType, fileSize, folderId, accessToken, onProgress)
    }

    private fun ensureInboxFolder(accessToken: String): String {
        prefs.getDriveFolderId()?.takeIf { it.isNotBlank() }?.let { return it }
        val q = URLEncoder.encode(
            "name = 'Antigravity-Inbox' and mimeType = 'application/vnd.google-apps.folder' and trashed = false",
            "UTF-8"
        )
        val searchReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=$q&fields=files(id)&spaces=drive")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        client.newCall(searchReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val files = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files")
                if (files != null && files.length() > 0) {
                    val id = files.getJSONObject(0).getString("id")
                    prefs.setDriveFolderId(id)
                    return id
                }
            }
        }
        val body = JSONObject().apply {
            put("name", "Antigravity-Inbox")
            put("mimeType", "application/vnd.google-apps.folder")
        }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val createReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?fields=id")
            .header("Authorization", "Bearer $accessToken")
            .post(body)
            .build()
        client.newCall(createReq).execute().use { resp ->
            val str = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("创建目录失败 (${resp.code}): $str")
            val id = JSONObject(str).getString("id")
            prefs.setDriveFolderId(id)
            return id
        }
    }

    private fun performUpload(
        resolver: ContentResolver,
        uri: Uri,
        fileName: String,
        mimeType: String,
        fileSize: Long,
        folderId: String,
        accessToken: String,
        onProgress: (Float) -> Unit
    ): DriveUploadResult {
        val meta = JSONObject().apply {
            put("name", fileName)
            put("parents", JSONArray(listOf(folderId)))
        }.toString()

        val initReq = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id,name,webViewLink")
            .header("Authorization", "Bearer $accessToken")
            .header("X-Upload-Content-Type", mimeType)
            .apply { if (fileSize > 0) header("X-Upload-Content-Length", fileSize.toString()) }
            .post(meta.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val sessionUrl = client.newCall(initReq).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("初始化上传失败 (${resp.code})")
            resp.header("Location") ?: throw IOException("未返回上传 Location")
        }

        val reqBody = object : RequestBody() {
            override fun contentType() = mimeType.toMediaType()
            override fun contentLength(): Long = if (fileSize > 0) fileSize else -1L
            override fun writeTo(sink: BufferedSink) {
                val input = resolver.openInputStream(uri) ?: throw IOException("无法读取文件")
                input.use { stream ->
                    val buf = ByteArray(16 * 1024)
                    var sent = 0L
                    while (true) {
                        val n = stream.read(buf)
                        if (n == -1) break
                        sink.write(buf, 0, n)
                        sent += n
                        if (fileSize > 0) onProgress((sent.toFloat() / fileSize).coerceIn(0f, 1f))
                    }
                    sink.flush()
                }
            }
        }

        client.newCall(Request.Builder().url(sessionUrl).put(reqBody).build()).execute().use { resp ->
            val str = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("上传失败 (${resp.code}): $str")
            val json = JSONObject(str)
            val id = json.getString("id")
            val name = json.optString("name", fileName)
            val link = json.optString("webViewLink").ifBlank { "https://drive.google.com/file/d/$id/view" }
            onProgress(1f)
            return DriveUploadResult(id, name, link)
        }
    }

    private fun queryFileMeta(resolver: ContentResolver, uri: Uri): Pair<String, Long> {
        var name = "upload_${System.currentTimeMillis()}"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) {
                    val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nIdx >= 0) c.getString(nIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    if (sIdx >= 0 && !c.isNull(sIdx)) size = c.getLong(sIdx)
                }
            }
        return name to size
    }
}
