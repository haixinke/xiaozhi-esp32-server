const HomeRules = (() => {
  // 横坐标是物品中心，纵坐标是落地位置，均为房间的相对尺寸。
  const entries = [
    [4,'草莓云朵床',.365,.239,.626,'被子里有草莓的味道。今晚睡这里！'],
    [14,'珍珠贝壳床',.36,.24,.62,'我的小贝壳，连做梦都能听见海浪。'],
    [5,'弯月夜灯',.167,.84,.586,'月亮落在我们家啦！'],
    [6,'胡萝卜抱枕',.17,.705,.74,'抱起来软软的，借我靠一会儿。'],
    [7,'小雏菊沙发',.302,.766,.64,'在这里窝一下午，好不好？'],
    [8,'蘑菇凳',.19,.165,.77,'猜猜这朵蘑菇还会不会长大？'],
    [9,'春日唱机',.213,.54,.545,'这首歌，送给一起搬家的你。'],
    [10,'郁金香花篮',.195,.13,.55,'闻闻看，是今天早上的春天。'],
    [11,'午后茶桌',.29,.47,.88,'给你留了一杯热乎乎的花茶。'],
    [12,'丝带小熊',.164,.81,.86,'小熊也想要一个抱抱！'],
    [15,'水草玻璃缸',.225,.22,.885,'嘘，水草在悄悄冒泡呢。']
  ];
  const items = Object.fromEntries(entries.map(([id,name,width,x,y,say]) =>
    [id,{id,name,width,x,y,say}]));
  const stock = kind => [7,10,12,8,kind==='fish'?14:4,5,6,9,11,15];
  const initial = kind => ({kind,owned:stock(kind).slice(0,4),boxes:[0,1,2],placed:[],night:false});
  function openBox(room,index) {
    if (!room.boxes.includes(index)) return room;
    const next = stock(room.kind)[room.owned.length];
    return {...room,owned:[...room.owned,next],boxes:room.boxes.filter(i=>i!==index)};
  }
  function reward(room) {
    if (room.boxes.length || room.owned.length===stock(room.kind).length) return room;
    return {...room,boxes:[1]};
  }
  const clamp=(v,min,max)=>Math.min(max,Math.max(min,v));
  function place(room,id,x,y) {
    if (!room.owned.includes(id)) return room;
    const item=items[id], margin=item.width/2+.01;
    const mirror=room.placed.find(p=>p.id===id)?.mirror??false;
    const point={id,x:clamp(x??item.x,margin,1-margin),y:clamp(y??item.y,.5,.968),mirror};
    return {...room,placed:[...room.placed.filter(p=>p.id!==id),point]};
  }
  const flip=(room,id)=>({...room,placed:room.placed.map(p=>p.id===id?{...p,mirror:!p.mirror}:p)});
  const remove=(room,id)=>({...room,placed:room.placed.filter(p=>p.id!==id)});
  function restore(raw,kind) {
    const fresh=initial(kind);
    try {
      const r=JSON.parse(raw), all=stock(kind);
      if (r.kind!==kind || ![r.owned,r.boxes,r.placed].every(Array.isArray) ||
          r.owned.length<4 || !r.owned.every((id,i)=>all[i]===id) ||
          r.boxes.length+r.owned.length>all.length ||
          new Set(r.boxes).size!==r.boxes.length || !r.boxes.every(i=>fresh.boxes.includes(i))) return fresh;
      return r.placed.reduce((next,p)=>{
        if(!Number.isFinite(p.x)||!Number.isFinite(p.y))return next;
        const result=place(next,p.id,p.x,p.y);
        return p.mirror?flip(result,p.id):result;
      },{...fresh,owned:r.owned,boxes:r.boxes,night:r.night===true});
    } catch { return fresh; }
  }
  return {items,stock,initial,openBox,reward,place,flip,remove,restore};
})();
if(typeof module!=='undefined') module.exports=HomeRules;
