import {names,fmt,money,range,grade,budget,settle,clueKey,addClue,matches,pendingCost} from './rules.mjs';
import {geometry,regions,inspect,crops} from './vision.mjs';
import {recognize,dispose} from './ocr/index.js';

const $=id=>document.getElementById(id);
const text=(id,value)=>$(id).textContent=value;
const write=(id,n)=>$(id).value=n==null?'':fmt(n);
const read=id=>money($(id).value);
const show=(id,ok)=>$(id).hidden=!ok;
const message=s=>{text('message',s);show('message',!!s)};
const el=(tag,content,cls='')=>{const e=document.createElement(tag);e.className=cls;e.textContent=content;return e};
const action=(name,fn)=>{const b=el('button',name);b.onclick=fn;return b};
const frame=$('frame'),video=$('video'),preview=$('preview'),overlay=$('overlay');
const raw=document.createElement('canvas');
let book=[],seen=new Set(),early={},fee=0,round=0,priorCost=null,candidates=[],state=null;
let stream=null,pip=null,busy=false,token=0,area=null,editing=false,source='',trial=false;
let inputIds=['lo','hi','cost','price','step','balance'];
const pause=()=>{$('auto').checked=false};
function tabs(id){
  document.querySelectorAll('[data-tab]').forEach(b=>{b.classList.toggle('active',id===b.dataset.tab);show(b.dataset.tab,id===b.dataset.tab)});
  if(id==='review'&&!$('paid').value&&read('cost')!=null)write('paid',read('cost')+fee+(pendingCost(early,read('cost'))??0));
}
document.querySelectorAll('[data-tab]').forEach(b=>b.onclick=()=>tabs(b.dataset.tab));
document.querySelectorAll('[data-fee]').forEach(b=>b.onclick=()=>{
  document.querySelector('.rooms .active').classList.remove('active');b.classList.add('active');
  fee=+b.dataset.fee;text('feeLabel','入场费 '+fmt(fee));update();
});
function values(){
  const nums=Object.fromEntries(inputIds.map(id=>[id,read(id)]));
  const extra=pendingCost(early,nums.cost);
  if(inputIds.some(id=>$(id).value.trim()&&nums[id]==null))return {...nums,lo:null};
  return {...nums,fee,extra};
}
function update(){
  const v=values(),b=budget(v);
  text('line',fmt(b?.line));text('cap',fmt(b?.usable));
  text('margin',b&&b.usable<b.cap?'受余额限制':'预留 10%');
  let hint='等待翻牌或点击识盘，也可手动填写估值与投入。';
  if(b){
    if(b.stop)hint='停手 · '+(b.usable===0?'下限扣费后没有出价空间。':b.next!=null?'下一口 '+fmt(b.next)+'，超出建议上限。':'当前价已到建议上限。');
    else if(b.next!=null)hint='下一口 '+fmt(b.next)+' · 按下限净余 '+fmt(b.net)+'。已领先无需追价。';
    else if(v.price!=null)hint='可加空间 '+fmt(b.usable-v.price)+' · 已领先时无需加价，注意最低加价。';
    else hint='按下限减全部费用，再留一成。上限仅供参考，核对最低可出价。';
    if(state?.leading)hint='已领先 · 无需加价。'+(b.next!=null?'再加一口为 '+fmt(b.next)+(b.next>b.usable?'，超出上限。':'。'):'');
  }else if(v.lo!=null||$('hi').value||$('lo').value||state?.counts.some(Boolean))hint='请核对估值区间、投入和金额格式。未读全时不报价。';
  text('hint',hint);$('hint').classList.toggle('stop',!!b?.stop);
  const amount=read('early'),recorded=!!early.actor;
  text('earlyState',early.actor||'未发起');show('undo',recorded);
  show('includedLabel',early.actor==='我发起');
  $('included').checked=!!early.included;
  $('early').disabled=recorded;$('mine').disabled=recorded||!amount;$('theirs').disabled=recorded;
  const after=amount>0?budget({...v,extra:amount}):null;
  let note='填写抢拍费可试算发起后的出价空间。';
  if(early.actor==='他人发起')note='由他人付费，已锁定本局抢拍。';
  else if(recorded)note='已记录 '+fmt(early.amount)+' · '+(early.included?'屏显投入已包含这笔费用。':v.extra==null?'请核对费用是否已计入。':'暂时另扣，屏显投入更新后复核。');
  else if(state?.final)note='已进入最终拍卖。可以补记发起者及实际费用。';
  else if(after)note='若现在发起，建议最高价降至 '+fmt(after.usable)+'。先确认信息优势、起拍价和可用余额。';
  else if(amount===0)note='当前未开放抢拍。第 2 回合共享线索公示后再看。';
  text('earlyTip',note);
  if(pip&&!pip.closed){
    const d=pip.document;d.getElementById('ceiling').textContent=fmt(b?.usable);
    d.getElementById('meta').textContent=$('source').textContent+' · '+$('round').value+' · '+$('stamp').textContent;
    d.getElementById('tip').textContent=hint;
    d.getElementById('facts').textContent='保本 '+fmt(b?.line)+'  /  已知 '+book.length+' 条  /  '+(early.actor||'未抢拍');
  }
}
function clearReadings(){
  ['lo','hi','cost','price','step'].forEach(id=>write(id,null));
  if(!early.actor)write('early',null);
  text('stamp','');candidates=[];state=null;colors();drawBook();update();
}
function clearRound(){
  book=[];seen.clear();early={};priorCost=null;round=0;
  $('clueText').value='';$('round').selectedIndex=0;
  ['early','avg','qty','step','balance','paid','spent','real'].forEach(id=>write(id,null));
  average();review();clearReadings();
}
function colors(){
  $('colors').replaceChildren(...names.map((name,i)=>{
    const div=el('div',''),icon=el('i','');icon.style.setProperty('--color',['#6ddb9d','#719bff','#c18aff','#ffcb5b','#ff706d'][i]);
    div.append(icon,name,el('b',state?.counts[i]??'—'));return div;
  }));
  show('warning',state?.counts[2]>=4);
}
function record(actor){
  const amount=read('early');
  if(actor==='我发起'&&!amount)return;
  early={actor,before:read('cost'),amount:actor==='我发起'?amount:0,included:false};
  pause();update();
}
$('mine').onclick=()=>record('我发起');
$('theirs').onclick=()=>record('他人发起');
$('undo').onclick=()=>{early={};update()};
$('included').onchange=()=>{early.included=$('included').checked;if(!early.included)early.before=read('cost');update()};
for(const id of [...inputIds,'early']){
  $(id).onfocus=pause;$(id).oninput=()=>{text('stamp','手动');update()};
  $(id).onblur=()=>{const n=read(id);if(n!=null)write(id,n)};
}
$('round').onchange=()=>{round=$('round').selectedIndex+1;pause();update()};
function drawBook(){
  text('count','已知 '+book.length);
  $('candidates').replaceChildren();$('book').replaceChildren();
  candidates.forEach((t,i)=>{
    if(!t||state?.checked[i])return;
    const [rank,desc]=grade(t),row=el('div','','row'),content=el('div',t);
    content.append(el('small',desc));
    const mark=action('已获得',()=>{
      if(/[?？]/.test(t)){$('clueText').value=t;$('clueText').focus();$('clueText').select();return}
      addClue(book,t,$('round').value,'确认');drawBook();update();
    });
    mark.disabled=book.some(e=>clueKey(e.text)===clueKey(t));
    row.append(el('span',(i+1)+' · '+rank,rank.toLowerCase()),content,mark);
    $('candidates').append(row);
  });
  book.forEach((e,i)=>{
    const row=el('div','','row');
    row.append(el('span',e.round+' · '+e.source,'t0'),el('div',e.text),
      action('改',()=>{
        const changed=prompt('校正已知线索',e.text)?.trim();
        if(!changed||/[?？]/.test(changed)||book.some((x,j)=>j!==i&&clueKey(changed)===clueKey(x.text)))return;
        e.text=changed;e.source='校正';drawBook();update();
      }),action('删',()=>{book.splice(i,1);drawBook();update()}));
    $('book').append(row);
  });
  $('insights').replaceChildren(...matches(book).map(s=>el('div',s)));
}
$('add').onclick=()=>{
  const t=$('clueText').value.trim();
  if(!t||/[?？]/.test(t))return $('clueText').focus();
  addClue(book,t,$('round').value,'手录');$('clueText').value='';drawBook();update();
};
$('clueText').onkeydown=e=>{if(e.key==='Enter'&&!e.isComposing)$('add').click()};
function average(){
  const all=!$('mode').selectedIndex,n=read('qty'),v=money($('avg').value,true);
  const total=v>0&&n>=1&&n<=120?Math.round(n*v):null;
  $('apply').disabled=!all||!total||total>2147483647;
  text('total',fmt(total));$('qty').placeholder=all?'实际总占格':'同组件数';
  text('avgTip',all?'120 是棋盘容量。请用实际总占格，不能直接用显色格数。':'结果只属于该组，不能替代全箱价值，也不要与已有估值相加。');
  return total;
}
for(const id of ['mode','qty','avg'])$(id).oninput=average;
$('apply').onclick=()=>{pause();const n=average();if($('apply').disabled)return;write('lo',n);write('hi',n);text('stamp','均价试算');update()};
function review(){
  const result=settle(read('real'),read('spent'),read('paid'));
  text('won',fmt(result.won));text('miss',fmt(result.miss));
}
for(const id of ['real','spent','paid'])$(id).oninput=review;
$('reviewSample').onclick=()=>{write('real',1029950);write('spent',2312000);write('paid',62000);review()};
$('reviewClear').onclick=()=>{['real','spent','paid'].forEach(id=>write(id,null));review()};

function fit(){
  const w=raw.width,h=raw.height;if(!w||!h)return;
  const scale=Math.min(($('drop').clientWidth-2)/w,($('drop').clientHeight-2)/h);
  preview.style.width=w*scale+'px';preview.style.height=h*scale+'px';
}
new ResizeObserver(fit).observe($('drop'));
function box([x,y,w,h]){
  const div=el('div','','box');
  Object.assign(div.style,{left:x*100+'%',top:y*100+'%',width:w*100+'%',height:h*100+'%'});
  overlay.append(div);
}
function outlines(view){
  overlay.replaceChildren();
  if(!view)return;
  const [sx,sy,sw,sh]=area||[0,0,1,1];
  const {rect}=geometry(view.width,view.height);
  for(const key of ['valuation','cost',state?.final?'price':'clues']){
    const [x,y,w,h]=rect(regions[key]);
    box([sx+x*sw/view.width,sy+y*sh/view.height,w*sw/view.width,h*sh/view.height]);
  }
}
function grab(src){
  const w=src.videoWidth||src.naturalWidth||src.width,h=src.videoHeight||src.naturalHeight||src.height;
  if(!w||!h||w*h>42000000)throw Error('画面无效或过大，请选择完整游戏窗口。');
  raw.width=w;raw.height=h;raw.getContext('2d').drawImage(src,0,0);
  frame.width=w;frame.height=h;frame.getContext('2d').drawImage(raw,0,0);fit();
}
function viewport(){
  if(!area)return raw;
  const [x,y,w,h]=area.map((n,i)=>Math.round(n*(i%2?raw.height:raw.width)));
  const out=document.createElement('canvas');out.width=w;out.height=h;
  out.getContext('2d').drawImage(raw,x,y,w,h,0,0,w,h);return out;
}
function calibrate(on){
  editing=on;overlay.classList.toggle('edit',on);text('calibrate',on?'取消框选':'框选画面');
  show('video',stream&&!on);show('frame',!stream||on);
  if(on){
    pause();if(stream)grab(video);outlines(null);
    message('拖选完整游戏画面，去掉标题栏与黑边。请保留整张游戏界面。');
  }else message('');
}
$('calibrate').onclick=()=>calibrate(!editing);
let anchor;
function cursor(e){
  const r=overlay.getBoundingClientRect(),clamp=v=>Math.max(0,Math.min(1,v));
  return [clamp((e.clientX-r.left)/r.width),clamp((e.clientY-r.top)/r.height)];
}
function rectOf(e){
  const [a,b]=anchor,[x,y]=cursor(e);
  return [Math.min(a,x),Math.min(b,y),Math.abs(x-a),Math.abs(y-b)];
}
overlay.onpointerdown=e=>{if(editing){anchor=cursor(e);overlay.setPointerCapture(e.pointerId)}};
overlay.onpointermove=e=>{if(anchor&&editing){outlines(null);box(rectOf(e))}};
overlay.onpointerup=e=>{
  if(!anchor||!editing)return;
  const a=rectOf(e);anchor=null;
  if(a[2]<.15||a[3]<.15)return;
  area=a;calibrate(false);show('fit',true);scan();
};
$('fit').onclick=()=>{area=null;show('fit',false);calibrate(false);scan()};
function active(label){
  source=label;area=null;show('fit',false);calibrate(false);text('source',label||'未连接');
  document.body.classList.toggle('connected',!!label);
  show('preview',label);show('empty',!label);show('controls',label);
  show('disconnect',label);text('disconnect',stream?'停止共享':'关闭画面');
  show('demo',!label);show('loading',false);show('auto',!!stream);
  $('auto').parentElement.hidden=!stream;show('scan',!trial);show('calibrate',!trial);
  $('scan').disabled=false;outlines(null);fit();
}
function stop(){
  token++;busy=false;pause();trial=false;anchor=null;
  if(stream)stream.getTracks().forEach(t=>t.stop());
  stream=null;video.srcObject=null;frame.width=raw.width=1;
  active('');clearReadings();text('phase','等待识盘');dispose();
}
$('disconnect').onclick=()=>{const demo=trial;stop();if(demo)clearRound()};
$('reset').onclick=()=>{
  if((book.length||early.actor)&&!confirm('清空本局线索、读数和抢拍记录？'))return;
  if(!stream)stop();
  else{token++;busy=false;show('loading',false);$('scan').disabled=false;pause();outlines(null)}
  clearRound();text('phase','等待识盘');message('新一局已就绪，请核对场次。');
};
function ingest(readings,board){
  const [lo,hi]=range(readings.valuation),cost=money(readings.cost);
  const now=board.final?5:Number(readings.round)||0;
  const restart=(now===1&&(round>1||cost===0&&priorCost>0))||(round===5&&now>0&&now<5);
  if(restart)clearRound();
  if(now)round=now;
  $('round').selectedIndex=Math.max(0,round-1);
  if(cost!=null)priorCost=cost;
  state=board;state.leading=readings.leading;
  write('step',money(readings.step));
  if(early.actor==='我发起'&&pendingCost(early,cost)===0)early.included=true;
  write('lo',lo);write('hi',hi);write('cost',cost);write('price',money(readings.price));
  if(!early.actor)write('early',money(readings.early));
  candidates=board.final?[]:readings.clues;
  let unread=false;
  board.checked.forEach((mark,i)=>{
    if(!mark)return;
    const t=candidates[i];
    if(!t||/[?？]/.test(t)){unread=true;return}
    if(!seen.has(clueKey(t))){
      addClue(book,t,now?$('round').value:'本局','已购');seen.add(clueKey(t));
    }
  });
  text('phase',board.final?'最终拍卖':now?'第 '+now+' 回合':'线索阶段');
  text('stamp',new Date().toLocaleTimeString('zh-CN',{hour12:false}));
  message([restart?'已检测到新一局，上一局记录已清空。':'',unread?'已购卡未读清，请补录。':'',
    cost==null||lo==null&&board.counts.some(Boolean)?'有金额未读清，请手动校正。':''].filter(Boolean).join(' '));
  colors();drawBook();update();
}
async function scan(){
  if(!source||trial||busy||editing)return;
  const id=++token;
  busy=true;$('scan').disabled=true;message('');
  try{
    if(stream)grab(video);
    const view=viewport(),board=inspect(view);
    if(!board.valid){
      clearReadings();outlines(null);text('phase','未定位');
      message('未定位到拍卖界面。请等待游戏回到棋盘，或框选完整游戏画面。');return;
    }
    show('loading',true);text('phase','识别中…');
    const result=await recognize(crops(view,board.final),p=>{if(id===token)$('progress').style.width=p*100+'%'});
    if(id!==token)return;
    if(stream&&inputIds.includes(document.activeElement.id)) {text('phase','手动校正');return}
    ingest(result,board);outlines(view);
  }catch(e){
    if(id!==token)return;
    pause();clearReadings();message(e.message+' · 可手动输入金额。');text('phase','识别失败');
  }finally{
    if(id===token){busy=false;$('scan').disabled=false;show('loading',false)}
  }
}
$('scan').onclick=scan;
setInterval(()=>{if(stream&&$('auto').checked)scan()},3000);
$('auto').onchange=()=>{if($('auto').checked)scan()};
document.addEventListener('keydown',e=>{
  if(e.code==='Space'&&e.target===document.body&&!$('live').hidden){e.preventDefault();scan()}
  if(e.key==='Escape'&&editing)calibrate(false);
});
$('start').onclick=async()=>{
  if(!navigator.mediaDevices?.getDisplayMedia)return message('请在 HTTPS 或 localhost 下用桌面 Chrome / Edge 打开，或导入截图。');
  try{
    const share=await navigator.mediaDevices.getDisplayMedia({video:{displaySurface:'window',frameRate:{ideal:5}},audio:false});
    stop();stream=share;const session=token;
    share.getVideoTracks()[0].onended=()=>{if(stream===share)stop()};
    video.srcObject=share;await video.play();
    if(session!==token)return;
    grab(video);active('游戏窗口');$('auto').checked=true;scan();
  }catch(e){
    if(stream)stop();
    message(e.name==='NotAllowedError'?'未共享窗口，可重新选择或导入截图。':'无法读取窗口，请检查浏览器录屏权限。');
  }
};
async function loadFile(file){
  if(!file?.type.startsWith('image/'))return message('请选择 PNG、JPEG 或 WebP 截图。');
  tabs('live');if(trial)clearRound();stop();const id=token;
  try{
    const image=await createImageBitmap(file);
    try{if(id!==token)return;grab(image)}finally{image.close()}
    active('截图 · '+raw.width+' × '+raw.height);scan();
  }catch{message('无法打开截图，请检查图像格式和大小。')}
}
$('load').onclick=$('next').onclick=()=>$('file').click();
$('file').onchange=e=>{loadFile(e.target.files[0]);e.target.value=''};
document.addEventListener('paste',e=>{if(e.clipboardData?.files.length){e.preventDefault();loadFile(e.clipboardData.files[0])}});
document.addEventListener('dragover',e=>{e.preventDefault();$('drop').classList.add('drag')});
document.addEventListener('dragleave',()=>$('drop').classList.remove('drag'));
document.addEventListener('drop',e=>{e.preventDefault();$('drop').classList.remove('drag');loadFile(e.dataTransfer.files[0])});
$('demo').onclick=()=>{
  if((book.length||early.actor)&&!confirm('试用示例将清空本局记录。继续吗？'))return;
  stop();clearRound();trial=true;
  const sample=document.createElement('canvas');sample.width=1000;sample.height=500;
  const c=sample.getContext('2d');c.fillStyle='#101319';c.fillRect(0,0,1000,500);
  const palette=['#397859','#315596','#823dba','#c08a29','#a8393e'];
  const blocks=[[0,0,2,2,0],[2,0,3,2,2],[5,0,2,3,3],[9,0,3,3,0],[0,2,1,1,1],[3,3,2,3,1],[7,4,3,2,2],[1,7,2,1,0],[10,7,1,2,1]];
  const counts=[0,0,0,0,0];
  for(let i=0;i<120;i++){c.fillStyle='#21262d';c.fillRect(47+i%12*40,57+Math.floor(i/12)*40,37,37)}
  for(const [x,y,w,h,k] of blocks){c.fillStyle=palette[k];c.fillRect(47+x*40,57+y*40,w*40-3,h*40-3);counts[k]+=w*h}
  c.fillStyle='#d6ff45';c.font='bold 22px sans-serif';c.fillText('模拟数据   /   第 3 回合',570,95);
  c.fillStyle='white';c.font='bold 26px sans-serif';c.fillText('参考估值',570,175);c.fillText('113,900 – 4,613,750',570,216);
  c.fillText('本局投入     3,400',570,290);c.fillText('提前竞拍   20,000',570,357);
  grab(sample);active('示例 · 非实时');
  ingest({valuation:'113900~4613750',cost:'3400',round:3,early:'20000',clues:['所有占格恰好为2格的藏品，其平均单件价值为？','随机显示2件藏品的品质和轮廓','随机显示1件占格最多藏品的轮廓、品质和品类']},{counts,checked:[],final:false});
};
$('pip').onclick=async()=>{
  if(pip&&!pip.closed){pip.close();return}
  try{
    pip=window.documentPictureInPicture?await window.documentPictureInPicture.requestWindow({width:370,height:234}):window.open('','auctionMini','popup,width=370,height=230');
    if(!pip)throw Error();
    const d=pip.document;d.title='竞拍提示';
    d.body.innerHTML='<style>body{background:#17191c;color:#ddd;font:14px/1.6 system-ui;margin:15px}b{color:#d6ff45;font:bold 35px monospace;display:block;margin:8px 0}small{color:#aaa}button{float:right;background:#d6ff45;color:#202020;border:0;border-radius:6px;padding:6px;cursor:pointer}</style><button>识盘</button><small id="meta"></small><b id="ceiling"></b><div id="facts"></div><div id="tip"></div>';
    d.querySelector('button').onclick=scan;update();
  }catch{message('小窗未能打开，请允许弹窗或使用 Chrome / Edge。')}
};
window.addEventListener('pagehide',()=>{stop();pip?.close()});
colors();drawBook();update();
