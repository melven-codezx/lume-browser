package com.lume.browser.aviator

/**
 * Motor da Martingale (puro, sem Android) usado pelo Painel Aviator.
 *
 * Lógica:
 * - Cada aposta usa [currentStake] e Auto Cash Out em [EngineConfig.autoCashOut].
 * - Se a ronda chega ao cash out (multiplicador final >= autoCashOut) → VITÓRIA:
 *   lucro da ronda = stake * (autoCashOut - 1) e a próxima aposta volta à base.
 * - Se cai antes do cash out → DERROTA: com Martingale infinito a próxima
 *   aposta = stake * fator (sem limite de ciclos); sem Martingale, repete a base.
 */
data class EngineConfig(
    val baseBet: Double,
    val autoCashOut: Double,
    val autoCashOutEnabled: Boolean = true,
    val martingale: Boolean = true,
    val factor: Double = 2.0
)

data class RoundResult(
    val won: Boolean,
    val multiplier: Double,
    val stakeUsed: Double,
    val payout: Double,
    val nextStake: Double
)

class MartingaleEngine(var config: EngineConfig) {

    var currentStake: Double = config.baseBet
        private set

    var cycles: Int = 0
        private set

    var wins: Int = 0
        private set

    var losses: Int = 0
        private set

    /** Soma dos lucros das rondas vencedoras (stake * (cashout - 1)). */
    var profit: Double = 0.0
        private set

    /** Soma total perdida nas rondas derrotadas. */
    var totalLost: Double = 0.0
        private set

    var running: Boolean = false
        private set

    fun netProfit(): Double = profit - totalLost

    fun start(newConfig: EngineConfig) {
        config = newConfig
        currentStake = newConfig.baseBet
        cycles = 0
        wins = 0
        losses = 0
        profit = 0.0
        totalLost = 0.0
        running = true
    }

    fun stop() {
        running = false
    }

    /**
     * Regista o multiplicador final de uma ronda apostada e calcula a
     * próxima stake. Devolve null se o motor estiver parado.
     */
    fun onRoundResult(multiplier: Double): RoundResult? {
        if (!running) return null
        cycles++
        val stakeUsed = currentStake
        val won = multiplier >= config.autoCashOut
        return if (won) {
            wins++
            val payout = stakeUsed * config.autoCashOut
            profit += stakeUsed * (config.autoCashOut - 1.0)
            if (config.martingale) {
                currentStake = config.baseBet
            }
            RoundResult(
                won = true,
                multiplier = multiplier,
                stakeUsed = stakeUsed,
                payout = payout,
                nextStake = currentStake
            )
        } else {
            losses++
            totalLost += stakeUsed
            if (config.martingale) {
                // Martingale infinito: sem limite de ciclos. MAX_STAKE é apenas
                // uma proteção contra overflow absurdo (1 milhão MZN por aposta).
                currentStake = (stakeUsed * config.factor).coerceAtMost(MAX_STAKE)
            } else {
                currentStake = config.baseBet
            }
            RoundResult(
                won = false,
                multiplier = multiplier,
                stakeUsed = stakeUsed,
                payout = 0.0,
                nextStake = currentStake
            )
        }
    }

    companion object {
        const val MAX_STAKE = 1_000_000.0
    }
}
