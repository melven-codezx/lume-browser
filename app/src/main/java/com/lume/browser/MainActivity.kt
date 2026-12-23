package com.lume.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.lume.browser.aviator.AviatorBridge
import com.lume.browser.aviator.EngineConfig
import com.lume.browser.aviator.MartingaleEngine
import com.lume.browser.aviator.NativeBridge
import com.lume.browser.panel.AviatorPanelView
import java.net.URLEncoder
import java.util.Locale

private const val HOME_URL = "https://www.google.com/"

/**
 * Lume — navegador leve 100% Kotlin (WebView do sistema) com:
 * - separadores (cada aba tem a sua WebView),
 * - barra de progresso do carregamento,
 * - botão "⋮" (zoom, copiar link, partilhar, recarregar...),
 * - FAB flutuante que abre o Painel Aviator (arrastável).
 */
class MainActivity : AppCompatActivity() {

    private data class BrowserTab(val id: Int, var url: String) {
        var title: String = "Google"
        var webView: WebView? = null
    }

    private val webContainer: FrameLayout by lazy { findViewById(R.id.webContainer) }
    private val progressBar: ProgressBar by lazy { findViewById(R.id.progressBar) }
    private val etAddress: EditText by lazy { findViewById(R.id.etAddress) }
    private val tvTabCount: TextView by lazy { findViewById(R.id.tvTabCount) }
    private val fabPanel: FloatingActionButton by lazy { findViewById(R.id.fabPanel) }
    private val panel: AviatorPanelView by lazy { findViewById(R.id.panel) }

    private val tabs = mutableListOf<BrowserTab>()
    private var nextId = 1
    private var currentTabId: Int = -1

    private val handler = Handler(Looper.getMainLooper())

    // Ponte com o script que corre dentro do iframe do jogo (Spribe).
    private val bridge = NativeBridge(
        onState = { detected, multipliers ->
            handler.post { onBridgeState(detected, multipliers) }
        },
        onResult = { token ->
            handler.post { onBetCommandResult(token) }
        }
    )

    private var engine = MartingaleEngine(EngineConfig(baseBet = 1.0, autoCashOut = 1.35))
    private var panelVisible = false
    private var panelPositioned = false
    private var automationRunning = false
    private var polling = false
    private var awaitingResult = false
    private var awaitingBetAck = false
    private var historySnapshot: List<Double> = emptyList()
    private var lastMultipliers: List<Double> = emptyList()
    private var lastBridgeStateAt: Long = 0L
    private var lastPlacedAt: Long = 0L

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!panelVisible && !automationRunning) {
                polling = false
                return
            }
            readHistoryAndProcess { scheduleNextPoll() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        findViewById<View>(R.id.btnNewTab).setOnClickListener {
            createTab(HOME_URL)
            etAddress.requestFocus()
        }
        findViewById<View>(R.id.btnTabs).setOnClickListener { showTabSwitcher() }
        findViewById<View>(R.id.btnMore).setOnClickListener { showMoreMenu(it) }
        fabPanel.setOnClickListener {
            if (panelVisible) hidePanel() else showPanel()
        }

        etAddress.setOnEditorActionListener { _, actionId, event ->
            val enter = actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER &&
                    event.action == KeyEvent.ACTION_DOWN)
            if (enter) {
                loadAddress(etAddress.text.toString())
                true
            } else {
                false
            }
        }
        etAddress.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) etAddress.selectAll()
        }

        panel.onCloseClicked = { hidePanel() }
        panel.onStartClicked = { startAutomation() }
        panel.onStopClicked = { stopAutomation() }
        panel.setRunningUi(false)
        panel.updateStats(engine)

        createTab(HOME_URL)
    }

    // ------------------------------------------------------------------ abas

    private fun createTab(url: String): BrowserTab {
        val tab = BrowserTab(id = nextId++, url = url)
        tab.webView = createWebView(tab)
        tabs.add(tab)
        switchTo(tab.id)
        return tab
    }

    private fun createWebView(tab: BrowserTab): WebView {
        val wv = WebView(this)
        wv.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        // Script de document-start dentro do iframe do jogo + ponte nativa.
        wv.addJavascriptInterface(bridge, "LumeBridge")
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(
                    wv,
                    AviatorBridge.DOCUMENT_START_JS,
                    setOf(
                        "https://*.spribegaming.com/*",
                        "https://aviator-next.spribegaming.com/*",
                        "https://launch.spribegaming.com/*"
                    )
                )
            }
        } catch (e: Exception) {
            // WebView sem suporte: fica o fallback via evaluateJavascript.
        }
        wv.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val started = url ?: return
                tab.url = started
                if (tab.id == currentTabId) {
                    updateAddressBar(started)
                    showProgress(true, 0)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val finishedTitle = view?.title
                if (!finishedTitle.isNullOrBlank()) tab.title = finishedTitle
                if (url != null) tab.url = url
                if (tab.id == currentTabId) {
                    showProgress(false, 100)
                    updateAddressBar(tab.url)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true && tab.id == currentTabId) {
                    showProgress(false, 0)
                    toast("Erro ao carregar a página")
                }
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (tab.id == currentTabId) {
                    showProgress(newProgress < 100, newProgress)
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) tab.title = title
            }
        }
        wv.loadUrl(tab.url)
        return wv
    }

    private fun switchTo(id: Int) {
        val tab = tabs.firstOrNull { it.id == id } ?: return
        currentTabId = id
        webContainer.removeAllViews()
        val wv = tab.webView ?: return
        (wv.parent as? ViewGroup)?.removeView(wv)
        webContainer.addView(wv)
        updateAddressBar(tab.url)
        updateTabBadge()
        showProgress(false, 0)
    }

    private fun closeTab(id: Int) {
        val tab = tabs.firstOrNull { it.id == id } ?: return
        if (tabs.size == 1) {
            tabs.remove(tab)
            destroyWebView(tab)
            currentTabId = -1
            createTab(HOME_URL)
            return
        }
        tabs.remove(tab)
        destroyWebView(tab)
        if (tab.id == currentTabId) {
            switchTo(tabs.last().id)
        } else {
            updateTabBadge()
        }
    }

    private fun destroyWebView(tab: BrowserTab) {
        val wv = tab.webView ?: return
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.stopLoading()
        wv.destroy()
        tab.webView = null
    }

    private fun showTabSwitcher() {
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#141414"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        var dialog: AlertDialog? = null

        tabs.forEach { tab ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(8), dp(10))
            }
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val titleView = TextView(this).apply {
                text = tab.title
                setTextColor(Color.WHITE)
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val urlView = TextView(this).apply {
                text = tab.url
                setTextColor(Color.parseColor("#9E9E9E"))
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            texts.addView(titleView)
            texts.addView(urlView)
            row.addView(texts)

            if (tab.id == currentTabId) {
                val currentLabel = TextView(this).apply {
                    text = "ATUAL"
                    setTextColor(Color.parseColor("#E86A1E"))
                    textSize = 11f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(dp(10), 0, dp(6), 0)
                }
                row.addView(currentLabel)
            }

            val closeView = TextView(this).apply {
                text = "✕"
                setTextColor(Color.parseColor("#CC5500"))
                textSize = 16f
                setPadding(dp(10), dp(6), dp(10), dp(6))
            }
            closeView.setOnClickListener {
                dialog?.dismiss()
                closeTab(tab.id)
            }
            row.addView(closeView)

            row.setOnClickListener {
                dialog?.dismiss()
                switchTo(tab.id)
            }
            list.addView(row)
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#141414"))
            addView(list)
        }

        dialog = AlertDialog.Builder(this)
            .setTitle("Separadores (${tabs.size})")
            .setView(scroll)
            .setPositiveButton("Nova aba") { _, _ -> createTab(HOME_URL) }
            .setNegativeButton("Fechar", null)
            .create()
        dialog?.show()
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)
            ?.setTextColor(Color.parseColor("#CC5500"))
        dialog?.getButton(AlertDialog.BUTTON_NEGATIVE)
            ?.setTextColor(Color.parseColor("#FFFFFF"))
    }

    // ------------------------------------------------------------- menu ⋮

    private fun showMoreMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        menuInflater.inflate(R.menu.menu_main, popup.menu)
        popup.setOnMenuItemClickListener { item ->
            val wv = currentWebView()
            when (item.itemId) {
                R.id.menuZoomIn -> {
                    wv?.zoomIn()
                    toast("Zoom aumentado")
                }
                R.id.menuZoomOut -> {
                    wv?.zoomOut()
                    toast("Zoom diminuído")
                }
                R.id.menuZoomReset -> {
                    wv?.settings?.textZoom = 100
                    wv?.evaluateJavascript("document.documentElement.style.zoom='1';", null)
                    toast("Zoom reposto (100%)")
                }
                R.id.menuCopyLink -> copyCurrentLink()
                R.id.menuShare -> shareCurrentLink()
                R.id.menuOpenAviator -> {
                    wv?.loadUrl("https://www.betpawa.co.mz/games/game/71560")
                    toast("A abrir o Aviator…")
                }
                R.id.menuReload -> wv?.reload()
                R.id.menuHome -> wv?.loadUrl(HOME_URL)
                R.id.menuNewTab -> createTab(HOME_URL)
                R.id.menuCloseTab -> closeTab(currentTabId)
            }
            true
        }
        popup.show()
    }

    private fun copyCurrentLink() {
        val url = currentTab()?.url ?: HOME_URL
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("link", url))
        toast("Link copiado")
    }

    private fun shareCurrentLink() {
        val url = currentTab()?.url ?: HOME_URL
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
        startActivity(Intent.createChooser(intent, "Partilhar site"))
    }

    // --------------------------------------------------------- barra de endereço

    private fun loadAddress(raw: String) {
        val input = raw.trim()
        if (input.isEmpty()) return
        val url = when {
            input.startsWith("http://") || input.startsWith("https://") -> input
            !input.contains(" ") && input.contains(".") -> "https://$input"
            else -> "https://www.google.com/search?q=" + try {
                URLEncoder.encode(input, "UTF-8")
            } catch (e: Exception) {
                input
            }
        }
        currentWebView()?.loadUrl(url)
        etAddress.clearFocus()
    }

    private fun updateAddressBar(url: String) {
        if (!etAddress.isFocused) {
            etAddress.setText(url)
        }
    }

    // ------------------------------------------------------------------ painel

    private fun showPanel() {
        panelVisible = true
        panel.visibility = View.VISIBLE
        panel.alpha = 0f
        panel.translationY = dp(24).toFloat()
        panel.animate().alpha(1f).translationY(0f).setDuration(180).start()
        positionPanel()
        startPolling()
        panel.setStatus(
            if (automationRunning) "Automação em curso…" else "Abre um Aviator e toca em INICIAR."
        )
    }

    private fun hidePanel() {
        panelVisible = false
        panel.visibility = View.GONE
        if (!automationRunning) {
            handler.removeCallbacks(pollRunnable)
            polling = false
        }
        fabPanel.requestFocus()
    }

    private fun positionPanel() {
        if (panelPositioned) return
        panel.post {
            val parent = panel.parent as? View ?: return@post
            val lp = panel.layoutParams as? FrameLayout.LayoutParams ?: return@post
            val widthSpec = View.MeasureSpec.makeMeasureSpec(dp(332), View.MeasureSpec.AT_MOST)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            panel.measure(widthSpec, heightSpec)
            val x = (parent.width - panel.measuredWidth - dp(12)).coerceAtLeast(0)
            val y = (parent.height - panel.measuredHeight - dp(86)).coerceAtLeast(0)
            lp.gravity = Gravity.TOP or Gravity.START
            lp.setMargins(x, y, 0, 0)
            panel.layoutParams = lp
            panelPositioned = true
        }
    }

    private fun startAutomation() {
        val base = parseDecimal(panel.etBetValue.text)
        val cashout = parseDecimal(panel.etCashoutValue.text)
        val factor = parseDecimal(panel.etFactorValue.text)
        val autoEnabled = panel.switchAutoCashout.isChecked
        val martingale = panel.switchMartingale.isChecked

        if (base == null || base <= 0.0) {
            panel.setStatus("Valor da aposta inválido.")
            return
        }
        if (autoEnabled && (cashout == null || cashout < 1.01)) {
            panel.setStatus("Auto Cash Out deve ser ≥ 1.01×.")
            return
        }
        if (martingale && (factor == null || factor < 1.10)) {
            panel.setStatus("Fator da Martingale deve ser ≥ 1.10×.")
            return
        }

        val config = EngineConfig(
            baseBet = base,
            autoCashOut = cashout ?: 1.35,
            autoCashOutEnabled = autoEnabled,
            martingale = martingale,
            factor = factor ?: 2.0
        )
        engine = MartingaleEngine(config)
        engine.start(config)
        automationRunning = true
        awaitingResult = false
        awaitingBetAck = false
        historySnapshot = emptyList()
        lastPlacedAt = 0L

        panel.setRunningUi(true)
        panel.updateStats(engine)
        panel.setStatus("A monitorizar o histórico…")
        startPolling()
        toast("Martingale iniciada — ${AviatorPanelView.formatMzn(base)} MZN a ${formatX(config.autoCashOut)}")
    }

    private fun stopAutomation() {
        automationRunning = false
        engine.stop()
        awaitingResult = false
        awaitingBetAck = false
        panel.setRunningUi(false)
        panel.updateStats(engine)
        panel.setStatus("Parado.")
        if (!panelVisible) {
            handler.removeCallbacks(pollRunnable)
            polling = false
        }
    }

    // ------------------------------------------------------------- automação

    private fun startPolling() {
        if (polling) return
        polling = true
        handler.post(pollRunnable)
    }

    private fun scheduleNextPoll() {
        if (panelVisible || automationRunning) {
            handler.postDelayed(pollRunnable, POLL_MS)
        } else {
            polling = false
        }
    }

    private fun readHistoryAndProcess(onDone: () -> Unit = {}) {
        val wv = currentWebView()
        if (wv == null) {
            onDone()
            return
        }
        // Se o script do iframe está a reportar estado fresco, o caminho
        // principal (BetPawa) não tem o histórico — não sobrescrever o painel.
        if (lastBridgeStateAt > 0L && System.currentTimeMillis() - lastBridgeStateAt < 4000L) {
            onDone()
            return
        }
        wv.evaluateJavascript(AviatorBridge.DETECT_JS) { detectedRaw ->
            val detected = AviatorBridge.parseDetected(detectedRaw)
            panel.setDetected(detected)
            wv.evaluateJavascript(AviatorBridge.READ_HISTORY_JS) { historyRaw ->
                val multipliers = AviatorBridge.parseMultipliers(historyRaw)
                panel.showLastMultiplier(multipliers.firstOrNull())
                if (automationRunning) {
                    processAutomation(multipliers, detected)
                }
                onDone()
            }
        }
    }

    /** Estado vindo do script dentro do iframe do jogo (a cada ~700 ms). */
    private fun onBridgeState(detected: Boolean, multipliers: List<Double>) {
        lastBridgeStateAt = System.currentTimeMillis()
        lastMultipliers = multipliers
        panel.setDetected(detected)
        panel.showLastMultiplier(multipliers.firstOrNull())
        if (automationRunning) {
            processAutomation(multipliers, detected)
        }
    }

    /** Resultado do comando de aposta executado (ou tentado) no jogo. */
    private fun onBetCommandResult(token: String) {
        awaitingBetAck = false
        if (!automationRunning) return
        if (token == "clicado") {
            awaitingResult = true
            historySnapshot = lastMultipliers
            panel.setStatus(
                "Aposta de ${AviatorPanelView.formatMzn(engine.currentStake)} MZN colocada " +
                    "(Auto Cash Out ${formatX(engine.config.autoCashOut)}). A aguardar resultado…"
            )
        } else {
            panel.setStatus(
                "Não consegui colocar a aposta ($token). Confirma o painel Automático do jogo."
            )
        }
    }

    private fun processAutomation(multipliers: List<Double>, detected: Boolean) {
        lastMultipliers = multipliers
        if (awaitingBetAck) {
            if (System.currentTimeMillis() - lastPlacedAt > 6000L) {
                // O script do iframe não respondeu: tenta clique direto na página principal.
                awaitingBetAck = false
                lastPlacedAt = System.currentTimeMillis()
                panel.setStatus("Sem resposta do jogo pelo script. A tentar clique direto…")
                val fallbackJs = AviatorBridge.placeBetJs(
                    amount = engine.currentStake,
                    cashout = engine.config.autoCashOut,
                    autoCashOutEnabled = engine.config.autoCashOutEnabled
                )
                currentWebView()?.evaluateJavascript(fallbackJs) { raw ->
                    onBetCommandResult(AviatorBridge.parseToken(raw))
                }
            }
            return
        }
        if (multipliers.isEmpty()) {
            if (!awaitingResult) {
                panel.setStatus(
                    if (detected) "Aviator detetado, mas o histórico não foi encontrado."
                    else "Abre um Aviator para a automação funcionar."
                )
            }
            return
        }

        if (!awaitingResult) {
            val now = System.currentTimeMillis()
            if (now - lastPlacedAt < 3000L) return
            historySnapshot = multipliers
            lastPlacedAt = now
            awaitingBetAck = true
            // O comando é executado pelo script dentro do iframe do jogo.
            bridge.enqueueCommand(
                AviatorBridge.buildCommandJson(
                    amount = engine.currentStake,
                    cashout = engine.config.autoCashOut,
                    auto = engine.config.autoCashOutEnabled
                )
            )
            panel.setStatus(
                "A enviar aposta de ${AviatorPanelView.formatMzn(engine.currentStake)} MZN " +
                    "para o jogo (Auto Cash Out ${formatX(engine.config.autoCashOut)})…"
            )
        } else {
            val newResult = findNewResult(multipliers, historySnapshot)
            if (newResult != null) {
                val result = engine.onRoundResult(newResult)
                awaitingResult = false
                historySnapshot = multipliers
                panel.updateStats(engine)
                if (result != null && result.won) {
                    panel.setStatus(
                        "Caiu ${formatX(result.multiplier)} — WIN de " +
                            "${AviatorPanelView.formatMzn(result.payout)} MZN. Próxima aposta: " +
                            "${AviatorPanelView.formatMzn(result.nextStake)} MZN."
                    )
                } else if (result != null) {
                    panel.setStatus(
                        "Caiu ${formatX(result.multiplier)}, abaixo de " +
                            "${formatX(engine.config.autoCashOut)} — derrota. Próxima aposta: " +
                            "${AviatorPanelView.formatMzn(result.nextStake)} MZN."
                    )
                }
            } else {
                panel.setStatus(
                    "Aposta ativa… cash out automático a ${formatX(engine.config.autoCashOut)}."
                )
            }
        }
    }

    /**
     * Deteta a ficha da ronda que acabou de terminar: ou o primeiro chip
     * mudou, ou houve um "prepend" (o antigo primeiro passou a segundo).
     */
    private fun findNewResult(current: List<Double>, snapshot: List<Double>): Double? {
        if (current.isEmpty() || snapshot.isEmpty()) return null
        if (current.first() != snapshot.first()) return current.first()
        if (current.size > 1 && current[1] == snapshot.first()) return current.first()
        return null
    }

    // ------------------------------------------------------------------ ajuda

    private fun currentTab(): BrowserTab? = tabs.firstOrNull { it.id == currentTabId }

    private fun currentWebView(): WebView? = currentTab()?.webView

    private fun showProgress(visible: Boolean, progress: Int) {
        progressBar.progress = progress
        progressBar.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun updateTabBadge() {
        tvTabCount.text = tabs.size.toString()
    }

    private fun parseDecimal(text: CharSequence?): Double? =
        text?.toString()?.trim()?.replace(",", ".")?.toDoubleOrNull()

    private fun formatX(value: Double): String =
        String.format(Locale.US, "%.2fx", value)

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (panelVisible) {
            hidePanel()
            return
        }
        val wv = currentWebView()
        if (wv?.canGoBack() == true) {
            wv.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        tabs.forEach { tab ->
            val wv = tab.webView
            wv?.stopLoading()
            wv?.destroy()
            tab.webView = null
        }
        tabs.clear()
        super.onDestroy()
    }

    companion object {
        private const val POLL_MS = 1500L
    }
}
