# Lume — Aviator BetPawa

App Android **100% Kotlin**, dedicada ao Aviator da BetPawa (MZ), em preto / branco /
**laranja queimado** (`#CC5500`). É compilada **sempre no GitHub Actions** — nunca localmente.
Descarrega o APK no artifact `Lume-debug-apk` da run *Build APK*.

## Fluxo (v2.0)

1. **Splash** — ecrã de abertura preto com avião laranja, logótipo **LUME** e barra
   de progresso a encher (~1,7 s). Com sessão guardada vai direto ao jogo.
2. **Login** — ecrã minimalista (só o cabeçalho LUME): a página oficial
   `betpawa.co.mz/login` na WebView. Ao detetar a sessão, avança automaticamente.
3. **Aviator** — o jogo abre **top-level** via `POST /api/integration/v3/launch-url`
   (novo token a cada abertura; cookies da WebView + headers reais do site).
   Se o pedido falhar, abre a página do jogo no site (iframe + script de document-start).

## Ecrã do Aviator

- **Barra superior:** título, **saldo** (lido do jogo), botão **Histórico** e menu ⋮
  (recarregar, zoom, copiar link, ecrã completo, extrato, terminar sessão).
- **Quadro do multiplicador em tempo real** + estado do voo + **fichas das últimas
  rondas** (laranja ≥ 2.00×, laranja cheio ≥ 10.00×).
- **Janela do jogo** (WebView).
- **Painéis de apostas verticais** estilo Aviator: separadores *Aposta / Automático*,
  valor com −/+ e presets 1/2/4/8, *Aposta automática*, *Levantar Auto* + multiplicador,
  botão grande de aposta/levantar.
- **Botão Histórico (canto superior direito):** últimas multiplicações do jogo e
  **as minhas apostas/extrato** reais via
  `POST /api/ledger/v1/funds/transactions/statement/search` (+ atalho para o extrato no site).
- **FAB flutuante Lume** (arrastável): último multiplicador, valor da aposta,
  **Auto Cash Out**, **Martingale infinito** (vitória → base; derrota → ×fator, sem limite
  de ciclos), estatísticas e botões **INICIAR / PARAR**.

> A leitura/ação sobre o jogo é JavaScript no DOM (best effort). Se o jogo mudar o
> layout, o estado mostra o motivo (ex.: `sem-botao`).

## Estrutura

```
app/src/main/java/com/lume/browser/
├── SplashActivity.kt        splash LUME → login ou jogo
├── LoginActivity.kt         login BetPawa na WebView (mínimo texto)
├── AviatorActivity.kt       jogo + quadro tempo real + painéis + histórico + FAB
├── panel/AviatorPanelView.kt  painel flutuante (Martingale/Auto Cash Out)
└── aviator/
    ├── AviatorBridge.kt     JS do jogo (estado completo, apostas, cash out)
    ├── NativeBridge.kt      ponte LumeBridge (iframe ↔ Kotlin)
    ├── BetPawaClient.kt     launch-url + extrato (cookies/headers reais)
    └── MartingaleEngine.kt  lógica pura da Martingale infinito
```

## Build

Push para `main` (ou *Actions → Build APK → Run workflow*) compila `assembleDebug`
(JDK 17 + Gradle 8.9) e publica `Lume-debug-apk`.

## Aviso responsável

Jogos de azar envolvem risco. A Martingale **não garante lucro** e as perdas acumulam
rapidamente. Joga com responsabilidade. **+18**.
