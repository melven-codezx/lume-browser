package com.lume.browser.aviator

import java.net.URLDecoder
import java.util.Locale

/** Estado completo lido da página do jogo numa só passagem. */
data class GameState(
    val multiplier: String = "",
    val phase: String = "",
    val balance: String = "",
    val history: List<Double> = emptyList(),
    val betButton: String = "",
    val myBets: String = ""
)

/**
 * Ponte JavaScript com a página do jogo (Spribe Aviator).
 *
 * - No jogo TOP-LEVEL (launch-url direto) usamos evaluateJavascript (READ_ALL_JS).
 * - Dentro de um iframe (fallback página BetPawa) usamos o script de
 *   document-start (DOCUMENT_START_JS) + NativeBridge.
 *
 * Auto Cash Out: o painel "Automático → Levantar Auto" escreve `autoCashOut`
 * dentro do betHandler — o servidor paga nesse multiplicador. Por isso a
 * aposta configura valor + interruptor + multiplicador via setter nativo
 * de input + eventos input/change (atribuir `value` sozinho NÃO atualiza
 * o modelo Angular — lição da captura real).
 */
object AviatorBridge {

    /** Fichas do histórico no topo: "2.66x,1.01x,..." (mais recente primeiro). */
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

    /** "1" se a página parecer ser o Aviator. */
    const val DETECT_JS: String = """
(function(){
  var href=(location.href||'').toLowerCase();
  var body=(document.body&&document.body.innerText)?document.body.innerText:'';
  if(href.indexOf('aviator')>=0||href.indexOf('spribe')>=0) return '1';
  if(body.indexOf('Levantar Auto')>=0||body.indexOf('Aposta automática')>=0) return '1';
  return '0';
})()
"""

    /** "1" se a sessão BetPawa estiver logada (indicadores de conta). */
    const val LOGGED_IN_JS: String = """
(function(){
  var t=(document.body&&document.body.innerText)?document.body.innerText:'';
  if(t.indexOf('Depositar')>=0) return '1';
  if(t.indexOf('MZN')>=0&&(t.indexOf('Sair')>=0||t.indexOf('Extratos')>=0)) return '1';
  if(location.href.indexOf('/login')<0&&t.indexOf('MZN')>=0&&t.indexOf('true')<0&&document.querySelector('input[type="password"]')===null) return '1';
  return '0';
})()
"""

    /** Lê o device_fingerprint do localStorage (para os headers nativos). */
    const val FINGERPRINT_JS: String = """
(function(){
  try{
    for(var i=0;i<localStorage.length;i++){
      var k=localStorage.key(i);
      if(k&&k.indexOf('fingerprint')>=0){return localStorage.getItem(k)||'';}
    }
  }catch(e){}
  return '';
})()
"""

    /**
     * Estado completo do jogo, separado por "|":
     * multiplicador|fase|saldo|histórico|botãoAposta|minhasLinhas(codificado)
     */
    const val READ_ALL_JS: String = """
(function(){
  function txt(el){return el?(el.textContent||'').trim():'';}
  var best='',bestScore=-1;
  var all=document.querySelectorAll('*');
  for(var i=0;i<all.length;i++){
    var el=all[i]; var t=txt(el);
    if(/^\d+\.\d{2}x$/.test(t)){
      var r=el.getBoundingClientRect();
      if(r.width<=0||r.height<=0){continue;}
      var fs=0; try{fs=parseFloat(getComputedStyle(el).fontSize)||0;}catch(e){}
      var score=fs*100+r.width;
      if(score>bestScore){bestScore=score;best=t;}
    }
  }
  var bal='',balTop=1e12;
  for(var b=0;b<all.length;b++){
    var bt=txt(all[b]);
    if(/^\d[\d.,]*\s*MZN$/.test(bt)){
      var br=all[b].getBoundingClientRect();
      if(br.width>0&&br.top<balTop){balTop=br.top;bal=bt.replace(/\s+/g,' ');}
    }
  }
  var hist=[];
  var hits=[];
  var chips=document.querySelectorAll('div,span,button');
  for(var c=0;c<chips.length;c++){
    var ct=txt(chips[c]);
    if(/^\d+\.\d{2}x$/.test(ct)){
      var cr=chips[c].getBoundingClientRect();
      if(cr.width>0&&cr.height>0&&cr.top<160&&cr.bottom>0){hits.push({t:ct,x:cr.left,y:cr.top});}
    }
  }
  hits.sort(function(a,b){return (a.y-b.y)||(a.x-b.x);});
  for(var h=0;h<hits.length&&h<12;h++){hist.push(hits[h].t);}
  var btn='';
  var bb=document.querySelectorAll('button.bet');
  if(bb.length){btn=txt(bb[0]).replace(/\s+/g,' ');}
  var bodyTxt=(document.body&&document.body.innerText)?document.body.innerText:'';
  var phase='voo';
  if(bodyTxt.indexOf('Esperando a próxima rodada')>=0){phase='espera';}
  var mine=[];
  var rows=document.querySelectorAll('tr,li,div,span');
  for(var m=0;m<rows.length&&m<900;m++){
    var rt=txt(rows[m]);
    if(rt.length>4&&rt.length<220&&rt.indexOf('MZN')>=0){
      var cls='';
      try{cls=(rows[m].className&&rows[m].className.baseVal!==undefined)?rows[m].className.baseVal:(rows[m].className||'');}catch(e){cls='';}
      if(/mine|current|eu\b|voce|you/i.test(cls+' '+rt)){
        var clean=rt.replace(/\s+/g,' ');
        if(mine.indexOf(clean)<0){mine.push(clean);}
        if(mine.length>=20){break;}
      }
    }
  }
  return best+'|'+phase+'|'+bal+'|'+hist.join(',')+'|'+btn+'|'+encodeURIComponent(mine.join('\n'));
})()
"""

    /**
     * Script de document-start dentro do iframe Spribe (fallback). A cada 700ms
     * reporta o estado e executa comandos de aposta pendentes.
     */
    const val DOCUMENT_START_JS: String = """
(function(){
  if(window.__lumeInstalled){return;}
  window.__lumeInstalled=true;
  function txt(el){return el?(el.textContent||'').trim():'';}
  function readHist(){
    var hits=[]; var all=document.querySelectorAll('div,span,button');
    for(var i=0;i<all.length;i++){
      var el=all[i]; var t=txt(el);
      if(/^\d+\.\d{2}x$/.test(t)){
        var r=el.getBoundingClientRect();
        if(r.width>0&&r.height>0&&r.top<160&&r.bottom>0){hits.push({t:t,x:r.left,y:r.top});}
      }
    }
    hits.sort(function(a,b){return (a.y-b.y)||(a.x-b.x);});
    var out=[]; for(var j=0;j<hits.length&&j<12;j++){out.push(hits[j].t);}
    return out.join(',');
  }
  function readCurrent(){
    var best='',bestScore=-1; var all=document.querySelectorAll('*');
    for(var i=0;i<all.length;i++){
      var el=all[i]; var t=txt(el);
      if(/^\d+\.\d{2}x$/.test(t)){
        var r=el.getBoundingClientRect(); if(r.width<=0||r.height<=0){continue;}
        var fs=0; try{fs=parseFloat(getComputedStyle(el).fontSize)||0;}catch(e){}
        var score=fs*100+r.width;
        if(score>bestScore){bestScore=score;best=t;}
      }
    }
    return best;
  }
  function readBalance(){
    var bal='',balTop=1e12; var all=document.querySelectorAll('*');
    for(var i=0;i<all.length;i++){
      var t=txt(all[i]);
      if(/^\d[\d.,]*\s*MZN$/.test(t)){
        var r=all[i].getBoundingClientRect();
        if(r.width>0&&r.top<balTop){balTop=r.top;bal=t.replace(/\s+/g,' ');}
      }
    }
    return bal;
  }
  function readBetBtn(){
    var bb=document.querySelectorAll('button.bet');
    return bb.length?txt(bb[0]).replace(/\s+/g,' '):'';
  }
  function readMine(){
    var out=[]; var rows=document.querySelectorAll('tr,li,div,span');
    for(var m=0;m<rows.length&&m<900;m++){
      var rt=txt(rows[m]);
      if(rt.length>4&&rt.length<220&&rt.indexOf('MZN')>=0){
        var cls='';
        try{cls=(rows[m].className&&rows[m].className.baseVal!==undefined)?rows[m].className.baseVal:(rows[m].className||'');}catch(e){cls='';}
        if(/mine|current|eu\b|voce|you/i.test(cls+' '+rt)){
          var clean=rt.replace(/\s+/g,' ');
          if(out.indexOf(clean)<0){out.push(clean);}
          if(out.length>=20){break;}
        }
      }
    }
    return out.join('\n');
  }
  function bridge(){return window.LumeBridge||null;}
  function sendState(){
    try{
      var b=bridge(); if(!b||!b.postState){return;}
      var bodyTxt=(document.body&&document.body.innerText)?document.body.innerText:'';
      var det=(location.href.indexOf('aviator')>=0||location.href.indexOf('spribe')>=0||bodyTxt.indexOf('Levantar Auto')>=0||bodyTxt.indexOf('Aposta automática')>=0);
      var phase=(bodyTxt.indexOf('Esperando a próxima rodada')>=0)?'espera':'voo';
      var payload='{"detected":'+(det?'true':'false')
        +',"history":"'+encodeURIComponent(readHist())+'"'
        +',"mult":"'+encodeURIComponent(readCurrent())+'"'
        +',"phase":"'+phase+'"'
        +',"balance":"'+encodeURIComponent(readBalance())+'"'
        +',"betButton":"'+encodeURIComponent(readBetBtn())+'"'
        +',"myBets":"'+encodeURIComponent(readMine())+'"}';
      b.postState(payload);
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
  function findBetButton(){
    var btns=[]; var all=document.querySelectorAll('button');
    for(var i=0;i<all.length;i++){
      var b=all[i]; var t=((b.innerText||b.textContent||'')+'');
      if(b.classList&&b.classList.contains('bet')){btns.push(b);}
      else if(t.indexOf('Aposta')>=0&&t.indexOf('autom')<0&&!b.disabled){btns.push(b);}
    }
    return btns.length?btns[0]:null;
  }
  function doPlaceBet(c){
    var btn=findBetButton();
    if(!btn){return 'sem-botao';}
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
        if(txt(nodes[m])==='Levantar Auto'){
          var p=nodes[m];
          for(var s=0;s<6&&p;s++){
            p=p.parentElement; if(!p){break;}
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
  function doCashout(){
    var btn=findBetButton();
    if(!btn){return 'sem-botao';}
    try{btn.click();}catch(e){return 'erro-clique';}
    return 'clicado';
  }
  function checkCommand(){
    try{
      var b=bridge(); if(!b||!b.getCommand){return;}
      var cmd=b.getCommand();
      if(cmd&&cmd.length>0){
        var result='erro-comando';
        try{
          var c=JSON.parse(cmd);
          result=(c.action==='cashout')?doCashout():doPlaceBet(c);
        }catch(e){result='erro-comando';}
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

    /** JS de fallback (página principal): coloca a aposta no 1º painel. */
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
  var cashEl=null;
  if($autoFlag){
    var nodes=document.querySelectorAll('*');
    for(var m=0;m<nodes.length;m++){
      if((nodes[m].textContent||'').trim()==='Levantar Auto'){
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

    /** JS de fallback: clica "Levantar" (cash out manual) no 1º painel. */
    const val CASHOUT_JS: String = """
(function(){
  var all=document.querySelectorAll('button');
  for(var i=0;i<all.length;i++){
    var b=all[i];
    var t=((b.innerText||b.textContent||'')+'');
    if(b.classList&&b.classList.contains('bet')||t.indexOf('Levantar')>=0){
      try{b.click();}catch(e){return 'erro-clique';}
      return 'clicado';
    }
  }
  return 'sem-botao';
})()
"""

    /** JSON do comando consumido pelo script do jogo (bet/cashout). */
    fun buildCommandJson(amount: Double, cashout: Double, auto: Boolean, action: String = "bet"): String {
        val a = String.format(Locale.US, "%.2f", amount)
        val c = String.format(Locale.US, "%.2f", cashout)
        return "{\"action\":\"$action\",\"amount\":$a,\"cashout\":$c,\"auto\":$auto}"
    }

    fun parseMultipliers(raw: String?): List<Double> {
        val clean = unquote(raw)
        if (clean.isBlank()) return emptyList()
        return clean.split(',')
            .map { it.trim().removeSuffix("x").toDoubleOrNull() }
            .filterNotNull()
    }

    fun parseDetected(raw: String?): Boolean = unquote(raw) == "1"

    fun parseToken(raw: String?): String = unquote(raw)

    /** Interpreta a resposta do READ_ALL_JS (6 campos separados por "|"). */
    fun parseAll(raw: String?): GameState {
        val clean = unquote(raw)
        if (clean.isBlank()) return GameState()
        val parts = clean.split("|")
        fun field(index: Int): String = parts.getOrNull(index) ?: ""
        return GameState(
            multiplier = field(0).trim(),
            phase = field(1).trim(),
            balance = field(2).trim(),
            history = parseMultipliers(field(3)),
            betButton = field(4).trim(),
            myBets = decodeField(field(5))
        )
    }

    fun decodeField(value: String): String {
        if (value.isBlank()) return ""
        return try {
            URLDecoder.decode(value, "UTF-8")
        } catch (e: Exception) {
            value
        }
    }

    private fun unquote(raw: String?): String {
        if (raw == null) return ""
        var s = raw.trim()
        if (s.length >= 2 && s.first() == '"' && s.last() == '"') {
            s = s.substring(1, s.length - 1)
        }
        return s.replace("\\\"", "\"").replace("\\/", "/").trim()
    }
}
