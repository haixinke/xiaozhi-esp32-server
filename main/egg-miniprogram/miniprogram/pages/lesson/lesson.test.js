const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const game = require('../../utils/lesson-game');

function setup(storage = new Map(), loadOptions = {}) {
  let definition;
  let now = 0;
  let userId = 'account-a';
  let petId = 'pet-a';
  let response = { ok: true, alreadyDone: false };
  const calls = [];
  const timers = new Map();
  let timerId = 0;
  const context = {
    require(name) {
      if (name.endsWith('/pet-store')) return {
        getPet: () => ({ id: petId }),
        completeLesson: (value) => { calls.push({ petId, value }); return Promise.resolve(typeof response === 'function' ? response() : response); }
      };
      if (name.endsWith('/auth')) return { getSession: () => userId === null ? null : ({ userId }) };
      if (name.endsWith('/phone-gate')) return { withPhoneGate: (value) => value };
      return game;
    },
    Page(value) { definition = value; },
    wx: { getStorageSync: (key) => storage.get(key), setStorageSync: (key, value) => storage.set(key, value) },
    Date: { now: () => now },
    setInterval(callback) { timers.set(++timerId, callback); return timerId; },
    clearInterval(id) { timers.delete(id); }
  };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, 'lesson.js'), 'utf8'), context);
  const page = { ...definition, data: JSON.parse(JSON.stringify(definition.data)), setData(value) { Object.assign(this.data, value); } };
  page.onLoad(loadOptions);
  page.onShow();
  const click = (index) => page.onDig({ currentTarget: { dataset: { index } } });
  const win = () => {
    for (const cell of page._game.cells.filter((cell) => cell.egg)) click(cell.index);
  };
  return { page, calls, timers, storage, click, win,
    advance(ms) { now += ms; for (const callback of timers.values()) callback(); },
    user(value) { userId = value; }, pet(value) { petId = value; }, response(value) { response = value; }
  };
}
const settle = () => new Promise((resolve) => setImmediate(resolve));

test('首次有效挖掘计时，重复挖掘不扣机会，后台暂停并清理计时器', () => {
  const env = setup();
  env.advance(5000);
  assert.equal(env.page.data.elapsedText, '00:00');
  assert.equal(env.timers.size, 0);
  env.click(0);
  env.advance(2100);
  env.click(0);
  assert.equal(env.page.data.remaining, 11);
  env.page.onHide();
  assert.equal(env.timers.size, 0);
  env.advance(60000);
  env.click(1);
  assert.equal(env.page.data.remaining, 11);
  env.page.onShow();
  env.advance(1900);
  assert.equal(env.page.data.elapsedText, '00:04');
  env.page.onUnload();
  assert.equal(env.timers.size, 0);
});

test('通关领奖、失败无需重玩即可重试，后续通关由服务端幂等判断', async () => {
  const env = setup();
  env.response({ ok: false, message: '网络繁忙' });
  env.win();
  await settle();
  assert.equal(env.page.data.status, 'won');
  assert.equal(env.page.data.rewardState, 'error');
  const board = env.page._game;
  env.response({ ok: true, alreadyDone: false });
  await env.page.onClaimReward();
  assert.equal(env.page._game, board);
  assert.equal(env.page.data.rewardState, 'done');
  assert.match(env.page.data.rewardMessage, /已获得/);
  await env.page.onClaimReward();
  assert.equal(env.calls.length, 2);
  env.page.onReplay();
  env.response({ ok: true, alreadyDone: true });
  env.win();
  await settle();
  assert.equal(env.calls.length, 3);
  assert.match(env.page.data.rewardMessage, /已领取/);
});

test('切宠后不提交奖励，切回原宠可直接领取；请求中的切宠不改变捕获目标', async () => {
  const env = setup();
  env.pet('pet-b');
  env.win();
  await settle();
  assert.equal(env.calls.length, 0);
  assert.equal(env.page.data.rewardState, 'error');
  env.pet('pet-a');
  let resolve;
  env.response(() => new Promise((done) => { resolve = done; }));
  const request = env.page.onClaimReward();
  env.pet('pet-b');
  env.page.onReplay();
  assert.equal(env.page.data.status, 'won');
  resolve({ ok: true });
  await request;
  assert.equal(env.calls[0].petId, 'pet-a');
  assert.equal(env.page.data.rewardState, 'done');
});

test('最快成绩按账号本机跨宠物共享，只保存数值且不包含授权凭据', async () => {
  const env = setup();
  const eggs = env.page._game.cells.filter((cell) => cell.egg);
  env.click(eggs[0].index);
  env.advance(2000);
  env.page.onHide();
  env.advance(300000);
  env.page.onShow();
  env.advance(1000);
  for (const cell of eggs.slice(1)) env.click(cell.index);
  await settle();
  assert.equal(env.storage.get('eggbaby_lesson_best_account-a'), 3000);
  const same = setup(env.storage);
  same.pet('pet-b');
  assert.equal(same.page.data.bestText, '00:03');
  same.user('account-b');
  same.page.onLoad();
  same.page.onShow();
  assert.equal(same.page.data.bestText, '--:--');
  assert.equal(env.storage.size, 1);
  assert.equal(typeof [...env.storage.values()][0], 'number');
});

test('切账号后不再挖掘、写入纪录或向新账号提交奖励', () => {
  const env = setup();
  env.user('account-b');
  env.page.onShow();
  env.win();
  assert.equal(env.page.data.remaining, 12);
  assert.equal(env.page.data.bestText, '--:--');
  assert.equal(env.calls.length, 0);
  assert.equal(env.storage.size, 0);
  env.page.onUnload();
});

test('失败仅揭晓未收集蛋，不领奖，可无限重新开始且不把隐藏蛋传给视图', () => {
  const env = setup();
  assert.ok(env.page.data.cells.every((cell) => !cell.showEgg && cell.egg === undefined));
  for (const cell of env.page._game.cells.filter((cell) => !cell.egg).slice(0, 12)) env.click(cell.index);
  assert.equal(env.page.data.status, 'lost');
  assert.equal(env.page.data.cells.filter((cell) => cell.revealed).length, 5);
  assert.equal(env.calls.length, 0);
  assert.equal(env.timers.size, 0);
  for (let i = 0; i < 10; i += 1) env.page.onReplay();
  assert.equal(env.page.data.remaining, 12);
  assert.ok(env.page.data.cells.every((cell) => !cell.showEgg && !cell.dug));
});

test('scene=play 纯玩模式通关不领奖励、页脚为纯玩文案、无奖励按钮', async () => {
  const env = setup(new Map(), { scene: 'play' });
  assert.equal(env.page.data.playOnly, true);
  assert.doesNotMatch(env.page.data.footerText, /小课奖励/, '纯玩模式页脚不承诺奖励');
  env.win();
  await settle();
  assert.equal(env.page.data.status, 'won');
  assert.equal(env.calls.length, 0, '纯玩模式通关不得调用 completeLesson');
  assert.equal(env.page.data.rewardState, '', '纯玩模式不进入奖励领取状态');
  assert.ok(env.page.data.rewardMessage.length > 0, '胜利文案不得为空串');
  assert.doesNotMatch(env.page.data.rewardMessage, /奖励|加速/);
  // 入口防御：即使外部直接触发领取，纯玩模式也必须短路
  await env.page.onClaimReward();
  assert.equal(env.calls.length, 0);
});

test('无 scene 参数（孵化期回归）通关仍领取每日奖励，页脚为奖励文案', async () => {
  const env = setup();
  assert.equal(env.page.data.playOnly, false);
  assert.match(env.page.data.footerText, /每天首次通关可领小课奖励/);
  env.win();
  await settle();
  assert.equal(env.calls.length, 1, '孵化期通关必须恰好领取一次奖励');
  assert.equal(env.calls[0].value, '草地寻蛋');
  assert.equal(env.page.data.rewardState, 'done');
});

test('纯玩模式仍按账号读写本机最快纪录', async () => {
  const env = setup(new Map(), { scene: 'play' });
  const eggs = env.page._game.cells.filter((cell) => cell.egg);
  env.click(eggs[0].index);
  env.advance(4000);
  for (const cell of eggs.slice(1)) env.click(cell.index);
  await settle();
  assert.equal(env.storage.get('eggbaby_lesson_best_account-a'), 4000);
  assert.equal(env.page.data.bestText, '00:04');
  const same = setup(env.storage);
  assert.equal(same.page.data.bestText, '00:04', '破壳前后（模式切换）纪录连续');
});
