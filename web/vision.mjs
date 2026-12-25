// Coordinates are anchored to the height of a 1280 × 589 game viewport.
export const regions = {
  round:[506,15,592,53],board:[260,128,706,501],valuation:[365,91,601,117],cost:[843,87,1020,116],
  clues:[850,128,1100,486],price:[958,145,1049,174],step:[874,411,978,445],leader:[997,528,1095,561],early:[470,540,553,567]
};
export function geometry(w,h){
  const x=v=>Math.round(w/2+(v-640)*h/589),y=v=>Math.round(v*h/589);
  const rect=([a,b,c,d])=>[x(a),y(b),x(c)-x(a),y(d)-y(b)];
  return {x,y,rect};
}
function color(r,g,b){
  const h=Math.max(r,g,b),delta=h-Math.min(r,g,b);
  if(h<42||delta<16||delta*5<h)return -1;
  const angle=h===r?(360+Math.trunc(60*(g-b)/delta))%360:h===g?120+Math.trunc(60*(b-r)/delta):240+Math.trunc(60*(r-g)/delta);
  if(angle<20||angle>=335)return 4;
  if(angle<=65)return 3;
  if(angle>=76&&angle<=166)return 0;
  if(angle>=180&&angle<=249)return 1;
  if(angle>=250&&angle<=319)return 2;
  return -1;
}
export function inspect(frame) {
  const {width:w,height:h}=frame;
  const {x,y,rect}=geometry(w,h);
  const data=frame.getContext('2d',{willReadFrequently:true}).getImageData(0,0,w,h).data;
  const index=(a,b)=>4*(x(a)+y(b)*w);
  function light(a,b){const p=index(a,b);return (data[p]+data[p+1]+data[p+2])/3}
  let sides=0,buttons=0;
  for(let i=150;i<=470;i+=10)if(light(255,i)>71&&light(711,i)>71)sides++;
  for(let i=760;i<=1080;i+=10)for(let j=397;j<=405;j++)if(light(i,j)>135){buttons++;break}
  const valid=w/h>=1.6&&w/h<=3.5&&sides>=20&&light(332,101)-light(380,82)>=45;
  const final=buttons>=25;
  const checked=[0,1,2].map(i=>{
    let green=0;
    for(let a=1034;a<1096;a+=2)for(let b=166+i*119;b<244+i*119;b+=2){
      const p=index(a,b);
      if(data[p+1]>130&&data[p+1]>data[p]+38&&data[p+1]>data[p+2]+32)green++;
    }
    return !final&&green>85;
  });
  const counts=[0,0,0,0,0],cells=[];
  const [left,top,bw,bh]=rect(regions.board);
  if(valid)for(let row=0;row<10;row++)for(let col=0;col<12;col++){
    const votes=[0,0,0,0,0];
    function vote(px,py){
      const offset=4*(px+py*w),i=color(data[offset],data[offset+1],data[offset+2]);
      if(i>=0)votes[i]++;
    }
    const [l,r]=[.15,.85].map(f=>Math.round(left+(col+f)*bw/12));
    const [t,b]=[.15,.85].map(f=>Math.round(top+(row+f)*bh/10));
    for(let i=l;i<=r;i++){vote(i,t);vote(i,b)}
    for(let i=t+1;i<b;i++){vote(l,i);vote(r,i)}
    const best=Math.max(...votes);
    const type=best>=Math.max(3,Math.floor((r-l+b-t)/5))&&votes.filter(n=>n===best).length===1?votes.indexOf(best):-1;
    cells.push(type);if(type>=0)counts[type]++;
  }
  return {valid,final,checked,counts,cells};
}
export function crops(frame,final){
  const {rect}=geometry(frame.width,frame.height);
  const out={};
  for(const key of ['valuation','cost','clues',...(final?['price','step','leader']:['early','round'])]){
    const [x,y,w,h]=rect(regions[key]);
    const canvas=document.createElement('canvas');
    canvas.width=w;canvas.height=h;
    if(key!=='clues'||!final)canvas.getContext('2d').drawImage(frame,x,y,w,h,0,0,w,h);
    out[key]=canvas;
  }
  return out;
}
