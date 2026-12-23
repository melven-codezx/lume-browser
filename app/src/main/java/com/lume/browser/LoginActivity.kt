package com.lume.browser

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.lume.browser.aviator.AviatorBridge
import com.lume.browser.aviator.BetPawaClient

/**
 * Ecrã de login — minimalista (quase sem texto): cabeçalho LUME e a página
 * oficial de login da BetPawa dentro da WebView. Quando a sessão é detetada
 * (cookie + indicadores de conta logada), guarda o fingerprint do dispositivo
 * e avança para o Aviator.
 */
class LoginActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var polling = false
    private var finishedLogin = false

    private val loginPollRunnable = object : Runnable {
        override fun run() {
            if (finishedLogin) {
                polling = false
                return
            }
            val wv = findViewById<WebView>(R.id.loginWebView) ?: return
            if (BetPawaClient.hasSessionCookie()) {
                wv.evaluateJavascript(AviatorBridge.LOGGED_IN_JS) { raw ->
                    if (AviatorBridge.parseToken(raw) == "1" && !finishedLogin) {
                        finishedLogin = true
                        polling = false
                        captureFingerprintAndContinue(wv)
                        return@evaluateJavascript
                    }
                    scheduleNextPoll()
                }
            } else {
                scheduleNextPoll()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        val webView = findViewById<WebView>(R.id.loginWebView)
        val progress = findViewById<ProgressBar>(R.id.loginProgress)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                progress.visibility = android.view.View.VISIBLE
                progress.progress = 0
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progress.visibility = android.view.View.GONE
                startPolling()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    progress.visibility = android.view.View.GONE
                    Toast.makeText(this@LoginActivity, "Sem ligação. Verifica a internet.", Toast.LENGTH_LONG).show()
                }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress < 100) android.view.View.VISIBLE else android.view.View.GONE
            }
        }
        webView.loadUrl(BetPawaClient.LOGIN_URL)
    }

    private fun startPolling() {
        if (polling || finishedLogin) return
        polling = true
        handler.post(loginPollRunnable)
    }

    private fun scheduleNextPoll() {
        if (!finishedLogin) handler.postDelayed(loginPollRunnable, 1200)
    }

    private fun captureFingerprintAndContinue(webView: WebView) {
        // Guarda o fingerprint que a WebView usa (localStorage) p/ os headers nativos.
        webView.evaluateJavascript(AviatorBridge.FINGERPRINT_JS) { raw ->
            val fingerprint = AviatorBridge.parseToken(raw)
            if (fingerprint.isNotBlank()) BetPawaClient.saveWebViewFingerprint(this, fingerprint)
            continueToAviator()
        }
        handler.postDelayed({ if (!isFinishing) continueToAviator() }, 2500)
    }

    private fun continueToAviator() {
        if (isFinishing) return
        handler.removeCallbacks(loginPollRunnable)
        startActivity(Intent(this, AviatorActivity::class.java))
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val webView = findViewById<WebView>(R.id.loginWebView)
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try {
            findViewById<WebView>(R.id.loginWebView)?.destroy()
        } catch (e: Exception) {
            // janela/atividade já em destruição: ignora
        }
        super.onDestroy()
    }
}
