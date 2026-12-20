(() => {
  const $=id=>document.getElementById(id);
  const {initial,restore,openBox,reward,items,stock,place,remove,flip}=HomeRules;
  const {sprite,icon,burst}=Art;
  const scene=$('scene'),modal=$('modal'),talk=$('talk'),hunt=$('hunt');
  const cache=new Map();
  const prefix='egg-home:v1:';
  function read(key){
    try{return cache.get(key)??localStorage.getItem(prefix+key)}catch{return cache.get(key)}
  }
  function write(key,value){
    cache.set(key,value);
    try{localStorage.setItem(prefix+key,value)}catch{ /* 本次体验保留内存进度 */ }
  }
  const param=new URLSearchParams(location.search).get('pet');
  const start=['rabbit','fish'].includes(param)?param:read('last');
  let room=load(start==='fish'?'fish':'rabbit');
  let sound=read('sound')==='on',editing=false,selected=null;
  let speechTimer,visitTimer,visiting=null,gesture=null;
  const name=()=>room.kind==='fish'?'锦鲤':'玉兔';
  const petId=()=>room.kind==='fish'?1:0;
  function load(kind){return restore(read(kind),kind)}
  function save(next){
    room=next;
    write(room.kind,JSON.stringify(room));
  }
  function play(...notes){if(sound)Art.tune(notes)}
  function button(text,action,cls=''){
    const el=document.createElement('button');
    el.className=cls;el.textContent=text;el.onclick=action;
    return el;
  }
  function label(el,title,key){
    el.setAttribute('aria-label',title);el.title=title;el.innerHTML=icon(key);
  }
  function show(title,body='',closable=true){
    if(modal.open)modal.close();
    modal.innerHTML='<h2 id="heading"></h2>';
    $('heading').textContent=title;
    if(closable){
      const close=button('',()=>modal.close(),'close');
      label(close,'关闭','x');modal.append(close);
    }
    if(body){
      const p=document.createElement('p');p.textContent=body;modal.append(p);
    }
    const actions=document.createElement('div');
    actions.className='actions';modal.append(actions);modal.showModal();
    return actions;
  }
  function say(message,ms=3500){
    clearTimeout(speechTimer);
    talk.textContent=message;
    const buddy=pet();
    const top=buddy.y*scene.clientHeight-buddy.width*scene.clientWidth;
    talk.style.top=Math.min(scene.clientHeight*.53,top-20)+'px';
    talk.hidden=!message||editing||!hunt.hidden;
    if(ms)speechTimer=setTimeout(()=>talk.hidden=true,ms);
  }
  function greeting(){
    say(room.boxes.length?'一起拆礼物，布置新家吧！':name()+'在家等你呢，摸摸我吧！',room.boxes.length?0:3200);
  }
  function pet(){
    const pos=room.placed.find(p=>p.id===visiting);
    const seated=pos&&[4,7,8,14,15].includes(visiting);
    return {id:petId(),x:pos?(seated?pos.x:Math.max(.16,Math.min(.84,pos.x+(pos.x>.5?-.21:.21)))):.5,
      y:pos?(seated?pos.y-.052:pos.y):.719,width:pos?(seated?.179:.218):.302};
  }
  function actors(){
    return [...room.placed.map(p=>({...p,width:items[p.id].width})),pet()]
      .sort((a,b)=>a.id<2?1:b.id<2?-1:a.y-b.y);
  }
  function position(el,p){
    el.style.left=100*p.x+'%';el.style.top=100*p.y+'%';
  }
  function object(a,cls,title,action){
    const el=button('',action,'object '+cls+(a.mirror?' mirror':''));
    el.setAttribute('aria-label',title);
    el.style.width=a.width*100+'%';position(el,a);el.append(sprite(a.id));
    scene.append(el);
    return el;
  }
  function drawScene(){
    gesture=null;
    scene.replaceChildren();
    actors().forEach(a=>{
      if(a.id<2){
        const buddy=object(a,'pet','摸摸'+name(),cuddle);
        buddy.id='buddy';
        if(editing)buddy.style.pointerEvents='none';
      }else{
        const el=object(a,'item',items[a.id].name,()=>editing?select(a.id):interact(a.id));
        el.dataset.item=a.id;
        if(a.id===5)el.classList.add('lit');
        if(a.id===selected)el.classList.add('picked');
        el.onpointerdown=e=>beginMove(e,a);
      }
    });
    if(!editing)room.boxes.forEach(i=>{
      const a={id:i===1?2:3,x:[.247,.5,.753][i],y:i===1?.938:.911,width:i===1?.218:.176};
      const gift=object(a,'gift','拆开第'+(i+1)+'份礼物',()=>unwrap(i));
      gift.firstChild.style.animationDelay=i*.28+'s';
    });
  }
  function refreshTime(){
    document.body.classList.toggle('night',room.night);
    label($('time'),room.night?'切换到白天':'切换到夜晚',room.night?'sun':'moon');
  }
  function draw(){
    refreshTime();
    label($('sound'),sound?'关闭声音':'打开声音',sound?'sound':'mute');
    $('portrait').replaceChildren(sprite(petId()));
    $('editor').hidden=!editing;$('dock').hidden=editing;
    drawScene();drawTools();
    $('dock').replaceChildren();
    const actions=[
      [2,'拆礼物',giftMenu],[7,'家具',()=>edit(true)],
      [12,'陪玩',huntIntro],[13,'拍照',takePhoto]
    ];
    actions.forEach(([id,t,fn])=>{
      const b=button(t,fn);b.prepend(sprite(id));
      if(id===2&&room.boxes.length){
        const count=document.createElement('span');count.className='badge';
        count.textContent=room.boxes.length;b.append(count);
      }
      $('dock').append(b);
    });
  }
  function beginMove(e,a){
    if(gesture||e.button!==0)return;
    const el=e.currentTarget;
    const bounds=scene.getBoundingClientRect();
    gesture={x:e.clientX,y:e.clientY};
    el.setPointerCapture(e.pointerId);
    let preview;
    el.onpointermove=event=>{
      if(!gesture||event.pointerId!==e.pointerId)return;
      const dx=event.clientX-gesture.x,dy=event.clientY-gesture.y;
      if(!preview&&Math.hypot(dx,dy)<5)return;
      talk.hidden=true;
      preview=place(room,a.id,a.x+dx/bounds.width,a.y+dy/bounds.height);
      position(el,preview.placed.at(-1));el.classList.add('drag');
    };
    const end=event=>{
      if(event.pointerId!==e.pointerId)return;
      gesture=null;el.onpointermove=null;el.onpointerup=null;el.onpointercancel=null;
      if(!preview)return;
      if(event.type==='pointerup'){
        save(preview);play(520,690);
        if(editing)selected=a.id;
      }
      el.onclick=null;drawScene();drawTools();
    };
    el.onpointerup=end;el.onpointercancel=end;
  }
  function cuddle(){
    if(editing)return;
    const p=pet();
    play(784,988);burst(scene,p.x,p.y-.11,true);
    $('buddy').animate([{translate:'0 0'},{translate:'0 -16%'},{translate:'0 0'}],{duration:360});
    say(room.kind==='fish'?'噗噜噜，送你一串开心泡泡！':'再摸一下耳朵嘛，好舒服呀！');
  }
  function stopVisit(){
    clearTimeout(visitTimer);visiting=null;
  }
  function interact(id){
    stopVisit();visiting=id;
    if(id===5){
      save({...room,night:!room.night});
      refreshTime();
    }
    const buddy=$('buddy');
    const next=pet();position(buddy,next);buddy.style.width=next.width*100+'%';
    if(id===9)play(523,659,784,1046,880,784,659,523);
    else play(659,880);
    const furniture=scene.querySelector('[data-item="'+id+'"]');
    furniture.firstChild.animate([{translate:'0 0'},{translate:'0 -5%'},{translate:'0 0'}],{duration:410});
    burst(scene,next.x,next.y-.07,true);
    say(id===5&&!room.night?'天亮了，给月亮放个假。':items[id].say);
    visitTimer=setTimeout(()=>{
      visiting=null;
      const p=pet();position($('buddy'),p);$('buddy').style.width=p.width*100+'%';
    },3400);
  }
  function giftMenu(){
    if(room.boxes.length){unwrap(room.boxes[0]);return}
    if(room.owned.length<stock(room.kind).length){huntIntro();return}
    const a=show('礼物都拆完啦','十件家具集齐了，换个摆法给小窝拍张照吧。');
    a.append(button('去布置',()=>{modal.close();edit(true)},'primary'));
  }
  function unwrap(i){
    if(modal.open||gesture)return;
    stopVisit();say('');
    const next=openBox(room,i),id=next.owned.at(-1);
    save(next);draw();play(523,659,784,1046);
    const a=show('收到'+items[id].name+'！',room.owned.length===5?'放好后可以拖动，点一下让我试试。':'',false);
    const s=sprite(id);s.className='prize';a.before(s);
    a.append(button('先收好',()=>{
      modal.close();say('收进「家具」啦，随时都可以拿出来。');
    },'secondary'),button('放进小窝',()=>{
      modal.close();save(place(room,id));draw();interact(id);
    },'primary'));
  }
  function edit(on){
    stopVisit();editing=on;selected=null;gesture=null;draw();say('');
    if(!on)say('好喜欢你布置的小窝！点点家具试试。');
    else $('drawer').scrollLeft=0;
  }
  function select(id){
    if(!room.placed.some(p=>p.id===id)){
      save(place(room,id));play(659,784);
    }
    selected=id;drawScene();drawTools();
  }
  function drawTools(){
    $('tools').hidden=!editing||selected==null;
    if(!editing)return;
    const drawer=$('drawer'),offset=drawer.scrollLeft;
    drawer.replaceChildren();
    $('count').textContent=room.owned.length+' / '+stock(room.kind).length;
    [...room.owned].reverse().forEach(id=>{
      const el=button(items[id].name,()=>select(id),id===selected?'active':'');
      el.prepend(sprite(id));
      if(room.placed.some(p=>p.id===id)){
        const mark=document.createElement('span');mark.className='badge';mark.innerHTML=icon('check');el.append(mark);
      }
      drawer.append(el);
    });
    drawer.scrollLeft=offset;
    $('instructions').textContent=selected==null?'点家具摆放，拖动调整位置':'拖到喜欢的地方，点「收起」放回家具栏';
    if(selected==null)return;
    const title=document.createElement('strong');title.textContent=items[selected].name;
    const turn=button('翻转',()=>{save(flip(room,selected));drawScene()});
    turn.insertAdjacentHTML('afterbegin',icon('flip'));
    const pack=button('收起',()=>{
      save(remove(room,selected));selected=null;drawScene();drawTools();
    });
    pack.insertAdjacentHTML('afterbegin',icon('pack'));
    $('tools').replaceChildren(title,turn,pack);
  }
  function huntIntro(){
    const text=room.boxes.length?'试试找到全部三颗星星。还有礼物在地毯上等你拆哦。':
      room.owned.length<10?'点亮藏在房间里的三颗星星，就能收到一份新礼物。':'家具都集齐了，再陪我找三颗小星星吧。';
    const a=show('一起找星星',text);
    a.append(button('开始找',beginHunt,'primary'));
  }
  function beginHunt(){
    modal.close();stopVisit();drawScene();say('');
    hunt.hidden=false;
    hunt.innerHTML='<div class="row"><strong id="score">找到 0 / 3 颗星星</strong></div>';
    hunt.firstChild.append(button('退出',()=>{hunt.hidden=true}));
    const spots=[[.12,.27],[.43,.264],[.86,.32],[.15,.54],[.72,.48],[.5,.84],[.85,.752],[.29,.72],[.57,.579]];
    const picked=new Set();
    while(picked.size<3)picked.add(Math.floor(Math.random()*spots.length));
    let found=0;
    picked.forEach(i=>{
      const [x,y]=spots[i];
      const star=button('',()=>{
        star.remove();found++;burst(scene,x,y);play(523+found*110,784+found*110);
        $('score').textContent='找到 '+found+' / 3 颗星星';
        if(found===3){
          hunt.hidden=true;
          const next=reward(room),won=next!==room;
          save(next);draw();
          say(won?'找到啦！地毯上多了一份礼物。':'三颗星星都找到了，抱抱你！');
        }
      },'star');
      label(star,'小星星','star');position(star,{x,y});hunt.append(star);
    });
  }
  async function takePhoto(){
    const a=show('小窝合照','正在冲洗照片…');
    try{
      const src=await Art.photo(room,actors(),scene.clientHeight/scene.clientWidth);
      if(!a.isConnected)return;
      const img=new Image();img.id='postcard';img.alt='我和'+name()+'的小窝';img.src=src;
      a.previousElementSibling.replaceWith(img);
      const link=document.createElement('a');link.href=src;link.download=name()+'的小窝.jpg';
      link.className='primary';link.textContent='保存照片';
      a.append(button('返回',()=>modal.close(),'secondary'),link);
      play(880,1175);
    }catch{if(a.isConnected)a.previousElementSibling.textContent='照片没冲洗好，请用本地服务打开游戏再试。'}
  }
  function choose(){
    stopVisit();hunt.hidden=true;drawScene();
    const a=show('今天去谁家？','两间小窝各自保存，换一家看看吧。');
    ['rabbit','fish'].forEach((key,index)=>{
      const b=button(index?'锦鲤':'玉兔',()=>{
        modal.close();room=load(key);write('last',key);edit(false);greeting();
      },'choose'+(key===room.kind?' active':''));
      b.prepend(sprite(index));a.append(b);
    });
    modal.append(button('重新体验'+name()+'搬家',()=>{
      const a=show('重新搬家？','只清空'+name()+'的小窝布置和已拆礼物，另一间不受影响。');
      a.append(button('取消',()=>modal.close(),'secondary'),button('重新搬家',()=>{
        modal.close();save(initial(room.kind));edit(false);greeting();
      },'primary'));
    },'link'));
  }
  $('switch').onclick=choose;
  $('time').onclick=()=>{
    save({...room,night:!room.night});refreshTime();play(659,880);
    say(room.night?'晚安，今晚有一弯小月亮。':'早呀，阳光都跑到地毯上啦！');
  };
  $('sound').onclick=()=>{
    sound=!sound;write('sound',sound?'on':'off');
    label($('sound'),sound?'关闭声音':'打开声音',sound?'sound':'mute');
    play(523,659,784);
  };
  $('done').onclick=()=>edit(false);
  Art.ready.then(()=>{draw();greeting()}).catch(()=>say('请确认小窝图片已随游戏一起加载。',0));
})();
