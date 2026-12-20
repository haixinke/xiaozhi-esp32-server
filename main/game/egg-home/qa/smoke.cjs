// Usage with Playwright on NODE_PATH: node qa/smoke.cjs [URL]
const {chromium}=require('playwright');
const {test}=require('node:test');
const assert=require('node:assert/strict');
const {pathToFileURL}=require('node:url');
const {resolve}=require('node:path');
const url=process.argv[2]||String(pathToFileURL(resolve(__dirname,'../index.html')));
test('入住、拆箱、布置、陪玩、合照、存档和两只宠物互相隔离',async t=>{
  const browser=await chromium.launch({channel:'chrome',headless:true});
  t.after(()=>browser.close());
  const p=await browser.newPage({viewport:{width:390,height:844},hasTouch:true,isMobile:true,reducedMotion:'reduce'});
  const errors=[];
  p.on('pageerror',e=>errors.push(e.message));
  p.on('response',r=>{if(r.status()>=400)errors.push(r.status())});
  p.setDefaultTimeout(3500);
  const tap=s=>p.locator(s).first().tap();
  const count=s=>p.locator(s).count();
  const get=()=>p.evaluate(()=>JSON.parse(localStorage.getItem('egg-home:v1:rabbit')));
  await p.goto(url);
  await p.waitForSelector('#buddy');
  assert.equal(await count('.gift'),3);
  await tap('#sound');await tap('#buddy');
  await tap('#dock button');await tap('#modal .secondary');
  assert.equal(await count('.gift'),2);
  for(let i=0;i<2;i++){
    await tap('.gift');await tap('#modal .primary');
  }
  assert.equal(await count('.gift'),0);
  await tap('#dock button:nth-child(2)');
  await tap('#drawer button:nth-child(3)');
  await tap('#tools button');
  assert.equal((await get()).placed.at(-1).mirror,true);
  const bed=p.locator('[data-item="4"]');
  const bounds=await bed.boundingBox();
  const client=await p.context().newCDPSession(p);
  for(const [type,dx] of [['touchStart',0],['touchMove',18],['touchMove',71],['touchEnd',71]]){
    await client.send('Input.dispatchTouchEvent',{type,touchPoints:type==='touchEnd'?[]:
      [{x:bounds.x+55+dx,y:bounds.y+72+dx}]});
  }
  await p.waitForTimeout(150);
  assert.ok((await bed.boundingBox()).x>bounds.x+55);
  await tap('#tools button:last-child');
  assert.equal(await count('[data-item="4"]'),0);
  await tap('#drawer button:nth-child(3)');await tap('#done');
  await tap('#time');await p.waitForSelector('body:not(.night)');await tap('[data-item="5"]');await p.reload();await p.waitForSelector('body.night #buddy');
  assert.equal(await count('.item'),3);
  await tap('#dock button:nth-child(3)');await tap('#modal .primary');
  for(let i=0;i<3;i++)await tap('.star');
  assert.equal(await count('.gift'),1);
  await tap('.gift');await tap('#modal .primary');
  assert.equal(await count('[data-item="9"]'),1);
  await tap('#dock button:last-child');await p.waitForSelector('#postcard');
  assert.ok(await p.locator('#postcard').evaluate(img=>img.naturalWidth>900));
  await tap('#modal .secondary');
  await tap('#switch');await tap('#modal .choose:last-child');
  await p.waitForSelector('[aria-label="摸摸锦鲤"]');
  assert.equal(await count('.gift'),3);
  await tap('.gift');await tap('#modal .primary');
  assert.equal(await count('[data-item="14"]'),1);
  await tap('#switch');await tap('#modal .link');await tap('#modal .primary');
  assert.equal(await count('.gift'),3);
  await tap('#switch');await tap('#modal .choose:first-child');
  assert.equal(await count('.item'),4);
  assert.deepEqual(errors,[]);
});
