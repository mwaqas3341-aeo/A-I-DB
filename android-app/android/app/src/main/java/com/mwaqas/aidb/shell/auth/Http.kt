package com.mwaqas.aidb.shell.auth

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class HttpResult(val code: Int, val body: String, val headers: Map<String, String>)

/** Thrown when the request could not reach the server at all (offline, timeout, DNS). */
class NetworkException(message: String) : Exception(message)

/** Small HTTPS client with no extra libraries. Never logs URLs, headers or bodies. */
object Http {
    fun request(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        timeoutMs: Int = 20000,
    ): HttpResult {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val out = HashMap<String, String>()
            for ((k, v) in conn.headerFields) {
                if (k != null && v != null && v.isNotEmpty()) out[k.lowercase()] = v[0]
            }
            return HttpResult(code, text, out)
        } catch (e: IOException) {
            throw NetworkException(e.message ?: "network error")
        } finally {
            conn.disconnect()
        }
    }
}
