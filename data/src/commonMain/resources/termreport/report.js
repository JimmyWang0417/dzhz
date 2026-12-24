function countUp(el){var to=+el.dataset.count,from=+(el.dataset.from||0),t0=null;
// 跟着所在那块的入场延迟起跳：揭晓的数字等它浮上来再滚
var r=el.closest&&el.closest('.r'),wait=r?parseFloat(r.style.transitionDelay)||0:0;
function step(t){if(document.body.classList.contains('frozen')){el.textContent=to;return;}
if(!t0)t0=t;var p=Math.min(1,(t-t0)/900);el.textContent=Math.round(from+(to-from)*(1-Math.pow(1-p,3)));if(p<1)requestAnimationFrame(step);}
setTimeout(function(){requestAnimationFrame(step);},wait);}
var secs=Array.prototype.slice.call(document.querySelectorAll('section'));
var pfill=document.getElementById('pfill');
var drawer=document.getElementById('drawer'),dlist=document.getElementById('dlist'),cur=0;
function setActive(i){cur=i;var total=secs.length||1;
if(pfill)pfill.style.width=((i+1)/total*100)+'%';
document.body.classList.toggle('last',i===total-1);
if(dlist){Array.prototype.forEach.call(dlist.children,function(b,j){b.classList.toggle('cur',j===i);});}}
var calm=window.matchMedia&&matchMedia('(prefers-reduced-motion: reduce)').matches;
// 原生触感（App 注入 DzHaptic）；网页单独打开时没有就算了
function buzz(){try{if(window.DzHaptic)DzHaptic.tick();}catch(e){}}
function confetti(sec){
  if(calm||document.body.classList.contains('frozen'))return;
  var st=getComputedStyle(sec),a=st.getPropertyValue('--a').trim()||'#FDE68A';
  var pz=sec.querySelector('.pz'),c1=pz?getComputedStyle(pz).getPropertyValue('--c1').trim():a,c2=pz?getComputedStyle(pz).getPropertyValue('--c2').trim():'#fff';
  var cols=[a,c1,c2,'#ffffff','#FDE68A'],box=document.createElement('div');box.className='cf';
  for(var k=0;k<42;k++){var p=document.createElement('i');
    p.style.background=cols[k%cols.length];
    p.style.setProperty('--dx',Math.round((Math.random()-.5)*380)+'px');
    p.style.setProperty('--dy',-Math.round(160+Math.random()*280)+'px');
    p.style.setProperty('--r',Math.round(Math.random()*720-360)+'deg');
    p.style.animationDelay=(Math.random()*.15).toFixed(2)+'s';box.appendChild(p);}
  sec.appendChild(box);setTimeout(function(){box.remove();},2800);}
// 大数字落定（或海报称号盖下来）的那一刻：震一下；高光页再撒彩带
function landing(s){
  if(calm)return;
  var rv=s.querySelector('.rv'),at=s.id==='poster-slide'?1300:(rv?(parseFloat(getComputedStyle(rv).getPropertyValue('--land'))||600):-1);
  if(at<0&&!s.dataset.celebrate)return;
  var gen=exportGen;
  // 导出期间（或导出过后）作废：不然导出完回到页面时，几秒前排下的震动和彩带会突然冒出来
  setTimeout(function(){if(gen!==exportGen||document.body.classList.contains('frozen'))return;buzz();if(s.dataset.celebrate)confetti(s);},Math.max(at,500));}
var exportGen=0,exportFrom=null;
var io=new IntersectionObserver(function(es){es.forEach(function(e){if(!e.isIntersecting)return;var s=e.target;
var i=secs.indexOf(s);if(i>=0)setActive(i);
if(s.classList.contains('on'))return;
s.classList.add('on');s.querySelectorAll('[data-count]').forEach(countUp);landing(s);});},{threshold:0.4});
// 开场序幕放完（或被跳过）才开始逐页入场，封面不在幕布后面白白播掉
var intro=document.getElementById('intro'),started=false;
function start(){if(started)return;started=true;secs.forEach(function(s){io.observe(s);});}
function endIntro(){if(!intro||intro.classList.contains('out')){start();return;}intro.classList.add('out');start();setTimeout(function(){intro.style.display='none';},1000);}
window.__skipIntro=endIntro;
if(!intro||calm||getComputedStyle(intro).display==='none'){start();}
else{intro.onclick=endIntro;
  setTimeout(function(){var n=intro.querySelector('[data-count]');if(n&&!document.body.classList.contains('frozen'))countUp(n);},1350);
  setTimeout(function(){buzz();},2050);
  setTimeout(endIntro,3300);}
secs.forEach(function(s,i){
if(dlist){var b=document.createElement('button');b.type='button';b.className='ditem';
var em=document.createElement('em');em.textContent=String(i+1);var sp=document.createElement('span');sp.textContent=s.dataset.toc||('第'+(i+1)+'页');b.appendChild(em);b.appendChild(sp);
b.onclick=function(){setDrawer(false);s.scrollIntoView({behavior:'smooth'});};
dlist.appendChild(b);}});
if(secs.length)setActive(0);
var dclose=document.getElementById('dclose');
var deck=document.getElementById('deck');
function setDrawer(open){
  if(!drawer||drawer.classList.contains('open')===open)return;
  if(open){
    drawer.classList.add('open');
    drawer.setAttribute('aria-hidden','false');
    var first=(dlist&&dlist.querySelector('button'))||dclose;
    if(first)first.focus();
  }
  if(deck)deck.toggleAttribute('inert',open);
  if(!open){
    drawer.classList.remove('open');
    drawer.setAttribute('aria-hidden','true');
  }
}
if(dclose&&drawer)dclose.onclick=function(){setDrawer(false);};
if(drawer)drawer.onclick=function(e){if(e.target===drawer)setDrawer(false);};
document.addEventListener('keydown',function(e){
  if(drawer&&drawer.classList.contains('open')){
    if(e.key==='Escape'){e.preventDefault();setDrawer(false);return;}
    if(e.key!=='Tab')return;
    var buttons=drawer.querySelectorAll('button:not([disabled])');
    if(!buttons.length)return;
    var first=buttons[0],last=buttons[buttons.length-1],active=document.activeElement;
    if(!drawer.contains(active)||(e.shiftKey?active===first:active===last)){
      e.preventDefault();
      (e.shiftKey?last:first).focus();
    }
    return;
  }
  function visibleIndex(){
    var best=cur,bestArea=-1,vh=window.innerHeight||1;
    for(var i=0;i<secs.length;i++){
      var r=secs[i].getBoundingClientRect();
      var area=Math.max(0,Math.min(r.bottom,vh)-Math.max(r.top,0));
      if(area>bestArea){bestArea=area;best=i;}
    }
    return best;
  }
  var isInteractive=e.target&&e.target.closest&&e.target.closest('button,a,input,textarea,select,[role="button"],[contenteditable]');
  var inDeck=deck&&e.target&&deck.contains(e.target);
  var idx=visibleIndex();
  var rect=secs[idx]?secs[idx].getBoundingClientRect():null;
  if(e.key==='ArrowDown'||e.key==='PageDown'||(e.key===' '&&!isInteractive)){
    if(rect&&rect.bottom>window.innerHeight+2){
      if(!inDeck&&deck){e.preventDefault();deck.scrollBy({top:e.key==='ArrowDown'?120:Math.max(120,Math.round(window.innerHeight*0.8)),behavior:'smooth'});}
      return;
    }
    if(idx<secs.length-1){e.preventDefault();secs[idx+1].scrollIntoView({behavior:'smooth'});}
  }else if(e.key==='ArrowUp'||e.key==='PageUp'){
    if(rect&&rect.top<-2){
      if(!inDeck&&deck){e.preventDefault();deck.scrollBy({top:-(e.key==='ArrowUp'?120:Math.max(120,Math.round(window.innerHeight*0.8))),behavior:'smooth'});}
      return;
    }
    if(idx>0){e.preventDefault();secs[idx-1].scrollIntoView({behavior:'smooth'});}
  }
});
window.__setShareMode=function(on){if(on)endIntro();document.body.classList.toggle('sharing',!!on);setDrawer(false);};
// 章节目录：原生顶栏的「目录」按钮打开（页面上不再常驻页码胶囊）
window.__openToc=function(){setDrawer(true);};
var tocbtn=document.getElementById('tocbtn');if(tocbtn)tocbtn.onclick=function(){setDrawer(true);};
// 长页面一屏装不下：导出时按屏分几张截。截图底部会压一条品牌条（[cover] 像素高），
// 所以每次往下滚的步长要扣掉它：交界处被品牌条盖住的那截，下一张从它开始，不会丢字
function partStep(cover){var vh=window.innerHeight||1;return Math.max(vh*0.5,vh-(+cover||0));}
// 第 i 页要截几张
window.__slideParts=function(i,cover){var s=secs[i];if(!s)return 0;var vh=window.innerHeight||1,over=s.scrollHeight-4-vh;
  return over<=0?1:1+Math.ceil(over/partStep(cover));};
// 定格第 i 页并滚到它的第 k 张（最后一张贴着页底）
window.__showSlidePart=function(i,k,cover){if(!window.__showSlide(i))return false;var s=secs[i],vh=window.innerHeight||1;
  if(k>0&&deck){var top=s.getBoundingClientRect().top+deck.scrollTop;deck.scrollTop=top+Math.min(k*partStep(cover),Math.max(0,s.scrollHeight-vh));}
  return true;};
// 一键导出：逐页截图前把第 i 页立即放到视口、数字直接到终值、动画定格到结束的样子
// 季节页一屏放不下（屏幕矮、安全区大）时，从最次要的开始藏，直到放下：时间线按 data-prio 从小往大（同级先藏靠后的，至少留一条），
// 再藏数据格。季节字、校园那件事、引文不动。导出截图用同一份页面，也就只截一张
function fitSlides(){var vh=window.innerHeight||1;
  document.querySelectorAll('section[data-fit]').forEach(function(s){
    s.querySelectorAll('[data-fitout]').forEach(function(e){e.style.display='';e.removeAttribute('data-fitout');});
    if(s.offsetHeight<=vh+2)return;
    var li=[].slice.call(s.querySelectorAll('.yr-ev li')).map(function(e,i){return {e:e,p:+(e.getAttribute('data-prio')||0),i:i};});
    li.sort(function(a,b){return a.p-b.p||b.i-a.i;});
    var q=li.slice(0,Math.max(0,li.length-1)).map(function(x){return x.e;});
    var f=s.querySelector('.tiles');if(f)q.push(f.closest('.r')||f);
    for(var i=0;i<q.length&&s.offsetHeight>vh+2;i++){q[i].style.display='none';q[i].setAttribute('data-fitout','1');}
  });}
fitSlides();window.addEventListener('load',fitSlides);
var fitTimer;window.addEventListener('resize',function(){clearTimeout(fitTimer);fitTimer=setTimeout(fitSlides,150);});
window.__slideCount=function(){return secs.length;};
window.__showSlide=function(i){var s=secs[i];if(!s)return false;
  endIntro();exportGen++;if(exportFrom===null)exportFrom=cur;document.body.classList.add('frozen');
  // #deck 设了平滑滚动，'auto' 也会滑过去；导出要立即到位
  s.scrollIntoView({behavior:'instant'});setActive(i);
  s.classList.add('on');s.querySelectorAll('[data-count]').forEach(function(el){el.textContent=el.dataset.count;});
  return true;};
// 导出完：解除定格，回到导出前看的那一页
window.__endExport=function(){var back=exportFrom;exportFrom=null;
  if(back!==null&&secs[back]){secs[back].scrollIntoView({behavior:'instant'});setActive(back);}
  document.body.classList.remove('frozen');};
// 分享打码：钱（¥ 数字）和「GPA 数字」在文字里出现的地方，加载时统一包成可打码的片段；大字 GPA 等已在生成时标好
(function(){var re=/(¥\s?\d[\d,]*(?:\.\d+)?)|(GPA\s*)(\d\.\d{2})/g,has=/¥\s?\d|GPA\s*\d\.\d{2}/;
  var w=document.createTreeWalker(document.getElementById('deck')||document.body,NodeFilter.SHOW_TEXT,null),nodes=[],n;
  // SVG 里的文字不能塞 HTML 的 span（会整段不显示）：图表里要打码的数字生成时已经标了 sens
  while((n=w.nextNode()))if(has.test(n.nodeValue)&&!(n.parentNode&&n.parentNode.closest&&n.parentNode.closest('svg')))nodes.push(n);
  nodes.forEach(function(t){re.lastIndex=0;var f=document.createDocumentFragment(),s=t.nodeValue,last=0,m;
    while((m=re.exec(s))){f.appendChild(document.createTextNode(s.slice(last,m.index)));
      if(m[1]){var a=document.createElement('span');a.className='sens';a.textContent=m[1];f.appendChild(a);}
      else{f.appendChild(document.createTextNode(m[2]));var b=document.createElement('span');b.className='sens';b.textContent=m[3];f.appendChild(b);}
      last=re.lastIndex;}
    f.appendChild(document.createTextNode(s.slice(last)));t.parentNode.replaceChild(f,t);});})();
window.__setPrivate=function(on){document.body.classList.toggle('private',!!on);};
window.__scrollToPoster=function(){var p=document.getElementById('poster-slide');if(p){p.scrollIntoView({behavior:'smooth'});return true;}return false;};
