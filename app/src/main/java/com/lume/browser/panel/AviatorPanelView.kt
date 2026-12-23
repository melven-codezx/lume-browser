package com.lume.browser.panel

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.google.android.material.button.MaterialButton
import com.lume.browser.R
import com.lume.browser.aviator.MartingaleEngine
import java.util.Locale

/**
 * Painel flutuante do Aviator (arrastável pelo cabeçalho laranja).
 *
 * Mostra: último multiplicador do histórico, valor da aposta, Auto Cash Out,
 * Martingale infinito e os botões INICIAR / PARAR em baixo.
 */
class AviatorPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    init {
        LayoutInflater.from(context).inflate(R.layout.panel_aviator, this, true)
    }

    val etBetValue: EditText = findViewById(R.id.etBetValue)
    val switchAutoCashout: SwitchCompat = findViewById(R.id.switchAutoCashout)
    val etCashoutValue: EditText = findViewById(R.id.etCashoutValue)
    val switchMartingale: SwitchCompat = findViewById(R.id.switchMartingale)
    val etFactorValue: EditText = findViewById(R.id.etFactorValue)

    private val tvLastMultiplier: TextView = findViewById(R.id.tvLastMultiplier)
    private val tvDetection: TextView = findViewById(R.id.tvDetection)
    private val tvStatsLine1: TextView = findViewById(R.id.tvStatsLine1)
    private val tvStatsLine2: TextView = findViewById(R.id.tvStatsLine2)
    private val tvStatus: TextView = findViewById(R.id.tvStatus)
    private val btnStart: MaterialButton = findViewById(R.id.btnStart)
    private val btnStop: MaterialButton = findViewById(R.id.btnStop)
    private val panelHeader: LinearLayout = findViewById(R.id.panelHeader)

    var onCloseClicked: (() -> Unit)? = null
    var onStartClicked: (() -> Unit)? = null
    var onStopClicked: (() -> Unit)? = null

    private var lastTouchX: Float = 0f
    private var lastTouchY: Float = 0f

    init {
        findViewById<TextView>(R.id.btnClosePanel).setOnClickListener {
            onCloseClicked?.invoke()
        }
        btnStart.setOnClickListener { onStartClicked?.invoke() }
        btnStop.setOnClickListener { onStopClicked?.invoke() }

        switchAutoCashout.setOnCheckedChangeListener { _, checked ->
            etCashoutValue.isEnabled = checked
            etCashoutValue.alpha = if (checked) 1f else 0.4f
        }
        switchMartingale.setOnCheckedChangeListener { _, checked ->
            etFactorValue.isEnabled = checked
            etFactorValue.alpha = if (checked) 1f else 0.4f
        }

        // Arrastar o painel pelo cabeçalho.
        panelHeader.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = event.rawX
                    lastTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - lastTouchX
                    val dy = event.rawY - lastTouchY
                    lastTouchX = event.rawX
                    lastTouchY = event.rawY
                    val parent = parent as? android.view.View ?: return@setOnTouchListener true
                    val lp = layoutParams as? FrameLayout.LayoutParams ?: return@setOnTouchListener true
                    lp.gravity = Gravity.TOP or Gravity.START
                    val maxLeft = (parent.width - width).coerceAtLeast(0)
                    val maxTop = (parent.height - height).coerceAtLeast(0)
                    val newLeft = (lp.leftMargin + dx).toInt().coerceIn(0, maxLeft)
                    val newTop = (lp.topMargin + dy).toInt().coerceIn(0, maxTop)
                    lp.setMargins(newLeft, newTop, 0, 0)
                    layoutParams = lp
                    true
                }
                else -> false
            }
        }
    }

    fun showLastMultiplier(value: Double?) {
        tvLastMultiplier.text = if (value == null) "—" else formatMultiplier(value)
    }

    fun setDetected(detected: Boolean) {
        tvDetection.text = if (detected) "● Aviator detetado" else "○ Aviator não detetado"
    }

    fun setStatus(message: String) {
        tvStatus.text = message
    }

    fun setRunningUi(isRunning: Boolean) {
        btnStart.isEnabled = !isRunning
        btnStart.alpha = if (isRunning) 0.45f else 1f
        btnStop.isEnabled = isRunning
        btnStop.alpha = if (isRunning) 1f else 0.45f
    }

    fun updateStats(engine: MartingaleEngine) {
        tvStatsLine1.text =
            "Próxima aposta: ${formatMzn(engine.currentStake)} MZN  •  Lucro: ${formatMzn(engine.netProfit())} MZN"
        tvStatsLine2.text =
            "Ciclos: ${engine.cycles}  •  Vitórias: ${engine.wins}  •  Perdas: ${engine.losses}"
    }

    companion object {
        fun formatMultiplier(value: Double): String =
            String.format(Locale.US, "%.2fx", value)

        fun formatMzn(value: Double): String =
            String.format(Locale.US, "%.2f", value).replace('.', ',')
    }
}
