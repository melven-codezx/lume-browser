# Lume

Navegador Android **100% Kotlin**, leve, preto / branco / **laranja queimado** (`#CC5500`),
com um **FAB flutuante** que abre o **Painel Aviator**.

> **Download do APK:** corre o workflow **Build APK** (Actions) e descarrega o artifact
> `Lume-debug-apk`. A app é compilada **sempre no GitHub Actions** — nunca localmente.

## O que faz

### Navegador
- Abre o **Google** ao iniciar (página inicial).
- **Barra de progresso laranja** no topo a mostrar o site a carregar.
- **Separadores**: botão `+` cria uma aba; botão de abas (com contador) lista, muda e fecha abas — cada aba tem a sua própria WebView.
- Botão **⋮ (3 pintinhos) no canto superior direito** com: aumentar/diminuir/repor zoom, **copiar o link do site**, partilhar, recarregar, página inicial, nova aba e fechar aba.
- Barra de endereços/pesquisa (URL ou pesquisa Google).

### Painel flutuante (FAB)
O FAB laranja (canto inferior direito) abre um painel **arrastável** (arrasta pelo cabeçalho laranja):

- **Último multiplicador** lido ao vivo do histórico do jogo (fichas `N.NNx` no topo do Aviator).
- Campo **Valor da aposta (MZN)**.
- **Auto Cash Out** (interruptor + multiplicador, ex. `1.35×` — o mesmo fluxo estudado no painel *Automático → Levantar Auto* do jogo; o cash out é declarativo na aposta).
- **Martingale infinito** (interruptor + fator, ex. `2.00×`): em caso de derrota a próxima aposta multiplica pelo fator, sem limite de ciclos; em caso de vitória volta à aposta base.
- **INICIAR** e **PARAR** em baixo do painel, com estatísticas (próxima aposta, lucro, ciclos, vitórias/derrotas).

Se abrires um jogo **Aviator** (site oficial com o jogo Spribe, ex. BetPawa) e tocares no FAB, o painel deteta o jogo, mostra o último multiplicador e ativa a automação: ao tocar em **INICIAR**, coloca a aposta no primeiro painel do jogo com o valor e o Auto Cash Out configurados, lê o resultado final de cada ronda no histórico e aplica a Martingale.

> A automação usa JavaScript sobre o DOM do jogo (best effort). Se o jogo mudar o layout, o estado do painel mostra o motivo (ex.: `sem-botao`) para ajustares.

**Nota v1.1 (iframe):** o Aviator corre dentro de um iframe Spribe na página BetPawa, por isso o JavaScript da página principal não consegue ler o histórico. A Lume instala um script de *document-start* (AndroidX WebKit) nas origens `*.spribegaming.com` que corre **dentro do iframe**: lê as fichas do histórico, reporta-as ao painel via `LumeBridge.postState` e executa os comandos de aposta vindos do botão **INICIAR**. No menu ⋮ tens também **"Abrir Aviator (BetPawa)"**.

## Como compilar (GitHub Actions)

Cada push para `main` (ou disparo manual em *Actions → Build APK → Run workflow*) compila
`assembleDebug` com JDK 17 + Gradle 8.9 e publica o APK como artifact `Lume-debug-apk`.

## Estrutura

```
app/src/main/java/com/lume/browser/
├── MainActivity.kt                  navegador: abas, progresso, menu ⋮, FAB, polling
├── panel/AviatorPanelView.kt        painel flutuante arrastável (UI + estatísticas)
└── aviator/
    ├── AviatorBridge.kt             JS: ler histórico, detetar Aviator, colocar aposta
    └── MartingaleEngine.kt          lógica pura da Martingale infinito
```

## Aviso responsável

Jogos de azar envolvem risco. A Martingale **não garante lucro** e as perdas acumulam
rapidamente. Joga com responsabilidade. **+18**.

Tema: preto `#0A0A0A`, branco `#FFFFFF`, laranja queimado `#CC5500`.
