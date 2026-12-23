package com.lume.browser.aviator

import java.util.Locale

/**
 * Ponte JavaScript com a página do jogo (Spribe Aviator dentro do WebView).
 *
 * Baseado no estudo do painel real do jogo:
 * - Histórico de rondas = fichas "N.NNx" no topo (ex.: "2.66x").
 * - Painel "Automático" tem o interruptor "Levantar Auto" e um input de
 *   multiplicador (ex.: 1.35) que, quando ativo, faz o SERVIDOR pagar o
 *   cash out nesse multiplicador. Por isso a aposta envia `autoCashOut`
 *   declarativamente — não é preciso enviar nenhum "cash out" manual.
 * - Para o Angular atualizar o modelo, os inputs são escritos com o setter
 *   nativo de HTMLInputElement + eventos input/change (lição aprendida:
 *   atribuir apenas `value` via JS NÃO atualiza o modelo).
 *
 * Todo este JS é "best effort": se o jogo mudar o DOM, os códigos de
 * retorno ("sem-botao", "sem-inputs"...) são mostrados no estado do painel.
 */
object AviatorBridge {

    /** Lê as fichas do histórico (topo do ecrã) e devolve "2.66x,1.01x,...". */
    const val READ_HISTORY_JS: String = """
(function(){
  var hits=[];
  var all=document.querySelectorAll('div,span,button');
  for(var i=0;i<all.length;i++){
    var el=all[i];
    var t=(el.textContent||'').trim();
    if(/^\d+\.\d{2}x$/.test(t)){
      var r=el.getBoundingClientRect();
      if(r.width>0&&r.height>0&&r.top<160&&r.bottom>0){
        hits.push({t:t,x:r.left,y:r.top});
      }
    }
  }
  hits.sort(function(a,b){return (a.y-b.y)||(a.x-b.x);});
  var out=[];
  for(var j=0;j<hits.length&&j<12;j++){out.push(hits[j].t);}
  return out.join(',');
})()
"""

    /** "1" se a página parecer ser o Aviator (URL Spribe ou painel "Levantar Auto"). */
    const val DETECT_JS: String = """
(function(){
  var href=(location.href||'').toLowerCase();
  var body=(document.body&&document.body.innerText)?document.body.innerText:'';
  if(href.indexOf('aviator')>=0||href.indexOf('spribe')>=0) return '1';
  if(body.indexOf('Levantar Auto')>=0||body.indexOf('Aposta automática')>=0) return '1';
  return '0';
})()
"""

    /**
     * Coloca uma aposta no primeiro painel do jogo.
     * [amount]/[cashout] são formatados de forma segura (Locale.US).
     * Devolve: "clicado" | "sem-botao" | "sem-inputs".
     */
    fun placeBetJs(amount: Double, cashout: Double, autoCashOutEnabled: Boolean): String {
        val amountStr = String.format(Locale.US, "%.2f", amount)
        val cashoutStr = String.format(Locale.US, "%.2f", cashout)
        val autoFlag = if (autoCashOutEnabled) "true" else "false"
        return """
(function(){
  function setInput(el,v){
    if(!el) return false;
    try{el.focus();}catch(e){}
    var d=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value');
    if(d&&d.set){d.set.call(el,v);}else{el.value=v;}
    el.dispatchEvent(new Event('input',{bubbles:true}));
    el.dispatchEvent(new Event('change',{bubbles:true}));
    try{el.blur();}catch(e){}
    return true;
  }
  function panelOf(el){
    var n=el;
    for(var i=0;i<10&&n;i++){
      n=n.parentElement;
      if(n&&n.querySelector&&n.querySelector('input')) return n;
    }
    return document.body||document.documentElement;
  }
  var btns=[];
  var all=document.querySelectorAll('button');
  for(var i=0;i<all.length;i++){
    var b=all[i];
    var t=((b.innerText||b.textContent||'')+'');
    if(b.classList&&b.classList.contains('bet')){btns.push(b);}
    else if(t.indexOf('Aposta')>=0&&t.indexOf('autom')<0&&!b.disabled){btns.push(b);}
  }
  if(!btns.length) return 'sem-botao';
  var btn=btns[0];
  var panel=panelOf(btn);
  var inputs=panel.querySelectorAll('input');
  var amountEl=null;
  for(var k=0;k<inputs.length;k++){
    var inp=inputs[k];
    if(inp.type&&inp.type.toLowerCase()==='checkbox') continue;
    amountEl=inp; break;
  }
  if(!amountEl) return 'sem-inputs';
  /* Auto Cash Out: interruptor + input junto ao rótulo "Levantar Auto". */
  var cashEl=null;
  if($autoFlag){
    var nodes=document.querySelectorAll('*');
    for(var m=0;m<nodes.length;m++){
      var tx=(nodes[m].textContent||'').trim();
      if(tx==='Levantar Auto'){
        var p=nodes[m];
        for(var s=0;s<6&&p;s++){
          p=p.parentElement;
          if(!p) break;
          var sw=p.querySelector?p.querySelector('.input-switch.off'):null;
          if(sw){try{sw.click();}catch(e){}}
          var ci=p.querySelector?p.querySelector('input[type="text"],input:not([type])'):null;
          if(ci){cashEl=ci;break;}
        }
        if(cashEl) break;
      }
    }
  }
  setInput(amountEl,'$amountStr');
  if($autoFlag&&cashEl){setInput(cashEl,'$cashoutStr');}
  setTimeout(function(){try{btn.click();}catch(e){}},300);
  return 'clicado';
})()
"""
    }

    /**
     * Script de "document start" (AndroidX WebKit): corre DENTRO do iframe do
     * jogo (origens *.spribegaming.com) — é aí que vivem o histórico e os
     * botões, inacessíveis ao evaluateJavascript da página principal (BetPawa).
     * A cada 700 ms envia o estado via LumeBridge.postState e verifica se há
     * um comando de aposta pendente (LumeBridge.getCommand), executando-o no DOM.
     */
    const val DOCUMENT_START_JS: String = """
(function(){
  if(window.__lumeInstalled){return;}
  window.__lumeInstalled=true;
  function readHist(){
    var hits=[];
    var all=document.querySelectorAll('div,span,button');
    for(var i=0;i<all.length;i++){
      var el=all[i]; var t=(el.textContent||'').trim();
      if(/^\d+\.\d{2}x$/.test(t)){
        var r=el.getBoundingClientRect();
        if(r.width>0&&r.height>0&&r.top<160&&r.bottom>0){hits.push({t:t,x:r.left,y:r.top});}
      }
    }
    hits.sort(function(a,b){return (a.y-b.y)||(a.x-b.x);});
    var out=[];
    for(var j=0;j<hits.length&&j<12;j++){out.push(hits[j].t);}
    return out.join(',');
  }
  function bridge(){return window.LumeBridge||null;}
  function sendState(){
    try{
      var b=bridge(); if(!b||!b.postState){return;}
      var bodyTxt=(document.body&&document.body.innerText)?document.body.innerText:'';
      var det=(location.href.indexOf('aviator')>=0||location.href.indexOf('spribe')>=0||bodyTxt.indexOf('Levantar Auto')>=0||bodyTxt.indexOf('Aposta automática')>=0);
      b.postState('{"detected":'+(det?'true':'false')+',"history":"'+readHist()+'"}');
    }catch(e){}
  }
  function setInput(el,v){
    if(!el){return false;}
    try{el.focus();}catch(e){}
    var d=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value');
    if(d&&d.set){d.set.call(el,v);}else{el.value=v;}
    el.dispatchEvent(new Event('input',{bubbles:true}));
    el.dispatchEvent(new Event('change',{bubbles:true}));
    try{el.blur();}catch(e){}
    return true;
  }
  function panelOf(el){
    var n=el;
    for(var i=0;i<10&&n;i++){
      n=n.parentElement;
      if(n&&n.querySelector&&n.querySelector('input')){return n;}
    }
    return document.body||document.documentElement;
  }
  function doPlaceBet(c){
    var btns=[];
    var all=document.querySelectorAll('button');
    for(var i=0;i<all.length;i++){
      var b=all[i];
      var t=((b.innerText||b.textContent||'')+'');
      if(b.classList&&b.classList.contains('bet')){btns.push(b);}
      else if(t.indexOf('Aposta')>=0&&t.indexOf('autom')<0&&!b.disabled){btns.push(b);}
    }
    if(!btns.length){return 'sem-botao';}
    var btn=btns[0];
    var panel=panelOf(btn);
    var inputs=panel.querySelectorAll('input');
    var amountEl=null;
    for(var k=0;k<inputs.length;k++){
      var inp=inputs[k];
      if(inp.type&&inp.type.toLowerCase()==='checkbox'){continue;}
      amountEl=inp; break;
    }
    if(!amountEl){return 'sem-inputs';}
    var cashEl=null;
    if(c.auto){
      var nodes=document.querySelectorAll('*');
      for(var m=0;m<nodes.length;m++){
        var tx=(nodes[m].textContent||'').trim();
        if(tx==='Levantar Auto'){
          var p=nodes[m];
          for(var s=0;s<6&&p;s++){
            p=p.parentElement;
            if(!p){break;}
            var sw=p.querySelector?p.querySelector('.input-switch.off'):null;
            if(sw){try{sw.click();}catch(e){}}
            var ci=p.querySelector?p.querySelector('input[type="text"],input:not([type])'):null;
            if(ci){cashEl=ci;break;}
          }
          if(cashEl){break;}
        }
      }
    }
    setInput(amountEl,Number(c.amount).toFixed(2));
    if(c.auto&&cashEl){setInput(cashEl,Number(c.cashout).toFixed(2));}
    setTimeout(function(){try{btn.click();}catch(e){}},300);
    return 'clicado';
  }
  function checkCommand(){
    try{
      var b=bridge(); if(!b||!b.getCommand){return;}
      var cmd=b.getCommand();
      if(cmd&&cmd.length>0){
        var result='erro-comando';
        try{result=doPlaceBet(JSON.parse(cmd));}catch(e){result='erro-comando';}
        if(b.reportResult){b.reportResult(result);}
      }
    }catch(e){}
  }
  function init(){
    sendState(); checkCommand();
    setInterval(function(){sendState(); checkCommand();},700);
  }
  if(document.readyState==='loading'){document.addEventListener('DOMContentLoaded',init);}else{init();}
})()
"""

    /** JSON do comando de aposta consumido pelo DOCUMENT_START_JS no iframe. */
    fun buildCommandJson(amount: Double, cashout: Double, auto: Boolean): String {
        val a = String.format(Locale.US, "%.2f", amount)
        val c = String.format(Locale.US, "%.2f", cashout)
        return "{\"amount\":$a,\"cashout\":$c,\"auto\":$auto}"
    }

    /** Converte a resposta do evaluateJavascript ("\"2.66x,1.01x\"") em doubles. */
    fun parseMultipliers(raw: String?): List<Double> {
        val clean = unquote(raw)
        if (clean.isBlank()) return emptyList()
        return clean.split(',')
            .map { it.trim().removeSuffix("x").toDoubleOrNull() }
            .filterNotNull()
    }

    fun parseDetected(raw: String?): Boolean = unquote(raw) == "1"

    fun parseToken(raw: String?): String = unquote(raw)

    private fun unquote(raw: String?): String {
        if (raw == null) return ""
        var s = raw.trim()
        if (s.length >= 2 && s.first() == '"' && s.last() == '"') {
            s = s.substring(1, s.length - 1)
        }
        return s.replace("\\\"", "\"").replace("\\/", "/").trim()
    }
}
