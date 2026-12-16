package com.mwaqas.aidb.shell.data

import android.annotation.SuppressLint
import android.app.Activity
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Makes the Inspection Allowance bill PDF by running the web portal's own bill code (the page
 * bill-render.html on the portal's site) in a hidden WebView. The result is the same 3-page PDF
 * that the web "Download" button produces.
 */
object BillRenderer {

    private const val PAGE = "https://mwaqas3341-aeo.github.io/A-I-DB/bill-render.html"

    class Result(val filename: String, val bytes: ByteArray)

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun render(activity: Activity, profileJson: String, claimsJson: String): Result =
        withContext(Dispatchers.Main) {
            withTimeout(120000L) {
                suspendCancellableCoroutine<Result> { cont ->
                    val root = activity.findViewById<ViewGroup>(android.R.id.content)
                    val web = WebView(activity)
                    var finished = false

                    fun finish(r: Result?, err: Exception?) {
                        if (finished) return
                        finished = true
                        try {
                            root.removeView(web)
                            web.stopLoading()
                            web.destroy()
                        } catch (e: Exception) {
                            // already gone
                        }
                        if (r != null) {
                            if (cont.isActive) cont.resume(r)
                        } else if (cont.isActive) {
                            cont.resumeWithException(err ?: Exception("Bill could not be made"))
                        }
                    }

                    class Bridge {
                        @JavascriptInterface
                        fun onResult(name: String, b64: String) {
                            web.post {
                                try {
                                    finish(Result(name, Base64.decode(b64, Base64.DEFAULT)), null)
                                } catch (e: Exception) {
                                    finish(null, e)
                                }
                            }
                        }

                        @JavascriptInterface
                        fun onError(msg: String) {
                            web.post { finish(null, Exception(msg)) }
                        }
                    }

                    web.settings.javaScriptEnabled = true
                    web.settings.domStorageEnabled = true
                    web.visibility = View.INVISIBLE
                    web.addJavascriptInterface(Bridge(), "NativeBill")
                    web.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            val js = "if (window.renderBill) { renderBill(" + JSONObject.quote(profileJson) + "," + JSONObject.quote(claimsJson) + "); } " +
                                "else { NativeBill.onError('The bill page did not load. Check the internet connection.'); }"
                            view?.evaluateJavascript(js, null)
                        }

                        override fun onReceivedError(view: WebView?, request: android.webkit.WebResourceRequest?, error: android.webkit.WebResourceError?) {
                            if (request != null && request.isForMainFrame) {
                                finish(null, Exception("Could not open the bill page. Check the internet connection."))
                            }
                        }
                    }
                    root.addView(web, FrameLayout.LayoutParams(1080, 1920))
                    cont.invokeOnCancellation { web.post { finish(null, null) } }
                    web.loadUrl(PAGE)
                }
            }
        }
}
