import {test} from 'node:test';
import assert from 'node:assert/strict';
import {addClue, budget, grade, matches, money, pendingCost, range, settle} from '../web/rules.mjs';
import {geometry, inspect, regions} from '../web/vision.mjs';

test('parse full-width digits, separators, 0 cost and unknown value',()=>{
  assert.deepEqual(range('１１３，９００～１，５９７，２５０'),[113900,1597250]);
  assert.deepEqual(range('12.3 至 15.6万'),[123000,156000]);
  for(const s of ['0~0','12000','152?0~33000','1200~800','123~222~333']) assert.deepEqual(range(s),[]);
  assert.equal(money('0'),0);
  for(const s of ['','-20','1,2','本局投入','8?000'])assert.equal(money(s),null);
  assert.equal(budget({lo:113900,cost:null}),null);
});
test('fee, balance, minimum raise, missing inputs',()=>{
  const v={lo:113900,hi:1597250,cost:5400,price:80000,step:20000};
  assert.deepEqual(budget(v),{line:108500,cap:97650,usable:97650,next:100000,stop:true,net:8500});
  assert.equal(budget({...v,fee:50000}).cap,52650);
  assert.equal(budget({...v,fee:100000}).cap,7650);
  assert.equal(budget({...v,balance:0}).usable,0);
  assert.equal(budget({...v,lo:300}).cap,0);
  assert.equal(budget({...v,hi:5}),null);
});
test('charge an early bid once',()=>{
  const early={actor:'我发起',amount:30000,before:1700};
  assert.equal(pendingCost(early,1700),30000);
  assert.equal(pendingCost(early,31700),0);
  assert.equal(pendingCost({...early,actor:'他人发起'},1700),0);
  assert.equal(pendingCost({...early,included:true},31700),0);
});
test('same group clues can be paired across rounds but never counted twice',()=>{
  const book=[];
  for(const t of ['所有占格恰好为6格的藏品，其平均单件价值为1,500。','所有占格恰好为6格的藏品，其平均单件价值为1500'])addClue(book,t,1,'已购');
  assert.equal(book.length,1);
  addClue(book,'1格件数5',2,'手录');
  assert.ok(!matches(book).join('').includes('7,500'));
  addClue(book,'6格件数5',3,'手录');
  assert.ok(matches(book).join('').includes('7,500'));
  addClue(book,'全箱每格均价80601.96',3,'手录');
  addClue(book,'全箱总占格102',4,'手录');
  assert.ok(matches(book).join('').includes('8,221,400'));
  addClue(book,'全箱总占格100',4,'手录');
  assert.ok(matches(book).join('').includes('冲突'));
});
test('rank by scope',()=>{
  assert.equal(grade('平均单件价值')[0],'T0');
  assert.equal(grade('S级总价值')[0],'T0');
  assert.equal(grade('品质和轮廓')[0],'T1');
  assert.equal(grade('随机显示藏品轮廓')[0],'T2');
});
test('settled spending and losing bids',()=>{
  assert.deepEqual(settle(1029950,2312000,62000),{won:-1282050,miss:258512});
  assert.deepEqual(settle(50000,42000,800),{won:8000,miss:-800});
});
test('12 × 10 board: reject a dark frame, ignore the center icon, detect green check and purple cell',()=>{
  const data=new Uint8ClampedArray(1280*589*4);
  const f={width:1280,height:589,getContext:()=>({getImageData:()=>({data})})};
  assert.equal(inspect(f).valid,false);
  const dot=(x,y,r,g,b)=>data.set([r,g,b,255],4*(y*1280+x));
  for(let i=150;i<=470;i++){dot(255,i,120,120,120);dot(711,i,120,120,120)}
  dot(332,101,120,120,120);
  for(let x=260;x<297;x++)for(let y=128;y<165;y++)dot(x,y,86,34,135);
  for(let x=311;x<324;x++)for(let y=141;y<154;y++)dot(x,y,220,34,45);
  for(let x=1042;x<1091;x++)for(let y=301;y<346;y++)dot(x,y,60,195,45);
  const scan=inspect(f);
  assert.equal(scan.valid,true);
  assert.deepEqual(scan.checked,[false,true,false]);assert.deepEqual(scan.counts,[0,0,1,0,0]);
  assert.deepEqual(geometry(1280,589).rect(regions.board),[260,128,446,373]);
});
