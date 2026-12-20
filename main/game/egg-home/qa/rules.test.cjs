const {test}=require('node:test');
const assert=require('node:assert/strict');
const {initial,openBox,place,remove,flip,restore,reward,stock,items}=require('../rules.js');
for(const kind of ['rabbit','fish']){
 test(kind+' 任选箱子，先后得到床、灯、抱枕，不能重复领取',()=>{
   const r=initial(kind);
   const a=openBox(r,2);
   assert.equal(a.owned.at(-1),kind==='rabbit'?4:14);
   assert.equal(openBox(a,2),a);
   const b=openBox(openBox(a,0),1);
   assert.equal(b.boxes.length,0);
   assert.equal(b.owned.at(-2),5);
   assert.equal(b.owned.at(-1),6);
   assert.equal(r.boxes.length,3);
   assert.equal(restore(JSON.stringify(b),kind).owned.length,b.owned.length);
 });
 test(kind+' 收集齐家具后允许继续玩，换宠物不继承房间',()=>{
   let room=initial(kind);
   assert.equal(reward(room),room);
   for(let i=0;i<8;i++){
     if(room.boxes.length)room=openBox(room,room.boxes[0]);
     room=reward(room);
   }
   assert.equal(room.owned.length,stock(kind).length);
   assert.equal(reward(room),room);
   assert.deepEqual(restore(JSON.stringify(room),kind==='rabbit'?'fish':'rabbit').placed,[]);
 });
}
test('放置不越界、不重复、不丢朝向、收回后可再放',()=>{
 const room=initial('rabbit'), id=room.owned[0];
 assert.equal(place(room,5,.4,.6),room);
 const a=place(room,id,-1,5);
 assert.ok(a.placed[0].x>=items[id].width/2);
 const b=place(flip(a,id),id,4,.1);
 assert.equal(b.placed.length,1);
 assert.ok(b.placed[0].mirror);
 assert.ok(b.placed[0].y>=.5);
 assert.equal(room.placed.length,0);
 assert.deepEqual(restore(JSON.stringify(b),'rabbit'),b);
 assert.deepEqual(remove(b,id).placed,[]);
 assert.equal(place(remove(b,id),id).placed.length,1);
});
test('异常存档回退',()=>{
 for(const raw of ['{','null','{}','{"kind":"fish","owned":[999]}']){
   assert.deepEqual(restore(raw,'fish'),initial('fish'));
 }
});
