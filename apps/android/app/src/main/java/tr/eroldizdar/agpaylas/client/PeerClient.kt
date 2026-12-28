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

    fun checkLatestRelease(): Pair<String, String>? {
        return try {
            val conn = (URL("https://api.github.com/repos/edizdar/AgPaylas/releases/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
            }
            if (conn.responseCode !in 200..299) return null
            val o = JSONObject(conn.inputStream.bufferedReader().readText())
            o.optString("tag_name") to o.optString("html_url")
        } catch (_: Exception) {
            null
        }
    }
}
