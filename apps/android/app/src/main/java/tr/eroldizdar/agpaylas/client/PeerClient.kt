package tr.eroldizdar.agpaylas.client

import org.json.JSONObject
import tr.eroldizdar.agpaylas.data.FileItem
import tr.eroldizdar.agpaylas.data.PeerInfo
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object PeerClient {
    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun hello(address: String, myBeaconJson: String): PeerInfo {
        val clean = address.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
        val host = clean.substringBefore(':')
        val port = clean.substringAfter(':', "45455").toInt()
        val conn = (URL("http://$host:$port/api/peers/hello").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 3500
            readTimeout = 3500
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        conn.outputStream.use { it.write(myBeaconJson.toByteArray(Charsets.UTF_8)) }
        val text = conn.inputStream.bufferedReader().readText()
        val o = JSONObject(text)
        return PeerInfo(
            id = o.optString("id"),
            name = o.optString("name", "Device"),
            platform = o.optString("platform", "other"),
            host = host,
            httpPort = o.optInt("httpPort", port),
            shareLabel = o.optString("shareLabel", "Shared"),
            accessMode = o.optString("accessMode", "full"),
            version = o.optString("version", "1.0.0"),
            lastSeenMs = System.currentTimeMillis(),
            online = true
        )
    }

    fun listFiles(baseUrl: String, path: String): List<FileItem> {
        val url = "$baseUrl/api/files?path=${enc(path)}"
        val text = URL(url).openStream().bufferedReader().readText()
        val arr = JSONObject(text).optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<FileItem>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                FileItem(
                    name = o.optString("name"),
                    relativePath = o.optString("relativePath"),
                    isDir = o.optBoolean("isDir"),
                    size = o.optLong("size"),
                    modifiedAt = o.optString("modifiedAt"),
                    mimeType = o.optString("mimeType"),
                    editable = o.optBoolean("editable")
                )
            )
        }
        return out.sortedWith(compareByDescending<FileItem> { it.isDir }.thenBy { it.name.lowercase() })
    }

    fun downloadFile(baseUrl: String, relPath: String, dest: File) {
        val conn = URL("$baseUrl/api/files/download?path=${enc(relPath)}").openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 30000
        conn.inputStream.use { inp ->
            FileOutputStream(dest).use { out -> inp.copyTo(out) }
        }
    }

    fun readText(baseUrl: String, relPath: String): Pair<String, String> {
        val text = URL("$baseUrl/api/files/preview?path=${enc(relPath)}").openStream().bufferedReader().readText()
        val o = JSONObject(text)
        return o.optString("content", "") to o.optString("modifiedAt", "")
    }

    fun saveText(baseUrl: String, relPath: String, content: String, expectedMtime: String): Int {
        val conn = (URL("$baseUrl/api/files/content?path=${enc(relPath)}").openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        val body = JSONObject().put("content", content).put("expectedMtime", expectedMtime).toString()
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return conn.responseCode
    }

    fun mkdir(baseUrl: String, parentPath: String, name: String): Int {
        val conn = (URL("$baseUrl/api/files/mkdir").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        val body = JSONObject().put("path", parentPath).put("name", name).toString()
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return conn.responseCode
    }

    fun rename(baseUrl: String, relPath: String, newName: String): Int {
        val conn = (URL("$baseUrl/api/files/rename").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        val body = JSONObject().put("path", relPath).put("newName", newName).toString()
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return conn.responseCode
    }

    fun delete(baseUrl: String, relPath: String): Int {
        val conn = (URL("$baseUrl/api/files?path=${enc(relPath)}").openConnection() as HttpURLConnection).apply {
            requestMethod = "DELETE"
        }
        return conn.responseCode
    }

    fun uploadStream(baseUrl: String, dirPath: String, fileName: String, input: InputStream): Int {
        val boundary = "----AgPaylasBoundary${System.currentTimeMillis()}"
        val conn = (URL("$baseUrl/api/files/upload?path=${enc(dirPath)}&conflict=rename").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setChunkedStreamingMode(64 * 1024)
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        BufferedOutputStream(conn.outputStream).use { bos ->
            val header = buildString {
                append("--").append(boundary).append("\r\n")
                append("Content-Disposition: form-data; name=\"file\"; filename=\"")
                append(fileName.replace("\"", "").replace("\r", "").replace("\n", ""))
                append("\"\r\n")
                append("Content-Type: application/octet-stream\r\n\r\n")
            }
            bos.write(header.toByteArray(Charsets.UTF_8))
            input.copyTo(bos)
            bos.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
            bos.flush()
        }
        return conn.responseCode
    }

    data class AndroidUpdateInfo(
        val tagName: String,
        val apkName: String,
        val apkDownloadUrl: String,
        val apkSize: Long
    )

    private fun isNewerVersion(remoteTag: String, current: String): Boolean {
        val r = remoteTag.trim().removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val c = current.trim().removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0..2) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    /**
     * Checks GitHub Releases for the newest release that actually contains an .apk asset.
     * Desktop-only releases (without an APK) are ignored so Android never shows false updates.
     */
    fun checkLatestAndroidUpdate(currentVersion: String): AndroidUpdateInfo? {
        return try {
            val conn = (URL("https://api.github.com/repos/edizdar/AgPaylas/releases?per_page=10").openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4000
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode !in 200..299) return null
            val arr = org.json.JSONArray(conn.inputStream.bufferedReader().readText())
            for (i in 0 until arr.length()) {
                val rel = arr.getJSONObject(i)
                if (rel.optBoolean("draft") || rel.optBoolean("prerelease")) continue
                val tag = rel.optString("tag_name").trim()
                val assets = rel.optJSONArray("assets") ?: continue
                for (j in 0 until assets.length()) {
                    val a = assets.getJSONObject(j)
                    val name = a.optString("name")
                    val dlUrl = a.optString("browser_download_url")
                    if (name.endsWith(".apk", ignoreCase = true) && dlUrl.startsWith("https://")) {
                        if (isNewerVersion(tag, currentVersion)) {
                            return AndroidUpdateInfo(tag, name, dlUrl, a.optLong("size", 0L))
                        }
                        // First (newest) APK release is not newer than currentVersion
                        return null
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    fun downloadApk(downloadUrl: String, destFile: File, onProgress: (Int) -> Unit) {
        destFile.parentFile?.mkdirs()
        val tmpFile = File(destFile.parentFile, destFile.name + ".part")
        var url = downloadUrl
        var conn: HttpURLConnection? = null
        var redirects = 0
        while (redirects < 5) {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 30000
                instanceFollowRedirects = false
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location") ?: break
                conn.disconnect()
                url = loc
                redirects++
            } else {
                break
            }
        }
        val activeConn = conn ?: throw Exception("Connection failed")
        if (activeConn.responseCode !in 200..299) {
            throw Exception("HTTP ${activeConn.responseCode}")
        }
        val total = activeConn.contentLengthLong.coerceAtLeast(1L)
        var readTotal = 0L
        var lastPct = -1
        activeConn.inputStream.use { inp ->
            FileOutputStream(tmpFile).use { out ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    readTotal += n
                    val pct = ((readTotal * 100L) / total).toInt().coerceIn(0, 100)
                    if (pct != lastPct) {
                        lastPct = pct
                        onProgress(pct)
                    }
                }
            }
        }
        if (destFile.exists()) destFile.delete()
        if (!tmpFile.renameTo(destFile)) {
            throw Exception("Failed to finalize APK file")
        }
    }
}
