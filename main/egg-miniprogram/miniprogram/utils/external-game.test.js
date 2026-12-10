/* external-game 工具测试：wx / pet-store 桩件，验证 trim、空白拦截、宠物参数拼接、编码导航与失败提示 */
const assert = require('assert');
const Module = require('module');

const calls = [];
global.wx = {
  navigateTo(options) {
    calls.push(['navigate', options.url]);
    if (options && options.fail && global.__navigateShouldFail) options.fail();
  },
  showToast(options) { calls.push(['toast', options.title]); }
};

// 当前宠物可切换；getPetSnapshot 返回结构与 pet-store 一致
let currentPet = null;
const originalLoad = Module._load;
Module._load = function (request) {
  if (request === './pet-store') {
    return { getPetSnapshot: () => ({ pet: currentPet, pets: currentPet ? [currentPet] : [] }) };
  }
  return originalLoad.apply(this, arguments);
};

const { openExternalGame } = require('./external-game');

const encoded = (url) => `/pages/webview/webview?url=${encodeURIComponent(url)}`;

// 玉兔：已有查询串时追加在锚点之前，原有参数完整保留
{
  currentPet = { id: 'pet-rabbit', hatchStatus: 'HATCHED', prototype: '玉兔' };
  const before = calls.length;
  const ok = openExternalGame({ jumpUrl: '  https://games.example.com/h5/maze?level=3&channel=note#stage-2  ' });
  assert.strictEqual(ok, true, 'valid url initiates navigation');
  assert.deepStrictEqual(calls.slice(before), [
    ['navigate', encoded('https://games.example.com/h5/maze?level=3&channel=note&pet=rabbit#stage-2')]
  ], 'rabbit pet param is appended before the hash without losing existing params');
}

// 锦鲤：无查询串时以 ? 起头；英文别名 KOI 同样命中
{
  currentPet = { id: 'pet-koi', hatchStatus: 'HATCHED', prototype: '锦鲤' };
  const before = calls.length;
  openExternalGame({ jumpUrl: 'https://games.example.com/play' });
  assert.deepStrictEqual(calls.slice(before), [
    ['navigate', encoded('https://games.example.com/play?pet=fish')]
  ], 'koi without query uses ?pet=fish');

  currentPet = { id: 'pet-koi', hatchStatus: 'HATCHED', prototype: 'KOI' };
  openExternalGame({ jumpUrl: 'https://games.example.com/play' });
  assert.deepStrictEqual(calls.at(-1), ['navigate', encoded('https://games.example.com/play?pet=fish')],
    'english prototype alias keeps the pet param');
}

// 运营配置已带 pet 参数：以当前宠物为准覆盖，不重复出现
{
  currentPet = { id: 'pet-rabbit', hatchStatus: 'HATCHED', prototype: '玉兔' };
  openExternalGame({ jumpUrl: 'https://games.example.com/play?pet=fish&level=1' });
  assert.deepStrictEqual(calls.at(-1), ['navigate', encoded('https://games.example.com/play?level=1&pet=rabbit')],
    'existing pet param is replaced by the current pet');
  openExternalGame({ jumpUrl: 'https://games.example.com/play?pet#stage' });
  assert.deepStrictEqual(calls.at(-1), ['navigate', encoded('https://games.example.com/play?pet=rabbit#stage')],
    'valueless pet key is treated as the same param');
}

// 无宠物或原型未知：不追加参数，照常导航
{
  for (const pet of [null, { id: 'egg', hatchStatus: 'EGG' }, { id: 'p', prototype: '' }, { id: 'p', prototype: '龙' }]) {
    currentPet = pet;
    const before = calls.length;
    const ok = openExternalGame({ jumpUrl: 'https://games.example.com/play?a=1' });
    assert.strictEqual(ok, true, `unknown prototype still navigates for ${JSON.stringify(pet)}`);
    assert.deepStrictEqual(calls.slice(before), [
      ['navigate', encoded('https://games.example.com/play?a=1')]
    ], 'no pet param is appended without a known prototype');
  }
}

// 缺失/纯空白/非字符串链接：提示且不导航（即使有当前宠物）
{
  currentPet = { id: 'pet-rabbit', hatchStatus: 'HATCHED', prototype: '玉兔' };
  for (const game of [{ jumpUrl: '' }, { jumpUrl: '   ' }, { jumpUrl: null }, {}, null]) {
    const before = calls.length;
    const ok = openExternalGame(game);
    assert.strictEqual(ok, false, 'blank or missing url does not navigate');
    assert.deepStrictEqual(calls.slice(before), [['toast', '暂时打不开，请稍后再试']],
      `blank url toasts for ${JSON.stringify(game)}`);
  }
}

// 导航失败：给出与空白一致的提示
{
  global.__navigateShouldFail = true;
  const before = calls.length;
  openExternalGame({ jumpUrl: 'https://games.example.com/play' });
  assert.deepStrictEqual(calls.slice(before), [
    ['navigate', encoded('https://games.example.com/play?pet=rabbit')],
    ['toast', '暂时打不开，请稍后再试']
  ], 'navigation failure surfaces the same toast');
  global.__navigateShouldFail = false;
}

Module._load = originalLoad;
console.log('external-game.test.js: ALL PASS');