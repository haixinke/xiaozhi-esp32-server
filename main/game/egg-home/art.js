const Art=(()=>{
  const rects=[
    [26,8,265,305],[312,26,309,281],[634,10,298,302],[950,16,295,298],
    [1,328,319,299],[355,317,226,305],[642,327,287,294],[940,319,314,306],
    [22,650,279,265],[330,625,277,315],[625,624,311,311],[937,633,317,298],
    [14,942,280,308],[297,977,312,240],[614,943,316,306],[939,945,314,306]
  ];
  const load=src=>{const img=new Image();img.src=src;return img};
  const atlas=load('art/atlas.webp');
  const views=[load('art/day.webp'),load('art/night.webp')];
  const paths={
    moon:'M20.5 14a9 9 0 1 1-10.6-10.5A8 8 0 0 0 20.5 14Z',
    sun:'M17 12a5 5 0 1 1-10 0 5 5 0 0 1 10 0M12 1v2m0 18v2M1 12h2m18 0h2M4 4l1.5 1.5M18.5 18.5 20 20M20 4l-1.5 1.5m-13 13L4 20',
    sound:'M3 9h4l5-4v14l-5-4H3ZM16 9q3 3 0 6M19 5q6 7 0 14',
    mute:'M3 9h4l5-4v14l-5-4H3ZM16 10l5 5m0-5-5 5',
    x:'M6 6l12 12M6 18 18 6',
    flip:'M12 3v18M8 6 2 18h6ZM16 6l6 12h-6Z',
    pack:'M3 9v11h18V9M2 5h20v4H2zm8 8h4',
    heart:'M12 21C-5 11 4-2 12 7c8-9 17 4 0 14Z',
    star:'M12 2 15.3 8.4 22.5 9.5 17.2 14.7 18.6 22 12 18.6 5.4 22 6.8 14.7 1.5 9.5 8.7 8.4Z',
    check:'M5 12l4 5L20 6'
  };
  const icon=key=>'<svg aria-hidden="true" viewBox="0 0 24 24"><path d="'+paths[key]+'"/></svg>';
  function draw(c,id,x,y,w,mirror=false){
    const r=rects[id],s=w/Math.max(r[2],r[3]);
    c.save();
    c.translate(x,y);
    if(mirror)c.scale(-1,1);
    c.drawImage(atlas,...r,-r[2]*s/2,-r[3]*s,r[2]*s,r[3]*s);
    c.restore();
  }
  function sprite(id){
    const el=document.createElement('canvas');
    el.width=el.height=320;
    draw(el.getContext('2d'),id,160,320,320);
    return el;
  }
  function burst(root,x,y,love=false){
    if(matchMedia('(prefers-reduced-motion: reduce)').matches)return;
    Array.from({length:love?5:10},(_,i)=>{
      const p=document.createElement('div');
      p.className='particle';
      p.innerHTML=icon(love?'heart':'star');
      const color=love?'#f26e79':['#ffde58','#fff3ad','#ffac78'][i%3];
      p.firstChild.style.cssText='fill:'+color+';stroke:white;stroke-width:1.4';
      const dx=Math.cos(i*2.39)*root.clientWidth*.22;
      p.style.cssText='left:'+100*x+'%;top:'+100*y+'%;font-size:'+(2+i%3)+'cqw';
      root.append(p);
      const anim=p.animate([
        {transform:'translate(-50%,-50%) scale(.4)'},
        {transform:'translate('+dx+'px,'+(-30-i%4*13)+'px) rotate('+dx/3+'deg)',opacity:1,offset:.55},
        {transform:'translate('+dx*1.35+'px,-95px) scale(.65)',opacity:0}
      ],{duration:780,delay:24*i,fill:'both'});
      anim.onfinish=()=>p.remove();
    });
  }
  async function photo(room,actors,ratio) {
    const w=1024,h=Math.round(w*ratio);
    const paper=document.createElement('canvas');
    paper.width=w+60;paper.height=h+155;
    const c=paper.getContext('2d');
    const bg=views[Number(room.night)];
    await bg.decode();
    c.fillStyle='#fffaf0';c.fillRect(0,0,paper.width,paper.height);
    c.translate(30,30);c.drawImage(bg,0,0,w,h);
    actors.forEach(a=>{
      const x=a.x*w,y=a.y*h,size=a.width*w;
      c.save();
      c.fillStyle='#79381c33';c.filter='blur(10px)';
      c.beginPath();c.ellipse(x,y,size*.45,size*.062,0,0,Math.PI*2);c.fill();
      c.restore();
      draw(c,a.id,x,y,size,a.mirror);
    });
    c.fillStyle='#83472d';c.font='bold 44px sans-serif';
    c.fillText((room.kind==='rabbit'?'玉兔':'锦鲤')+'的小窝',12,h+78);
    c.fillStyle='#986c56';c.textAlign='right';c.font='35px sans-serif';
    c.fillText(new Date().toLocaleDateString('zh-CN'),w-10,h+78);
    return paper.toDataURL('image/jpeg',.94);
  }
  let audio;
  function tune(notes) {
    try{
      audio??=new (window.AudioContext||window.webkitAudioContext)();
      if(audio.state==='suspended')audio.resume();
      notes.forEach((hz,i)=>{
        const osc=audio.createOscillator(),g=audio.createGain(),start=audio.currentTime+.12*i;
        osc.frequency.value=hz;
        g.gain.setValueAtTime(.001,start);g.gain.exponentialRampToValueAtTime(.07,start+.016);
        g.gain.exponentialRampToValueAtTime(.001,start+.39);
        osc.connect(g);g.connect(audio.destination);osc.start(start);osc.stop(start+.4);
      });
    }catch{ /* 静音环境也可游玩 */ }
  }
  return {ready:atlas.decode(),icon,sprite,burst,photo,tune};
})();
