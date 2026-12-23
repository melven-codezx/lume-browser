package com.lume.browser.aviator

import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicReference

/**
 * Ponte JS exposta à WebView como `window.LumeBridge`.
 *
 * - O script de document-start (dentro do iframe do jogo) chama
 *   [postState] a cada ~700 ms com {"detected":bool,"history":"2.66x,..."}.
 * - Para apostar, o script chama [getCommand] em polling; o Kotlin coloca
 *   um JSON em [pending] via [enqueueCommand] e o script executa-o no DOM
 *   do jogo e devolve o resultado com [reportResult].
 *
 * Os callbacks chegam numa thread em background (JavaBridge) — quem os
 * regista deve fazer post para a main thread (a MainActivity faz isso).
 */
class NativeBridge(
    private val onState: (detected: Boolean, multipliers: List<Double>) -> Unit,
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
            val multipliers = AviatorBridge.parseMultipliers(obj.optString("history", ""))
            onState(detected, multipliers)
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
