package com.lume.browser

import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.lume.browser.aviator.BetPawaClient

/**
 * Splash do Lume: fundo preto, avião laranja, logótipo LUME e barra de
 * progresso que se enche enquanto "carrega". Depois:
 * - com sessão BetPawa guardada (cookie) → vai direto ao Aviator
 * - sem sessão → ecrã de login
 */
class SplashActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var navigated = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        val logo = findViewById<TextView>(R.id.splashLogo)
        val plane = findViewById<View>(R.id.splashPlane)
        val bar = findViewById<ProgressBar>(R.id.splashProgress)

        // Entrada suave do logótipo
        logo.alpha = 0f
        logo.translationY = 18f
        logo.animate().alpha(1f).translationY(0f).setDuration(600).start()
        plane.alpha = 0f
        plane.animate().alpha(1f).setDuration(800).start()

        // Barra de carregamento 0 → 100
        val animator = ValueAnimator.ofInt(0, 100)
        animator.duration = 1400
        animator.addUpdateListener { bar.progress = it.animatedValue as Int }
        animator.start()

        handler.postDelayed({ navigateNext() }, 1750)
    }

    private fun navigateNext() {
        if (navigated || isFinishing) return
        navigated = true
        val next = if (BetPawaClient.hasSessionCookie()) {
            Intent(this, AviatorActivity::class.java)
        } else {
            Intent(this, LoginActivity::class.java)
        }
        startActivity(next)
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
