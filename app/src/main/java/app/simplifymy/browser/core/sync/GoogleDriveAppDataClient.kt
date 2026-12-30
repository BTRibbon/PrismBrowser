package app.simplifymy.browser.core.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.util.UUID

data class DriveFileMeta(
    val id: String,
    val name: String,
    val modifiedTimeMs: Long,
    val sizeBytes: Long,
    val appProperties: Map<String, String> = emptyMap(),
)

class DriveAuthExpiredException(message: String = "Google Drive access token expired") : Exception(message)
class DriveApiException(val httpCode: Int, message: String) : Exception(message)

/**
 * Lightweight Google Drive REST API v3 client strictly scoped to the hidden `appDataFolder`
 * partition (`drive.appdata`), never touching or cluttering the user's "My Drive".
 */
class GoogleDriveAppDataClient {

    suspend fun listFiles(accessToken: String): List<DriveFileMeta> = withContext(Dispatchers.IO) {
        val result = ArrayList<DriveFileMeta>()
        var pageToken: String? = null
        do {
            val urlStr = buildString {
                append(DRIVE_FILES_URL)
                append("?spaces=appDataFolder")
                append("&pageSize=1000")
                append("&fields=").append(enc("nextPageToken,files(id,name,modifiedTime,size,appProperties)"))
                if (!pageToken.isNullOrBlank()) {
                    append("&pageToken=").append(enc(pageToken))
                }
            }
            val conn = openAuthorized(urlStr, accessToken, "GET")
            try {
                val code = conn.responseCode
                val body = readBody(conn, code)
                ensureOk(code, body)
                val root = JSONObject(body)
                val files = root.optJSONArray("files")
                if (files != null) {
                    for (i in 0 until files.length()) {
                        parseFileMeta(files.optJSONObject(i))?.let(result::add)
                    }
                }
                pageToken = root.optString("nextPageToken").takeIf { it.isNotBlank() }
            } finally {
                conn.disconnect()
            }
        } while (!pageToken.isNullOrBlank())
        result
    }

    suspend fun downloadBytes(accessToken: String, fileId: String): ByteArray = withContext(Dispatchers.IO) {
        val urlStr = "$DRIVE_FILES_URL/${enc(fileId)}?alt=media"
        val conn = openAuthorized(urlStr, accessToken, "GET")
        try {
            val code = conn.responseCode
            if (code == 401) throw DriveAuthExpiredException()
            if (code !in 200..299) {
                val errBody = readBody(conn, code)
                throw DriveApiException(code, extractErrorMessage(code, errBody))
            }
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun uploadMultipart(
        accessToken: String,
        existingFileId: String?,
        name: String,
        mimeType: String,
        bytes: ByteArray,
        appProperties: Map<String, String> = emptyMap(),
    ): DriveFileMeta = withContext(Dispatchers.IO) {
        val boundary = "prism_sync_${UUID.randomUUID().toString().replace("-", "")}"
        val metaJson = JSONObject().put("name", name)
        if (existingFileId == null) {
            metaJson.put("parents", JSONArray().put("appDataFolder"))
        }
        if (appProperties.isNotEmpty()) {
            val propsObj = JSONObject()
            appProperties.forEach { (k, v) -> propsObj.put(k, v) }
            metaJson.put("appProperties", propsObj)
        }

        val payload = ByteArrayOutputStream(bytes.size + 512).apply {
            write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray(Charsets.UTF_8))
            write(metaJson.toString().toByteArray(Charsets.UTF_8))
            write("\r\n--$boundary\r\nContent-Type: $mimeType\r\n\r\n".toByteArray(Charsets.UTF_8))
            write(bytes)
            write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        }.toByteArray()

        val urlStr = if (existingFileId == null) {
            "$DRIVE_UPLOAD_URL?uploadType=multipart&fields=${enc("id,name,modifiedTime,size,appProperties")}"
        } else {
            "$DRIVE_UPLOAD_URL/${enc(existingFileId)}?uploadType=multipart&fields=${enc("id,name,modifiedTime,size,appProperties")}"
        }
        val method = if (existingFileId == null) "POST" else "PATCH"
        val conn = openAuthorized(urlStr, accessToken, method).apply {
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
            setFixedLengthStreamingMode(payload.size)
        }
        try {
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            val body = readBody(conn, code)
            ensureOk(code, body)
            parseFileMeta(JSONObject(body))
                ?: throw DriveApiException(code, "Unexpected upload response")
        } finally {
            conn.disconnect()
        }
    }

    suspend fun deleteFile(accessToken: String, fileId: String) = withContext(Dispatchers.IO) {
        val urlStr = "$DRIVE_FILES_URL/${enc(fileId)}"
        val conn = openAuthorized(urlStr, accessToken, "DELETE")
        try {
            val code = conn.responseCode
            if (code == 404) return@withContext
            val body = readBody(conn, code)
            ensureOk(code, body)
        } finally {
            conn.disconnect()
        }
    }

    private fun openAuthorized(urlStr: String, accessToken: String, method: String): HttpURLConnection =
        (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }

    private fun readBody(conn: HttpURLConnection, code: Int): String {
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
    }

    private fun ensureOk(code: Int, body: String) {
        if (code == 401) throw DriveAuthExpiredException()
        if (code !in 200..299) throw DriveApiException(code, extractErrorMessage(code, body))
    }

    private fun extractErrorMessage(code: Int, body: String): String =
        runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Google Drive HTTP $code"

    private fun parseFileMeta(obj: JSONObject?): DriveFileMeta? {
        if (obj == null) return null
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
        val name = obj.optString("name").takeIf { it.isNotBlank() } ?: return null
        val modifiedMs = obj.optString("modifiedTime").takeIf { it.isNotBlank() }?.let {
            runCatching { Instant.parse(it).toEpochMilli() }.getOrDefault(0L)
        } ?: 0L
        val sizeBytes = obj.optString("size").toLongOrNull() ?: obj.optLong("size", 0L)
        val props = LinkedHashMap<String, String>()
        obj.optJSONObject("appProperties")?.let { p ->
            val iter = p.keys()
            while (iter.hasNext()) {
                val k = iter.next()
                props[k] = p.optString(k)
            }
        }
        return DriveFileMeta(
            id = id,
            name = name,
            modifiedTimeMs = modifiedMs,
            sizeBytes = sizeBytes,
            appProperties = props,
        )
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        private const val DRIVE_FILES_URL = "https://www.googleapis.com/drive/v3/files"
        private const val DRIVE_UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
    }
}
