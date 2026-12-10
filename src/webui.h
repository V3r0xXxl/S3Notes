#pragma once

// Мобильная веб-страница устройства (работает в любом браузере телефона/ПК).
static const char WEB_HTML[] PROGMEM = R"HTML(<!doctype html>
<html lang="ru"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="theme-color" content="#0b0f14">
<title>StickS3</title>
<style>
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
body{margin:0;background:#0b0f14;color:#e8f1f8;font:15px/1.35 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;padding-bottom:env(safe-area-inset-bottom)}
header{display:flex;align-items:center;gap:8px;padding:10px 14px;background:#0e1a26;border-bottom:1px solid #16324a}
header b{font-size:17px;letter-spacing:.5px}
#st{margin-left:auto;font-size:12px;color:#7f96aa;text-align:right;line-height:1.15}
#st b{font-size:13px;color:#2ad4ff}
nav{display:flex;background:#0e1a26;border-bottom:1px solid #16324a;position:sticky;top:0;z-index:5}
nav button{flex:1;background:none;border:0;color:#7f96aa;padding:11px 0;font:inherit;font-weight:600;cursor:pointer}
nav button.on{color:#2ad4ff;box-shadow:inset 0 -2px #2ad4ff}
main{padding:12px;max-width:560px;margin:0 auto}
section{display:none}section.on{display:block}
#scr{display:block;width:100%;max-width:300px;max-height:60vh;object-fit:contain;margin:0 auto;border-radius:12px;background:#000;border:1px solid #16324a;image-rendering:pixelated}
.pad{display:grid;grid-template-columns:repeat(3,64px);grid-template-rows:repeat(3,52px);gap:8px;justify-content:center;margin:12px 0 4px}
.pad button{background:#12212f;border:1px solid #1d3a55;border-radius:12px;color:#cfe6f5;font-size:20px;font-weight:700;cursor:pointer}
.pad button:active{background:#2ad4ff;color:#00151f}
.pad .ok{background:#0f3a4d;border-color:#2ad4ff;color:#2ad4ff;font-size:15px}
.row{display:flex;gap:8px;margin:10px 0;flex-wrap:wrap}
button.b,label.b,select,input.t{flex:1;min-width:90px;background:#12212f;border:1px solid #1d3a55;border-radius:10px;color:#cfe6f5;padding:11px;font:inherit;font-weight:600;cursor:pointer}
input.t{font-weight:400;cursor:text}
button.b:active{background:#1d3a55}
button.d{border-color:#4a1d24;color:#ff8b96}
ul{list-style:none;margin:0;padding:0}
li{display:flex;align-items:center;gap:10px;padding:12px 10px;border-bottom:1px solid #132433;cursor:pointer}
li small{color:#6b7c8c;margin-left:auto;font-size:12px;white-space:nowrap}
li .nm{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
textarea{width:100%;height:46vh;background:#08111a;color:#e8f1f8;border:1px solid #1d3a55;border-radius:10px;padding:10px;font:14px/1.4 ui-monospace,monospace;resize:vertical}
h3{margin:14px 2px 6px;font-size:13px;color:#7f96aa;font-weight:600;text-transform:uppercase;letter-spacing:.6px}
.muted{color:#6b7c8c;font-size:13px}
#toast{position:fixed;left:50%;bottom:26px;transform:translateX(-50%) translateY(20px);background:#2ad4ff;color:#00151f;font-weight:700;padding:10px 16px;border-radius:10px;opacity:0;transition:.2s;pointer-events:none}
#toast.on{opacity:1;transform:translateX(-50%)}
</style></head><body>
<header><b>StickS3</b><div id="st"><b>—</b><br><span id="st2">нет связи</span></div></header>
<nav><button data-t="remote" class="on">Пульт</button><button data-t="notes">Заметки</button><button data-t="files">Файлы</button><button data-t="set">Настройки</button></nav>
<main>
<section id="remote" class="on">
 <img id="scr" alt="экран">
 <div class="pad">
  <span></span><button onclick="k('up')">▲</button><span></span>
  <button onclick="k('left')">◀</button><button class="ok" onclick="k('ok')">OK</button><button onclick="k('right')">▶</button>
  <span></span><button onclick="k('down')">▼</button><span></span>
 </div>
 <div class="row"><button class="b" onclick="k('back')">Назад</button><button class="b" onclick="k('menu')">Меню</button><button class="b" onclick="k('new')">Новая</button></div>
 <div class="row"><button class="b" onclick="k('rot')">⟳ Повернуть экран</button><button class="b" onclick="k('rotauto')">Авто-поворот</button></div>
</section>
<section id="notes">
 <div class="row"><button class="b" onclick="newNote()">＋ Новая заметка</button><button class="b" onclick="loadNotes()">Обновить</button></div>
 <ul id="nlist"></ul>
 <div id="edit" style="display:none">
  <h3 id="etitle">Заметка</h3>
  <textarea id="etext" spellcheck="true"></textarea>
  <div class="row"><button class="b" onclick="saveNote()">Сохранить</button><button class="b d" onclick="delNote()">Удалить</button><button class="b" onclick="closeEdit()">Закрыть</button></div>
  <p class="muted">Первая строка текста — название заметки. Поддерживается весь Unicode (экран устройства покажет и иероглифы, и эмодзи).</p>
 </div>
</section>
<section id="files">
 <div class="row"><label class="b" style="text-align:center">Загрузить<input id="up" type="file" style="display:none" onchange="upload()"></label><button class="b" onclick="loadFiles()">Обновить</button></div>
 <p class="muted" id="fsize"></p>
 <ul id="flist"></ul>
</section>
<section id="set">
 <h3>Экран</h3>
 <div class="row"><select id="s_rot"><option value="0">Поворот 0</option><option value="1">Поворот 90</option><option value="2">Поворот 180</option><option value="3">Поворот 270</option><option value="auto">Авто (акселерометр)</option></select></div>
 <div class="row"><select id="s_rinv"><option value="0">Авто: обычное направление</option><option value="1">Авто: инвертировать</option></select></div>
 <h3>Ночной режим</h3>
 <div class="row"><select id="s_night"><option value="0">Выключен</option><option value="1">Авто по часам</option><option value="2">Всегда ночной</option></select></div>
 <div class="row"><input class="t" id="s_nstart" type="number" min="0" max="23" placeholder="начало, час (22)"><input class="t" id="s_nend" type="number" min="0" max="23" placeholder="конец, час (7)"><input class="t" id="s_nbright" type="number" min="1" max="100" placeholder="яркость ночью, % (12)"></div>
 <h3>Затухание подсветки</h3>
 <div class="row"><input class="t" id="s_dimsec" type="number" min="0" max="3600" placeholder="погасить через, сек (30; 0 — не гасить)"><input class="t" id="s_dbright" type="number" min="1" max="100" placeholder="яркость затухания, % (5)"></div>
 <p class="muted">Ночной режим «авто» работает по времени телефона: приложение присылает его при подключении.</p>
 <h3>Wi-Fi</h3>
 <div class="row"><select id="s_wmode"><option value="0">Выключен</option><option value="1">Своя точка StickS3-Notes</option><option value="2">Домашняя сеть (с резервной точкой)</option></select></div>
 <div class="row"><input class="t" id="s_ssid" placeholder="Имя домашней сети (SSID)"><input class="t" id="s_wpass" type="password" placeholder="Пароль сети"></div>
 <h3>Bluetooth</h3>
 <div class="row"><select id="s_ble"><option value="1">Bluetooth включён</option><option value="0">Bluetooth выключен</option></select><select id="s_blesec"><option value="1">Сопряжение по PIN</option><option value="0">Без PIN (небезопасно)</option></select></div>
 <div class="row"><button class="b" onclick="saveSet()">Сохранить</button><button class="b d" onclick="act('bleforget')">Забыть пары BT</button></div>
 <p class="muted" id="sinfo"></p>
 <h3>Обновление прошивки</h3>
 <div class="row"><label class="b" style="text-align:center">Выбрать файл *-ota.bin<input id="fw" type="file" accept=".bin" style="display:none" onchange="ota()"></label></div>
 <p class="muted" id="otast">Образ приложения (не factory-файл). Устройство перезагрузится само, заметки сохранятся.</p>
</section>
</main>
<div id="toast"></div>
<script>
const $=s=>document.querySelector(s);
let curNote=0, frame=-1, busy=false;
function toast(m){const t=$('#toast');t.textContent=m;t.classList.add('on');clearTimeout(t._h);t._h=setTimeout(()=>t.classList.remove('on'),1600)}
async function api(u,o){const r=await fetch(u,o);if(!r.ok)throw new Error(r.status);return r}
function fmt(n){return n<1024?n+' Б':n<1048576?(n/1024).toFixed(1)+' КБ':(n/1048576).toFixed(2)+' МБ'}
function esc(s){return s.replace(/[&<>"]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]))}
document.querySelectorAll('nav button').forEach(b=>b.onclick=()=>{
 document.querySelectorAll('nav button').forEach(x=>x.classList.toggle('on',x===b));
 document.querySelectorAll('section').forEach(s=>s.classList.toggle('on',s.id===b.dataset.t));
 if(b.dataset.t==='notes')loadNotes(); if(b.dataset.t==='files')loadFiles(); if(b.dataset.t==='set')loadSet();
});
let lastState=null;
async function state(){
 try{const s=await(await api('/api/state')).json();lastState=s;
  $('#st').innerHTML='<b>'+(s.wifi?'Wi‑Fi ON':'Wi‑Fi OFF')+(s.ble?' · BT':'')+'</b><br><span id="st2">'+s.batt+'% · '+s.note+'/'+s.count+'</span>';
  if(s.frame!==frame&&$('#remote').classList.contains('on'))shot(s.frame);
 }catch(e){$('#st').innerHTML='<b>—</b><br><span>нет связи</span>'}
}
async function shot(f){
 if(busy||document.hidden)return;busy=true;
 try{const r=await fetch('/screen.bmp');if(r.ok){frame=f!==undefined?f:+(r.headers.get('X-Frame')||frame);const u=URL.createObjectURL(await r.blob());const i=$('#scr');const o=i.src;i.onload=()=>{if(o)URL.revokeObjectURL(o)};i.src=u}}catch(e){}
 busy=false;
}
function k(b){fetch('/key?b='+b).then(()=>setTimeout(state,120)).catch(()=>{})}
async function loadNotes(){
 try{const j=await(await api('/api/notes')).json();const L=$('#nlist');L.innerHTML='';
  j.notes.forEach(n=>{const li=document.createElement('li');
   li.innerHTML='<span class="nm">'+esc(n.name||('Заметка '+n.id))+'</span><small>'+fmt(n.size)+'</small>';
   li.onclick=()=>openNote(n.id);L.appendChild(li)});
  if(!j.notes.length)L.innerHTML='<li class="muted" style="cursor:default">Заметок пока нет — нажмите «Новая заметка»</li>';
 }catch(e){toast('Нет связи с устройством')}
}
async function openNote(id){curNote=id;try{const t=await(await api('/api/note?id='+id)).text();$('#etext').value=t;
 $('#etitle').textContent=t.split('\n')[0].slice(0,40)||('Заметка '+id);$('#edit').style.display='block';$('#etext').focus()}catch(e){toast('Ошибка')}}
function closeEdit(){$('#edit').style.display='none';loadNotes()}
async function saveNote(){
 if(!curNote)return toast('Нет заметки');
 await fetch('/api/note?id='+curNote,{method:'POST',headers:{'Content-Type':'text/plain; charset=utf-8'},body:$('#etext').value});
 toast('Сохранено');loadNotes();
}
async function newNote(){const j=await(await api('/api/new',{method:'POST'})).json();openNote(j.id);toast('Создана')}
async function delNote(){if(!curNote||!confirm('Удалить заметку?'))return;await fetch('/api/delete?id='+curNote,{method:'POST'});curNote=0;$('#edit').style.display='none';toast('Удалено');loadNotes()}
async function loadFiles(){
 try{const j=await(await api('/api/files')).json();const L=$('#flist');L.innerHTML='';
  $('#fsize').textContent='Свободно '+fmt(j.free)+' из '+fmt(j.total);
  j.files.forEach(f=>{const li=document.createElement('li');
   li.innerHTML='<span class="nm">'+esc(f.name)+'</span><small>'+fmt(f.size)+'</small>';
   li.onclick=()=>window.open('/file?name='+encodeURIComponent(f.name),'_blank');L.appendChild(li)});
  if(!j.files.length)L.innerHTML='<li class="muted" style="cursor:default">Файлов нет</li>';
 }catch(e){toast('Нет связи')}
}
async function upload(){const f=$('#up').files[0];if(!f)return;const fd=new FormData();fd.append('file',f,f.name);
 toast('Загрузка…');try{await fetch('/api/upload',{method:'POST',body:fd});toast('Готово');loadFiles()}catch(e){toast('Ошибка')}$('#up').value=''}
async function loadSet(){
 try{const s=await(await api('/api/state')).json();
  $('#s_rot').value=s.rotmode==4?'auto':String(s.rotmode);$('#s_rinv').value=String(s.rinv);$('#s_wmode').value=String(s.wmode);
  $('#s_ssid').value=s.home||'';$('#s_ble').value=String(s.ble);$('#s_blesec').value=String(s.blesec);
  $('#s_night').value=String(s.night);$('#s_nstart').value=s.nstart;$('#s_nend').value=s.nend;$('#s_nbright').value=s.nbright;
  $('#s_dimsec').value=s.dimsec;$('#s_dbright').value=s.dbright;
  $('#sinfo').textContent='Bluetooth: '+s.blename+' · IP: '+s.ip+' · прошивка '+s.fw+' · свободно ОЗУ '+Math.round(s.heap/1024)+' КБ'+(s.uf?'':' · Unicode-шрифт не прошит')+(s.hour>=0?' · час '+s.hour:'');
 }catch(e){toast('Нет связи')}
}
async function saveSet(){
 let kv='rot='+$('#s_rot').value+'\nrinv='+$('#s_rinv').value+'\nwmode='+$('#s_wmode').value+'\nble='+$('#s_ble').value+'\nblesec='+$('#s_blesec').value+'\n';
 kv+='night='+$('#s_night').value+'\n';
 if($('#s_nstart').value!=='')kv+='nstart='+$('#s_nstart').value+'\n';
 if($('#s_nend').value!=='')kv+='nend='+$('#s_nend').value+'\n';
 if($('#s_nbright').value!=='')kv+='nbright='+$('#s_nbright').value+'\n';
 if($('#s_dimsec').value!=='')kv+='dimsec='+$('#s_dimsec').value+'\n';
 if($('#s_dbright').value!=='')kv+='dbright='+$('#s_dbright').value+'\n';
 if($('#s_ssid').value)kv+='ssid='+$('#s_ssid').value+'\n';
 if($('#s_wpass').value)kv+='wpass='+$('#s_wpass').value+'\n';
 try{await fetch('/api/set',{method:'POST',headers:{'Content-Type':'text/plain; charset=utf-8'},body:kv});toast('Сохранено (при смене Wi‑Fi связь прервётся)')}catch(e){toast('Связь прервана — это нормально при смене Wi‑Fi')}
}
async function ota(){
 const f=$('#fw').files[0];if(!f)return;
 if(!confirm('Обновить прошивку файлом '+f.name+' ('+fmt(f.size)+')?\nУстройство перезагрузится.')){$('#fw').value='';return}
 const fd=new FormData();fd.append('firmware',f,f.name);
 $('#otast').textContent='Отправляю… не выключайте устройство';
 try{const r=await fetch('/api/ota',{method:'POST',body:fd});$('#otast').textContent=r.ok?'Готово! Устройство перезагружается…':'Не удалось: HTTP '+r.status}
 catch(e){$('#otast').textContent='Устройство перезагружается (связь прервалась — так и должно быть)'}
 $('#fw').value='';
}
async function act(a){try{await fetch('/api/set?act='+a);toast('Готово')}catch(e){toast('Ошибка')}}
setInterval(()=>{if($('#remote').classList.contains('on'))state()},600);
setInterval(()=>{if(!$('#remote').classList.contains('on'))state()},3000);
state();loadNotes();
</script></body></html>)HTML";
