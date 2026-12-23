package com.lume.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.SwitchCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.button.MaterialButton
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.lume.browser.aviator.AviatorBridge
import com.lume.browser.aviator.BetPawaClient
import com.lume.browser.aviator.EngineConfig
import com.lume.browser.aviator.MartingaleEngine
import com.lume.browser.aviator.NativeBridge
import com.lume.browser.panel.AviatorPanelView
import java.util.Locale
import kotlin.math.abs

/**
 * Ecrã do jogo Aviator (v2.0):
 * - Jogo aberto TOP-LEVEL via launch-url BetPawa (fallback: página do site).
 * - Quadro com multiplicador em tempo real + últimas fichas do histórico.
 * - Painel de apostas nativo vertical (Aposta / Automático, presets, Levantar Auto).
 * - Botão de histórico (canto superior direito): fichas do jogo + extrato real
 *   do utilizador via /statement/search.
 * - FAB Lume: painel flutuante com Auto Cash Out + Martingale infinito (Iniciar/Parar).
 */
class AviatorActivity : AppCompatActivity() {

    private val gameWebView: WebView by lazy { findViewById(R.id.gameWebView) }
    private val gameProgress: ProgressBar by lazy { findViewById(R.id.gameProgress) }
    private val tvBalance: TextView by lazy { findViewById(R.id.tvBalance) }
    private val tvMultiplierBoard: TextView by lazy { findViewById(R.id.tvMultiplierBoard) }
    private val tvBoardStatus: TextView by lazy { findViewById(R.id.tvBoardStatus) }
    private val tvBoardDetection: TextView by lazy { findViewById(R.id.tvBoardDetection) }
    private val chipsRow: LinearLayout by lazy { findViewById(R.id.chipsRow) }
    private val boardCard: View by lazy { findViewById(R.id.boardCard) }
    private val betPanelCard: View by lazy { findViewById(R.id.betPanelCard) }
    private val tabManual: TextView by lazy { findViewById(R.id.tabManual) }
    private val tabAuto: TextView by lazy { findViewById(R.id.tabAuto) }
    private val autoRow: View by lazy { findViewById(R.id.autoRow) }
    private val etAmount: EditText by lazy { findViewById(R.id.etAmount) }
    private val etManualCashout: EditText by lazy { findViewById(R.id.etManualCashout) }
    private val switchAutoBet: SwitchCompat by lazy { findViewById(R.id.switchAutoBet) }
    private val switchLevantar: SwitchCompat by lazy { findViewById(R.id.switchLevantar) }
    private val btnManualBet: MaterialButton by lazy { findViewById(R.id.btnManualBet) }
    private val fabPanel: FloatingActionButton by lazy { findViewById(R.id.fabPanel) }
    private val panel: AviatorPanelView by lazy { findViewById(R.id.panel) }

    private val handler = Handler(Looper.getMainLooper())

    private val bridge = NativeBridge(
        onState = { detected, multipliers, current, phase, balance, betButton, myBets ->
            handler.post { onAnyState(multipliers, current, phase, balance, betButton, myBets) }
        },
        onResult = { token ->
            handler.post { onCommandResult(token) }
        }
    )

    private var engine = MartingaleEngine(EngineConfig(baseBet = 1.0, autoCashOut = 1.35))
    private var automationRunning = false
    private var panelVisible = false
    private var panelPositioned = false
    private var polling = false
    private var activityDestroyed = false
    private var fullscreen = false

    private var awaitingBetAck = false
    private var pendingKind = "martingale"
    private var pendingAction = "bet"
    private var pendingAmount = 0.0
    private var pendingCashout = 0.0
    private var pendingAuto = false
    private var lastPlacedAt = 0L

    private var awaitingResult = false
    private var historySnapshot: List<Double> = emptyList()
    private var manualAwaitingResult = false
    private var manualSnapshot: List<Double> = emptyList()
    private var autoRepeat = false

    private var lastMultipliers: List<Double> = emptyList()
    private var lastRenderedChips: List<Double>? = null
    private var lastBetButton = ""
    private var lastMyBets = ""
    private var lastCurrentValue: Double? = null
    private var lastCurrentAt = 0L
    private var manualTabAuto = false
    private var detectedGame = false

    private val pollRunnable: Runnable = object : Runnable {
        override fun run() {
            if (activityDestroyed) {
                polling = false
                return
            }
            gameWebView.evaluateJavascript(AviatorBridge.READ_ALL_JS) { raw ->
                val state = AviatorBridge.parseAll(raw)
                onAnyState(
                    state.history, state.multiplier, state.phase,
                    state.balance, state.betButton, state.myBets
                )
                if (!activityDestroyed) handler.postDelayed(pollRunnable, 1200)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_aviator)

        findViewById<View>(R.id.btnHistory).setOnClickListener { showHistory() }
        findViewById<View>(R.id.btnMoreAviator).setOnClickListener { showMoreMenu(it) }
        fabPanel.setOnClickListener { if (panelVisible) hidePanel() else showPanel() }

        panel.onCloseClicked = { hidePanel() }
        panel.onStartClicked = { startAutomation() }
        panel.onStopClicked = { stopAutomation() }
        panel.setRunningUi(false)
        panel.updateStats(engine)

        initManualPanel()
        setupWebView()
        loadGame()
        startPolling()
    }

    // --------------------------------------------------------------- WebView

    private fun setupWebView() {
        gameWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        gameWebView.addJavascriptInterface(bridge, "LumeBridge")
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(
                    gameWebView,
                    AviatorBridge.DOCUMENT_START_JS,
                    setOf(
                        "https://*.spribegaming.com/*",
                        "https://aviator-next.spribegaming.com/*",
                        "https://launch.spribegaming.com/*"
                    )
                )
            }
        } catch (e: Exception) {
            // sem suporte: caminho principal é o jogo top-level (evaluateJavascript)
        }
        gameWebView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                gameProgress.visibility = View.VISIBLE
                gameProgress.progress = 0
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                gameProgress.visibility = View.GONE
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    gameProgress.visibility = View.GONE
                    tvBoardStatus.text = "ERRO DE LIGAÇÃO AO JOGO"
                    toast("Erro ao carregar o jogo")
                }
            }
        }
        gameWebView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                gameProgress.progress = newProgress
                gameProgress.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
            }
        }
    }

    private fun loadGame() {
        tvBoardStatus.text = "A CARREGAR O AVIATOR…"
        tvBoardDetection.text = "A ligar…"
        val ua = gameWebView.settings.userAgentString
        BetPawaClient.fetchAviatorLaunchUrl(this, ua) { launchUrl ->
            handler.post {
                if (activityDestroyed) return@post
                if (!launchUrl.isNullOrBlank()) {
                    gameWebView.loadUrl(launchUrl)
                    tvBoardStatus.text = "A LIGAR AO JOGO…"
                } else {
                    gameWebView.loadUrl(BetPawaClient.AVIATOR_GAME_PAGE_URL)
                    tvBoardStatus.text = "A ABRIR PELO SITE BETPAWA…"
                }
            }
        }
    }

    // ----------------------------------------------------------- painel manual

    private fun initManualPanel() {
        tabManual.setOnClickListener { setManualTab(false) }
        tabAuto.setOnClickListener { setManualTab(true) }

        findViewById<View>(R.id.btnAmountMinus).setOnClickListener { adjustAmount(-0.5) }
        findViewById<View>(R.id.btnAmountPlus).setOnClickListener { adjustAmount(0.5) }

        val presets = listOf(
            findViewById<TextView>(R.id.preset1) to 1.0,
            findViewById<TextView>(R.id.preset2) to 2.0,
            findViewById<TextView>(R.id.preset4) to 4.0,
            findViewById<TextView>(R.id.preset8) to 8.0
        )
        presets.forEach { (view, value) ->
            view.setOnClickListener {
                etAmount.setText(formatAmount(value))
                etAmount.setSelection(etAmount.text?.length ?: 0)
            }
        }

        etAmount.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { updateManualBetLabel() }
        })

        switchLevantar.setOnCheckedChangeListener { _, checked ->
            etManualCashout.isEnabled = checked
            etManualCashout.alpha = if (checked) 1f else 0.4f
        }
        switchAutoBet.setOnCheckedChangeListener { _, checked ->
            if (!checked) autoRepeat = false
        }

        btnManualBet.setOnClickListener { onManualBetClicked() }
        setManualTab(false)
        updateManualBetLabel()
    }

    private fun setManualTab(auto: Boolean) {
        manualTabAuto = auto
        tabManual.setBackgroundResource(if (!auto) R.drawable.bg_badge_orange else android.R.color.transparent)
        tabManual.setTextColor(if (!auto) Color.WHITE else Color.parseColor("#9E9E9E"))
        tabAuto.setBackgroundResource(if (auto) R.drawable.bg_badge_orange else android.R.color.transparent)
        tabAuto.setTextColor(if (auto) Color.WHITE else Color.parseColor("#9E9E9E"))
        autoRow.visibility = if (auto) View.VISIBLE else View.GONE
        updateManualBetLabel()
    }

    private fun adjustAmount(delta: Double) {
        val current = parseDecimal(etAmount.text) ?: 1.0
        val next = (current + delta).coerceAtLeast(0.5)
        etAmount.setText(formatAmount(next))
        etAmount.setSelection(etAmount.text?.length ?: 0)
    }

    private fun updateManualBetLabel() {
        if (lastBetButton.contains("Levantar")) {
            btnManualBet.text = "LEVANTAR"
        } else {
            val amount = parseDecimal(etAmount.text) ?: 1.0
            btnManualBet.text = "APOSTA • ${AviatorPanelView.formatMzn(amount)} MZN"
        }
    }

    private fun onManualBetClicked() {
        if (automationRunning) {
            panel.setStatus("Martingale ativa (FAB). Toca PARAR para apostar manualmente.")
            if (!panelVisible) showPanel()
            return
        }
        if (lastBetButton.contains("Levantar")) {
            autoRepeat = false
            enqueueBetCommand("manual", "cashout", 0.0, 0.0, false)
            tvBoardStatus.text = "A LEVANTAR…"
            return
        }
        placeManualBet()
    }

    private fun placeManualBet() {
        val amount = parseDecimal(etAmount.text)
        if (amount == null || amount <= 0.0) {
            tvBoardStatus.text = "VALOR INVÁLIDO"
            return
        }
        val useAuto = manualTabAuto && switchLevantar.isChecked
        val cashout = if (useAuto) parseDecimal(etManualCashout.text) ?: 1.35 else 0.0
        if (useAuto && cashout < 1.01) {
            tvBoardStatus.text = "CASH OUT DEVE SER ≥ 1.01×"
            return
        }
        autoRepeat = manualTabAuto && switchAutoBet.isChecked
        manualSnapshot = lastMultipliers
        enqueueBetCommand("manual", "bet", amount, cashout, useAuto)
        tvBoardStatus.text = "A COLOCAR APOSTA…"
    }

    private fun processManualResult(multipliers: List<Double>) {
        if (multipliers.isEmpty()) return
        val result = findNewResult(multipliers, manualSnapshot) ?: return
        manualAwaitingResult = false
        manualSnapshot = multipliers
        tvBoardStatus.text = "CAIU ${formatX(result).uppercase(Locale.US)}"
        if (autoRepeat) {
            handler.postDelayed({
                if (!activityDestroyed && autoRepeat && !automationRunning) placeManualBet()
            }, 1200)
        }
    }

    // --------------------------------------------------------------- comandos

    private fun enqueueBetCommand(kind: String, action: String, amount: Double, cashout: Double, auto: Boolean) {
        pendingKind = kind
        pendingAction = action
        pendingAmount = amount
        pendingCashout = cashout
        pendingAuto = auto
        awaitingBetAck = true
        lastPlacedAt = System.currentTimeMillis()
        bridge.enqueueCommand(AviatorBridge.buildCommandJson(amount, cashout, auto, action))
    }

    private fun checkCommandTimeout() {
        if (!awaitingBetAck) return
        if (System.currentTimeMillis() - lastPlacedAt <= 6000L) return
        awaitingBetAck = false
        lastPlacedAt = System.currentTimeMillis()
        val js = if (pendingAction == "cashout") {
            AviatorBridge.CASHOUT_JS
        } else {
            AviatorBridge.placeBetJs(pendingAmount, pendingCashout, pendingAuto)
        }
        gameWebView.evaluateJavascript(js) { raw ->
            onCommandResult(AviatorBridge.parseToken(raw))
        }
    }

    private fun onCommandResult(token: String) {
        awaitingBetAck = false
        if (pendingKind == "martingale" && !automationRunning) return
        if (token == "clicado") {
            when (pendingKind) {
                "martingale" -> {
                    awaitingResult = true
                    historySnapshot = lastMultipliers
                    panel.setStatus(
                        "Aposta de ${AviatorPanelView.formatMzn(engine.currentStake)} MZN colocada " +
                            "(Auto Cash Out ${formatX(engine.config.autoCashOut)}). A aguardar resultado…"
                    )
                }
                "manual" -> {
                    if (pendingAction == "bet") {
                        manualAwaitingResult = true
                        manualSnapshot = lastMultipliers
                        tvBoardStatus.text = "APOSTA COLOCADA • A AGUARDAR VOO"
                    } else {
                        tvBoardStatus.text = "LEVANTAMENTO ENVIADO"
                    }
                }
            }
        } else {
            val message = "Não consegui executar ($token)."
            if (pendingKind == "martingale") panel.setStatus(message) else tvBoardStatus.text = message.uppercase(Locale.US)
        }
    }

    // ------------------------------------------------------------- estado/UI

    private fun onAnyState(
        multipliers: List<Double>,
        current: String,
        phase: String,
        balance: String,
        betButton: String,
        myBets: String
    ) {
        if (activityDestroyed) return
        checkCommandTimeout()

        if (multipliers.isNotEmpty()) {
            lastMultipliers = multipliers
            detectedGame = true
            renderChips(multipliers)
        }
        if (current.isNotBlank()) {
            detectedGame = true
            val value = current.removeSuffix("x").toDoubleOrNull()
            tvMultiplierBoard.text = current
            tvMultiplierBoard.setTextColor(
                if (value != null && value >= 2.0) Color.parseColor("#E86A1E") else Color.WHITE
            )
            if (value != null && value != lastCurrentValue) {
                lastCurrentValue = value
                lastCurrentAt = System.currentTimeMillis()
            }
        }
        if (balance.isNotBlank()) tvBalance.text = balance
        if (betButton.isNotBlank()) {
            lastBetButton = betButton
            updateManualBetLabel()
        }
        if (myBets.isNotBlank()) lastMyBets = myBets

        tvBoardDetection.text = if (detectedGame) "● Ligado ao jogo" else "A ligar…"
        tvBoardStatus.text = when {
            phase == "espera" -> "A AGUARDAR A PRÓXIMA RONDA"
            betButton.contains("Levantar") -> "A VOAR • APOSTA ATIVA"
            current.isNotBlank() && System.currentTimeMillis() - lastCurrentAt < 2500L -> "A VOAR"
            multipliers.isNotEmpty() -> "ÚLTIMO MULTIPLICADOR"
            else -> "A LIGAR AO JOGO…"
        }

        if (automationRunning) {
            processMartingale(multipliers)
        } else if (manualAwaitingResult) {
            processManualResult(multipliers)
        }
    }

    private fun renderChips(multipliers: List<Double>) {
        if (multipliers == lastRenderedChips) return
        lastRenderedChips = multipliers
        chipsRow.removeAllViews()
        multipliers.take(14).forEach { value ->
            val chip = TextView(this).apply {
                text = formatX(value)
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                setBackgroundResource(
                    when {
                        value >= 10.0 -> R.drawable.bg_chip_high
                        value >= 2.0 -> R.drawable.bg_chip_mid
                        else -> R.drawable.bg_chip_low
                    }
                )
                setTextColor(
                    if (value >= 2.0 && value < 10.0) Color.parseColor("#E86A1E") else Color.WHITE
                )
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.marginEnd = dp(6)
            chip.layoutParams = lp
            chipsRow.addView(chip)
        }
    }

    // ------------------------------------------------------- Martingale (FAB)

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
        manualAwaitingResult = false
        autoRepeat = false

        panel.setRunningUi(true)
        panel.updateStats(engine)
        panel.setStatus("A monitorizar o histórico…")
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
    }

    private fun processMartingale(multipliers: List<Double>) {
        if (awaitingBetAck) return
        if (multipliers.isEmpty()) {
            if (!awaitingResult) {
                panel.setStatus(
                    if (detectedGame) "Ligado, mas o histórico ainda não apareceu."
                    else "A ligar ao jogo…"
                )
            }
            return
        }
        if (!awaitingResult) {
            val now = System.currentTimeMillis()
            if (now - lastPlacedAt < 3000L) return
            historySnapshot = multipliers
            enqueueBetCommand(
                "martingale", "bet",
                engine.currentStake, engine.config.autoCashOut, engine.config.autoCashOutEnabled
            )
            panel.setStatus(
                "A enviar aposta de ${AviatorPanelView.formatMzn(engine.currentStake)} MZN " +
                    "(Auto Cash Out ${formatX(engine.config.autoCashOut)})…"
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
                panel.setStatus("Aposta ativa… cash out automático a ${formatX(engine.config.autoCashOut)}.")
            }
        }
    }

    private fun findNewResult(current: List<Double>, snapshot: List<Double>): Double? {
        if (current.isEmpty() || snapshot.isEmpty()) return null
        if (current.first() != snapshot.first()) return current.first()
        if (current.size > 1 && current[1] == snapshot.first()) return current.first()
        return null
    }

    // ------------------------------------------------------------------ FAB

    private fun showPanel() {
        panelVisible = true
        panel.visibility = View.VISIBLE
        panel.alpha = 0f
        panel.translationY = dp(24).toFloat()
        panel.animate().alpha(1f).translationY(0f).setDuration(180).start()
        positionPanel()
        panel.setStatus(
            if (automationRunning) "Automação em curso…" else "Configura e toca em INICIAR."
        )
    }

    private fun hidePanel() {
        panelVisible = false
        panel.visibility = View.GONE
        fabPanel.requestFocus()
    }

    private fun positionPanel() {
        if (panelPositioned) return
        panel.post {
            val parent = panel.parent as? View ?: return@post
            val lp = panel.layoutParams as? android.widget.FrameLayout.LayoutParams ?: return@post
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

    // ------------------------------------------------------------- histórico

    private fun showHistory() {
        val view = layoutInflater.inflate(R.layout.sheet_history, null)
        val dialog = AlertDialog.Builder(this).setView(view).create()
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        val gameList = view.findViewById<LinearLayout>(R.id.historyGameList)
        val tvMyBets = view.findViewById<TextView>(R.id.tvMyBetsHistory)
        val tvStatus = view.findViewById<TextView>(R.id.tvHistoryStatus)
        val sheetWebView = view.findViewById<WebView>(R.id.sheetWebView)

        gameList.removeAllViews()
        if (lastMultipliers.isEmpty()) {
            gameList.addView(historyLine("A receber dados do jogo…", Color.parseColor("#9E9E9E")))
        } else {
            lastMultipliers.take(15).forEachIndexed { index, value ->
                val color = if (value >= 2.0) Color.parseColor("#E86A1E") else Color.WHITE
                gameList.addView(historyLine("${index + 1}.  ${formatX(value)}", color))
            }
        }
        tvMyBets.text = if (lastMyBets.isBlank()) "A ler do jogo…" else lastMyBets

        fun loadStatements() {
            tvStatus.text = "A carregar o seu extrato…"
            BetPawaClient.fetchStatements(this, gameWebView.settings.userAgentString) { txs, error ->
                handler.post {
                    if (!dialog.isShowing) return@post
                    if (txs == null) {
                        tvStatus.text = "Erro no extrato (${error ?: "rede"}). Toca ATUALIZAR."
                        if (lastMyBets.isNotBlank()) tvMyBets.text = lastMyBets
                        return@post
                    }
                    val relevant = txs.filter {
                        it.gameName.equals("aviator", ignoreCase = true) || it.relatedType.startsWith("SPRIBE")
                    }
                    val list = if (relevant.isNotEmpty()) relevant else txs
                    tvMyBets.text = if (list.isEmpty()) {
                        "Sem movimentos recentes."
                    } else {
                        list.take(25).joinToString("\n") { tx ->
                            val kind = when {
                                tx.relatedType.contains("WIN", ignoreCase = true) -> "WIN"
                                tx.change < 0.0 -> "APOSTA"
                                else -> tx.relatedType.ifBlank { "MOVIMENTO" }
                            }
                            val sign = if (tx.change >= 0.0) "+" else "−"
                            "${shortTime(tx.created)}  ${kind}  ${sign}${AviatorPanelView.formatMzn(abs(tx.change))} MZN" +
                                "  (saldo ${AviatorPanelView.formatMzn(tx.balance)})"
                        }
                    }
                    tvStatus.text = "Extrato atualizado • ${list.size} movimentos"
                }
            }
        }

        view.findViewById<View>(R.id.btnCloseHistory).setOnClickListener { dialog.dismiss() }
        view.findViewById<View>(R.id.btnRefreshHistory).setOnClickListener { loadStatements() }
        view.findViewById<View>(R.id.btnOpenStatementsWeb).setOnClickListener {
            sheetWebView.settings.javaScriptEnabled = true
            sheetWebView.settings.domStorageEnabled = true
            sheetWebView.visibility = View.VISIBLE
            sheetWebView.loadUrl(BetPawaClient.STATEMENTS_URL)
            tvStatus.text = "Extrato no site ↓"
        }

        loadStatements()
    }

    private fun historyLine(text: String, color: Int): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(color)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(4))
        }
    }

    private fun shortTime(created: String): String {
        return try {
            if (created.length >= 16) {
                "${created.substring(8, 10)}/${created.substring(5, 7)} ${created.substring(11, 16)}"
            } else {
                created
            }
        } catch (e: Exception) {
            created
        }
    }

    // ------------------------------------------------------------------ menu

    private fun showMoreMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        menuInflater.inflate(R.menu.menu_aviator, popup.menu)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.menuGameReload -> {
                    loadGame()
                    toast("A recarregar o jogo…")
                }
                R.id.menuGameZoomIn -> {
                    gameWebView.zoomIn()
                    toast("Zoom aumentado")
                }
                R.id.menuGameZoomOut -> {
                    gameWebView.zoomOut()
                    toast("Zoom diminuído")
                }
                R.id.menuGameCopy -> copyCurrentLink()
                R.id.menuGameFullscreen -> {
                    fullscreen = !fullscreen
                    boardCard.visibility = if (fullscreen) View.GONE else View.VISIBLE
                    betPanelCard.visibility = if (fullscreen) View.GONE else View.VISIBLE
                    toast(if (fullscreen) "Ecrã completo ligado" else "Painéis visíveis")
                }
                R.id.menuGameStatements -> showHistory()
                R.id.menuGameLogout -> confirmLogout()
            }
            true
        }
        popup.show()
    }

    private fun copyCurrentLink() {
        val url = gameWebView.url ?: BetPawaClient.AVIATOR_GAME_PAGE_URL
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("link", url))
        toast("Link copiado")
    }

    private fun confirmLogout() {
        val dialog = AlertDialog.Builder(this)
            .setTitle("Terminar sessão")
            .setMessage("Sai da conta BetPawa neste aparelho?")
            .setPositiveButton("Sair") { _, _ ->
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                startActivity(
                    Intent(this, LoginActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                )
                finish()
            }
            .setNegativeButton("Cancelar", null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.parseColor("#CC5500"))
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Color.WHITE)
    }

    // ------------------------------------------------------------------ ajuda

    private fun startPolling() {
        if (polling) return
        polling = true
        handler.post(pollRunnable)
    }

    private fun parseDecimal(text: CharSequence?): Double? =
        text?.toString()?.trim()?.replace(",", ".")?.toDoubleOrNull()

    private fun formatAmount(value: Double): String =
        String.format(Locale.US, "%.2f", value)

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
        if (gameWebView.canGoBack()) {
            gameWebView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        activityDestroyed = true
        handler.removeCallbacksAndMessages(null)
        try {
            gameWebView.destroy()
        } catch (e: Exception) {
            // WebView já destruída/ausente: ignora
        }
        super.onDestroy()
    }
}
