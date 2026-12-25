export const names = ['绿 C','蓝 B','紫 A','金 S','红 Z'];
export const fmt = n => n == null ? '—' : n.toLocaleString('en-US',{maximumFractionDigits:2});
const clean = s => String(s??'').normalize('NFKC').replace(/\s+/g,'').replaceAll('萬','万');
export function money(s,decimal=false){
  const v=clean(s).replace(/^(本局投入|参考估值|¥)[:：]?/,'');
  if(!/^(?:\d+|\d{1,3}(?:,\d{3})+)(?:\.\d{1,4})?万?$/.test(v)) return null;
  const n=Number(v.replace(/[,万]/g,''))*(v.endsWith('万')?10000:1);
  if(n>2147483647 || (!decimal&&Math.abs(n-Math.round(n))>1e-6)) return null;
  return decimal?n:Math.round(n);
}
export function range(s) {
  const parts=clean(s).replace(/^参考估值:?/,'').split(/[-~〜—–−至到]+/);
  if(parts.length!==2)return [];
  if(/^\d{1,4}(\.\d+)?$/.test(parts[0])&&parts[1].endsWith('万'))parts[0]+='万';
  const [lo,hi]=parts.map(x=>money(x));
  return lo!=null&&hi!=null&&lo<=hi&&hi>0?[lo,hi]:[];
}
export function grade(raw){
  const t=clean(raw);
  if(!t) return ['','尚未识别'];
  if(/恰好|平均单件|平均价值/.test(t))return ['T0','先配同组件数，仅算对应藏品'];
  if(/单格|均价|平均占格|每格|每个格/.test(t))return ['T0','核对范围与占格，再评估抢拍费'];
  if(/总价|完整信息/.test(t))return ['T0','优先核对范围，避免重复相加'];
  if(/品质.{0,2}(轮廓|品类)|全部藏品的品质|[ASZ]级|最高价值|占格最多|最多占格/.test(t))return ['T1','结合已有线索缩小范围'];
  if(/轮廓|品类/.test(t))return ['T2','仅缺这一项时再考虑'];
  return ['待核','核对原文后再决定'];
}
export function budget({lo,hi,cost,fee=0,extra=0,price,step,balance}){
  if([lo,cost,fee,extra].some(n=>n==null||!Number.isFinite(n)||n<0)||lo===0||hi!=null&&hi<lo)return null;
  const line=lo-cost-fee-extra;
  const cap=Math.max(0,Math.floor(line*9/10));
  const usable=Math.min(cap,balance??Infinity);
  const next=price!=null&&step>0?price+step:null;
  const stop=usable===0||(price!=null&&price>=usable)||(next!=null&&next>usable);
  return {line,cap,usable,next,stop,net:next!=null?line-next:null};
}
export function settle(value,spend,paid){
  if(value==null||spend==null)return {};
  return {won:value-spend,miss:paid==null?null:Math.floor(Math.max(spend-value,0)/4)-paid};
}
export function clueKey(s){return clean(s).toUpperCase().replace(/[，,、。:：;；!！?？「」～]/g,'')}
export function addClue(book,text,round,source){
  const key=clueKey(text);
  if(!key||book.some(e=>clueKey(e.text)===key))return false;
  book.push({text:text.trim(),round,source});return true;
}
// 严格匹配统计对象和单位。局部结果独立展示，不自动累加。
export function matches(book){
  const facts=new Map(),out=[];
  for(const item of book){
    const t=clean(item.text).replace(/[,，、。]/g,'').replace(/其(?=平均)/,'').replace(/所有|全部/g,'');
    const m=t.match(/^(.+?)(?:的)?(平均单件价值|平均占格价值|每格均价|单格均价|总件数|总数量|总占格数|总格数|总占格|件数|占格数)(?:为|是|=|:)?(\d+(?:\.\d+)?)(?:格|件)?$/);
    if(!m) continue;
    const unit=/格/.test(m[2])?'格':'件';
    const scope=m[1].replace(/的$/,'').replace(/^(?:全箱|整箱)?藏品$/,'全箱')
      .replace(/^(?:占格恰好为)?(\d+)格(?:的)?藏品$/,'$1格')
      .replace(/^(.*(?:级|类))藏品$/,'$1');
    const k=scope+unit, f=facts.get(k)??{scope,unit};
    const attr=/均/.test(m[2])?'avg':'count';
    if(f[attr]!=null&&f[attr]!==+m[3])f.conflict=true;
    f[attr]=+m[3];facts.set(k,f);
  }
  for(const f of facts.values()){
    if(f.conflict)out.push(f.scope+' 的线索有冲突，请复核');
    else if(f.avg>0&&f.count>0&&Number.isInteger(f.count)&&f.count<=120)
      out.push(f.scope+' · '+fmt(f.avg)+' × '+f.count+f.unit+' ≈ '+fmt(Math.round(f.avg*f.count)));
    else if(f.avg>0)out.push(f.scope+' · 补同组'+f.unit+'数可核算');
  }
  return out;
}
export function pendingCost(early,cost){
  if(early.actor!=='我发起'||early.included)return 0;
  if(cost==null||early.before==null||early.amount==null)return null;
  return cost>=early.before+early.amount?0:early.amount;
}
