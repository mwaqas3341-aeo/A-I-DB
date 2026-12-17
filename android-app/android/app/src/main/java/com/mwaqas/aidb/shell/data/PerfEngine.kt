package com.mwaqas.aidb.shell.data

import android.annotation.SuppressLint
import android.app.Activity
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONTokener
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Keeps the portal's headless bill/certificate page (bill-render.html) open in a hidden WebView so the
 * Performance Certificate screen can run the web portal's own certificate rules (js/performance.js):
 * the screen is drawn natively, every calculation and the final PDF come from the web code.
 */
class PerfEngine(private val activity: Activity) {

    private val page = "https://mwaqas3341-aeo.github.io/A-I-DB/bill-render.html"
    private var web: WebView? = null
    private val ready = CompletableDeferred<Unit>()

    @Volatile
    private var pending: CompletableDeferred<BillRenderer.Result>? = null

    /** Call on the main thread. */
    @SuppressLint("SetJavaScriptEnabled")
    fun start() {
        if (web != null) return
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        val w = WebView(activity)
        web = w
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.visibility = View.INVISIBLE
        w.addJavascriptInterface(object {
            @JavascriptInterface
            fun onResult(name: String, b64: String) {
                try {
                    pending?.complete(BillRenderer.Result(name, Base64.decode(b64, Base64.DEFAULT)))
                } catch (e: Exception) {
                    pending?.completeExceptionally(e)
                }
            }

            @JavascriptInterface
            fun onError(msg: String) {
                pending?.completeExceptionally(Exception(msg))
            }
        }, "NativeBill")
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (!ready.isCompleted) ready.complete(Unit)
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request != null && request.isForMainFrame && !ready.isCompleted) {
                    ready.completeExceptionally(Exception("Could not open the certificate page. Check the internet connection."))
                }
            }
        }
        root.addView(w, FrameLayout.LayoutParams(1080, 1920))
        w.loadUrl(page)
    }

    /** Runs a JavaScript expression that returns a string and gives that string back. */
    suspend fun call(js: String): String {
        withTimeout(60000L) { ready.await() }
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<String> { cont ->
                val w = web
                if (w == null) {
                    cont.resumeWithException(Exception("The certificate page was closed."))
                } else {
                    w.evaluateJavascript(js) { r ->
                        val text: String = if (r == null || r == "null") "" else (JSONTokener(r).nextValue() as? String ?: r)
                        if (cont.isActive) cont.resume(text)
                    }
                }
            }
        }
    }

    /** Makes the certificate PDF for the months currently chosen on the page. */
    suspend fun build(): BillRenderer.Result = generate("perfNative.build()")

    /** Runs JavaScript on the page that ends by handing a finished PDF back (NativeBill.onResult) and returns it. */
    suspend fun generate(js: String): BillRenderer.Result {
        withTimeout(60000L) { ready.await() }
        val d = CompletableDeferred<BillRenderer.Result>()
        pending = d
        withContext(Dispatchers.Main) { web?.evaluateJavascript(js, null) }
        return withTimeout(120000L) { d.await() }
    }

    /** Call on the main thread when the screen goes away. */
    fun stop() {
        val w = web ?: return
        web = null
        try {
            (w.parent as? ViewGroup)?.removeView(w)
            w.stopLoading()
            w.destroy()
        } catch (e: Exception) {
            // already gone
        }
    }
}
