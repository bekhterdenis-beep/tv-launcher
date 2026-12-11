package ru.denis.dock;

/** The phone remote page served by HomeServer. */
final class RemotePage {
    private RemotePage() {
    }

    static final String HTML = """
<!DOCTYPE html>
<html lang="ru"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<meta name="apple-mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-status-bar-style" content="black-translucent">
<meta name="apple-mobile-web-app-title" content="Телек">
<title>Телек</title>
<style>
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent;user-select:none;-webkit-user-select:none}
body{margin:0;min-height:100vh;background:radial-gradient(120% 80% at 50% 0%,#1c2340 0%,#0a0b10 60%);color:#fff;
font-family:-apple-system,BlinkMacSystemFont,"SF Pro Text",Roboto,sans-serif;display:flex;flex-direction:column;align-items:center;
padding:calc(env(safe-area-inset-top) + 18px) 18px calc(env(safe-area-inset-bottom) + 24px)}
h1{font-size:15px;font-weight:600;letter-spacing:.3px;color:#9aa3c7;margin:0 0 18px}
.row{display:flex;gap:12px;width:100%;max-width:380px;justify-content:space-between;margin-bottom:12px}
.btn{flex:1;height:58px;border-radius:18px;border:0;color:#fff;font-size:15px;font-weight:600;
background:rgba(255,255,255,.09);backdrop-filter:blur(20px);-webkit-backdrop-filter:blur(20px);
box-shadow:inset 0 1px 0 rgba(255,255,255,.12);transition:transform .08s,background .15s}
.btn:active{transform:scale(.94);background:rgba(255,255,255,.2)}
.ico{font-size:22px}
.pad{position:relative;width:270px;height:270px;margin:6px 0 20px;border-radius:50%;
background:conic-gradient(from 0deg,rgba(255,255,255,.07),rgba(255,255,255,.12),rgba(255,255,255,.07));
box-shadow:inset 0 1px 0 rgba(255,255,255,.14),0 20px 50px rgba(0,0,0,.5)}
.pad button{position:absolute;border:0;background:transparent;color:#cfd6f5;font-size:26px;width:90px;height:90px;border-radius:50%}
.pad button:active{background:rgba(255,255,255,.12)}
.up{top:0;left:90px}.down{bottom:0;left:90px}.left{left:0;top:90px}.right{right:0;top:90px}
.ok{top:85px!important;left:85px!important;width:100px!important;height:100px!important;
background:linear-gradient(160deg,#3a7bff,#6d3cff)!important;color:#fff!important;font-size:18px!important;font-weight:700;
box-shadow:0 10px 30px rgba(80,90,255,.45)}
.chips{display:flex;flex-wrap:wrap;gap:8px;max-width:380px;justify-content:center;margin:6px 0 16px}
.chip{border:0;border-radius:14px;padding:10px 14px;color:#fff;font-size:14px;background:rgba(255,255,255,.08)}
.chip:active{background:rgba(255,255,255,.22)}
.send{display:flex;gap:8px;width:100%;max-width:380px}
.send input{flex:1;height:50px;border-radius:16px;border:0;padding:0 14px;font-size:16px;color:#fff;background:rgba(255,255,255,.1);outline:none;user-select:text;-webkit-user-select:text}
.send button{width:90px;border:0;border-radius:16px;font-weight:700;color:#fff;background:linear-gradient(160deg,#ff375f,#ff9f0a)}
.toast{position:fixed;bottom:30px;left:50%;transform:translateX(-50%) translateY(80px);background:rgba(30,32,45,.95);
padding:12px 18px;border-radius:14px;font-size:14px;transition:transform .25s}
.toast.on{transform:translateX(-50%) translateY(0)}
</style></head><body>
<h1>📺 ТЕЛЕК · СПАЛЬНЯ</h1>
<div class="row"><button class="btn" onclick="k('home')"><span class="ico">⌂</span></button>
<button class="btn" onclick="k('back')"><span class="ico">↩︎</span></button>
<button class="btn" onclick="k('play')"><span class="ico">⏯</span></button></div>
<div class="pad">
<button class="up" onclick="k('up')">▲</button><button class="down" onclick="k('down')">▼</button>
<button class="left" onclick="k('left')">◀</button><button class="right" onclick="k('right')">▶</button>
<button class="ok" onclick="k('ok')">OK</button></div>
<div class="row"><button class="btn" onclick="k('voldown')"><span class="ico">−</span></button>
<button class="btn" onclick="k('mute')"><span class="ico">🔇</span></button>
<button class="btn" onclick="k('volup')"><span class="ico">+</span></button></div>
<div class="chips">
<button class="chip" onclick="g('/night')">🌙 Ночь</button>
<button class="chip" onclick="g('/preset?i=0')">☀️ Обычный</button>
<button class="chip" onclick="g('/preset?i=2')">🎬 Кино</button>
<button class="chip" onclick="g('/preset?i=3')">🕯 Вечер</button>
<button class="chip" onclick="g('/preset?i=4')">🌘 Тёмный</button>
<button class="chip" onclick="g('/open?app=youtube')">▶️ YouTube</button>
<button class="chip" onclick="g('/open?app=music')">🎵 Музыка</button>
</div>
<div class="send"><input id="t" placeholder="Ссылка YouTube или текст для поиска"><button onclick="send()">Отправить</button></div>
<div class="toast" id="toast"></div>
<script>
function toast(m){var e=document.getElementById('toast');e.textContent=m;e.classList.add('on');clearTimeout(window._t);window._t=setTimeout(function(){e.classList.remove('on')},1600)}
function g(u){fetch(u).then(function(r){return r.text()}).then(function(t){if(t&&t!=='ok')toast(t)}).catch(function(){toast('Телек не отвечает')})}
function k(c){if(navigator.vibrate)navigator.vibrate(8);g('/k?c='+c)}
function send(){var v=document.getElementById('t').value.trim();if(!v)return;
fetch('/send',{method:'POST',body:v}).then(function(r){return r.text()}).then(function(t){toast(t);document.getElementById('t').value=''})}
document.getElementById('t').addEventListener('keydown',function(e){if(e.key==='Enter')send()});
</script></body></html>
""";
}
