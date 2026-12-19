package com.mwaqas.aidb.shell.auth

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class HttpBytes(val code: Int, val bytes: ByteArray, val headers: Map<String, String>)

/** The two things the small built-in client cannot do: PATCH requests and downloading binary files. */
object HttpExtra {
    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    fun patch(url: String, headers: Map<String, String>, body: String): HttpResult {
        try {
            val b = Request.Builder().url(url).patch(body.toRequestBody("application/json".toMediaType()))
            for ((k, v) in headers) b.header(k, v)
            client.newCall(b.build()).execute().use { r ->
                val text = r.body?.string() ?: ""
                val out = HashMap<String, String>()
                for (name in r.headers.names()) out[name.lowercase()] = r.header(name) ?: ""
                return HttpResult(r.code, text, out)
            }
        } catch (e: IOException) {
            throw NetworkException(e.message ?: "network error")
        }
    }

    fun getBytes(url: String, headers: Map<String, String>): HttpBytes {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 20000
            conn.readTimeout = 60000
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            val data = stream?.use { it.readBytes() } ?: ByteArray(0)
            val out = HashMap<String, String>()
            for ((k, v) in conn.headerFields) {
                if (k != null && v != null && v.isNotEmpty()) out[k.lowercase()] = v[0]
            }
            return HttpBytes(code, data, out)
        } catch (e: IOException) {
            throw NetworkException(e.message ?: "network error")
        } finally {
            conn.disconnect()
        }
    }
}
