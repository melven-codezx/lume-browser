package com.lume.browser.aviator

import android.content.Context
import android.webkit.CookieManager
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID

/**
 * Cliente HTTP mínimo para os endpoints BetPawa MZ estudados, reaproveitando
 * a sessão da WebView (cookies, incl. `x-pawa-token`) e os headers reais do site:
 *   x-pawa-language: pt · x-pawa-brand: betpawa-mozambique · devicetype: web
 *   x-device-fingerprint (32 hex estável) · x-device-client-env · traceid
 *
 * Usado para:
 * - POST /api/integration/v3/launch-url  → abrir o Aviator TOP-LEVEL (sem iframe)
 * - POST /api/ledger/v1/funds/transactions/statement/search → histórico do utilizador
 *
 * Callbacks são chamados numa thread em background — quem usa deve postar p/ a UI.
 * Nunca registar/guardar valores de cookies ou tokens.
 */
object BetPawaClient {

    const val BASE_URL = "https://www.betpawa.co.mz"
    const val AVIATOR_GAME_PAGE_URL = "https://www.betpawa.co.mz/games/game/71560?redirectBack=%2Fgames"
    const val LOGIN_URL = "https://www.betpawa.co.mz/login"
    const val STATEMENTS_URL = "https://www.betpawa.co.mz/statements"

    data class StatementTx(
        val change: Double,
        val balance: Double,
        val created: String,
        val relatedType: String,
        val roundId: String,
        val gameName: String
    )

    private const val PREFS = "lume_device"

    /** Fingerprint lido do localStorage da WebView no login; fallback gerado 1×. */
    fun fingerprint(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString("fingerprint_webview", null)?.let { if (it.isNotBlank()) return it }
        prefs.getString("fingerprint_local", null)?.let { if (it.isNotBlank()) return it }
        val generated = UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString("fingerprint_local", generated).apply()
        return generated
    }

    fun saveWebViewFingerprint(context: Context, value: String) {
        if (value.isBlank()) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("fingerprint_webview", value.trim()).apply()
    }

    private fun traceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString("trace_id", null)?.let { if (it.isNotBlank()) return it }
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString("trace_id", generated).apply()
        return generated
    }

    private fun clientEnv(context: Context): String {
        val metrics = context.resources.displayMetrics
        val w = metrics.widthPixels
        val h = metrics.heightPixels
        val dpr = metrics.density.toDouble()
        val dprStr = if (dpr == dpr.toInt().toDouble()) dpr.toInt().toString()
        else String.format(Locale.US, "%.2f", dpr).trimEnd('0').trimEnd('.')
        return "screen=${w}x${h};viewport=${w}x${h};dpr=$dprStr"
    }

    fun hasSessionCookie(): Boolean {
        return try {
            val cookies = CookieManager.getInstance().getCookie(BASE_URL) ?: ""
            cookies.contains("x-pawa-token")
        } catch (e: Exception) {
            false
        }
    }

    /** Cookie da sessão — DEVE ser chamada na thread principal. */
    fun sessionCookieHeader(): String {
        return try {
            CookieManager.getInstance().getCookie(BASE_URL) ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    private fun postJson(
        context: Context,
        path: String,
        bodyJson: String,
        userAgent: String?,
        cookieHeader: String = sessionCookieHeader(),
        callback: (httpCode: Int, body: String) -> Unit
    ) {
        Thread {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Accept-Language", "pt-MZ")
                    setRequestProperty("Origin", BASE_URL)
                    setRequestProperty("Referer", "$BASE_URL/")
                    setRequestProperty("x-pawa-language", "pt")
                    setRequestProperty("x-pawa-brand", "betpawa-mozambique")
                    setRequestProperty("devicetype", "web")
                    setRequestProperty("x-device-fingerprint", fingerprint(context))
                    setRequestProperty("x-device-client-env", clientEnv(context))
                    setRequestProperty("traceid", traceId(context))
                    if (!userAgent.isNullOrBlank()) setRequestProperty("User-Agent", userAgent)
                    if (cookieHeader.isNotBlank()) setRequestProperty("Cookie", cookieHeader)
                }
                connection.outputStream.use { it.write(bodyJson.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val text = if (stream != null) {
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                } else {
                    ""
                }
                callback(code, text)
            } catch (e: Exception) {
                callback(-1, e.message ?: "erro de rede")
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    /** Pede um launch-url novo do Aviator (token temporário — nunca guardar). */
    fun fetchAviatorLaunchUrl(context: Context, userAgent: String?, callback: (String?) -> Unit) {
        val body = JSONObject()
            .put("gameId", 71560)
            .put("lobbyUrl", "https://www.betpawa.co.mz/game-exit.html?returnPath=%2Fgames")
            .put("mode", "REAL")
            .put("currency", "MZN")
            .toString()
        postJson(context, "/api/integration/v3/launch-url", body, userAgent) { code, text ->
            var url: String? = null
            if (code == 200) {
                try {
                    val candidate = JSONObject(text).optString("launchUrl", "")
                    if (candidate.isNotBlank()) url = candidate
                } catch (e: Exception) {
                    url = null
                }
            }
            callback(url)
        }
    }

    /** Extrato (histórico de movimentos/apostas do utilizador). */
    fun fetchStatements(context: Context, userAgent: String?, callback: (List<StatementTx>?, String?) -> Unit) {
        val body = JSONObject()
            .put("pageSize", 50)
            .put("currency", "MZN")
            .toString()
        postJson(context, "/api/ledger/v1/funds/transactions/statement/search", body, userAgent) { code, text ->
            if (code != 200) {
                callback(null, "HTTP $code")
                return@postJson
            }
            try {
                val arr = JSONObject(text).optJSONArray("transactions")
                val result = mutableListOf<StatementTx>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val tx = arr.optJSONObject(i) ?: continue
                        val meta = tx.optJSONObject("metadata")
                        result.add(
                            StatementTx(
                                change = tx.optDouble("change", 0.0),
                                balance = tx.optDouble("balance", 0.0),
                                created = tx.optString("created", ""),
                                relatedType = tx.optString("relatedType", ""),
                                roundId = meta?.optString("roundId", "") ?: "",
                                gameName = meta?.optString("gameName", "") ?: ""
                            )
                        )
                    }
                }
                callback(result, null)
            } catch (e: Exception) {
                callback(null, e.message ?: "erro ao ler extrato")
            }
        }
    }
}
