package com.lume.browser.aviator

import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicReference

/**
 * Ponte JS exposta à WebView como `window.LumeBridge` (usada pelo script que
 * corre dentro do iframe Spribe no modo fallback):
 * - [postState]: recebe {"detected","history","mult","phase","balance",
 *   "betButton","myBets"} (campos de texto codificados com encodeURIComponent)
 * - [getCommand]/[enqueueCommand]: fila de comandos de aposta (bet/cashout)
 * - [reportResult]: resultado da execução no jogo
 *
 * Os callbacks chegam numa thread em background — registar com post p/ UI.
 */
class NativeBridge(
    private val onState: (
        detected: Boolean,
        multipliers: List<Double>,
        currentMultiplier: String,
        phase: String,
        balance: String,
        betButton: String,
        myBets: String
    ) -> Unit,
    private val onResult: (token: String) -> Unit
) {
    private val pending = AtomicReference("")

    fun enqueueCommand(json: String) {
        pending.set(json)
    }

    @JavascriptInterface
    fun postState(payload: String) {
        try {
            val obj = JSONObject(payload)
            val detected = obj.optBoolean("detected", false)
            val multipliers = AviatorBridge.parseMultipliers(
                AviatorBridge.decodeField(obj.optString("history", ""))
            )
            onState(
                detected,
                multipliers,
                AviatorBridge.decodeField(obj.optString("mult", "")),
                obj.optString("phase", ""),
                AviatorBridge.decodeField(obj.optString("balance", "")),
                AviatorBridge.decodeField(obj.optString("betButton", "")),
                AviatorBridge.decodeField(obj.optString("myBets", ""))
            )
        } catch (e: Exception) {
            // payload inválido: ignora silenciosamente
        }
    }

    @JavascriptInterface
    fun getCommand(): String = pending.getAndSet("")

    @JavascriptInterface
    fun reportResult(token: String) {
        onResult(token)
    }
}
