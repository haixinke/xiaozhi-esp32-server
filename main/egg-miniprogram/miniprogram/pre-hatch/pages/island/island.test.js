const assert = require('assert');
const Module = require('module');

const originalLoad = Module._load;
const originalPage = global.Page;
const originalWx = global.wx;
const originalSetTimeout = global.setTimeout;
const originalClearTimeout = global.clearTimeout;

let pageConfig;
let navigatedTo = null;
let timeoutCallbacks = [];
let timeoutId = 1;
let audioPlays = 0;
let audioDestroyed = 0;

// 画布：记录擦除调用，alpha 固定为 255（未擦开）以验证"先擦云才能点蛋"
const canvasCalls = { erase: 0 };
function makeCanvas() {
  const context = new Proxy({
    getImageData: () => ({ data: [0, 0, 0, 255] })
  }, {
    get(target, prop) {
      if (prop in target) return target[prop];
      if (prop === 'createRadialGradient') return () => ({ addColorStop() {} });
      return () => {
        if (prop === 'fill' || prop === 'arc') canvasCalls.erase += 1;
      };
    },
    set(target, prop, value) { target[prop] = value; return true; }
  });
  return {
    width: 0,
    height: 0,
    getContext: () => context,
    createImage: () => {
      const image = {};
      Object.defineProperty(image, 'src', { set() { if (image.onload) image.onload(); } });
      return image;
    }
  };
}

const cloudCanvas = makeCanvas();

Module._load = function (request, parent, isMain) {
  return originalLoad.call(this, request, parent, isMain);
};

global.Page = (config) => { pageConfig = config; };
global.wx = {
  getWindowInfo() { return { windowWidth: 375, windowHeight: 812, pixelRatio: 2, statusBarHeight: 44 }; },
  createSelectorQuery() {
    return {
      in() { return this; },
      select() { return this; },
      fields() { return this; },
      exec(callback) { callback([{ node: cloudCanvas, width: 375, height: 812 }]); }
    };
  },
  createInnerAudioContext() {
    return { play() { audioPlays += 1; }, stop() {}, destroy() { audioDestroyed += 1; } };
  },
  navigateTo({ url }) { navigatedTo = url; },
  redirectTo({ url }) { navigatedTo = url; },
  navigateBack() {},
  switchTab() {}
};
// 用可控的定时器队列：eggTick 与跳转过渡都依赖它
global.setTimeout = (callback, delay) => {
  timeoutCallbacks.push({ callback, delay, id: timeoutId });
  return timeoutId++;
};
global.clearTimeout = (id) => { timeoutCallbacks = timeoutCallbacks.filter(item => item.id !== id); };

function flushTimers() {
  const pending = timeoutCallbacks.slice();
  timeoutCallbacks = [];
  pending.forEach(item => item.callback());
}

function makePage() {
  return {
    ...pageConfig,
    data: { ...pageConfig.data },
    setData(changes, callback) {
      this.data = { ...this.data, ...changes };
      if (callback) callback();
    }
  };
}

function touch(x, y, id = 1) {
  return { touches: [{ x, y, identifier: id }] };
}

try {
  require('./island');
  assert.ok(pageConfig, 'island page should be registered');

  const page = makePage();
  page.onLoad();
  assert.ok(page.data.artStyle.includes('width:'), 'onLoad computes the artboard style from window size');
  assert.strictEqual(page.data.eggs.length, 6, 'six eggs are configured');

  page.onReady();
  assert.ok(page.cloudContext, 'onReady initializes the cloud canvas');
  assert.strictEqual(cloudCanvas.width, 375 * 2, 'canvas is sized by device pixel ratio');

  // 落在第一只蛋的中心：坐标按画板比例换算
  const egg = page.data.eggs[0];
  const centerX = page.art.left + egg.x * page.art.width;
  const centerY = page.art.top + egg.y * page.art.height;
  assert.strictEqual(page.eggAt({ x: centerX, y: centerY }), 0, 'eggAt hits the first egg center');
  assert.strictEqual(page.eggAt({ x: 0, y: 0 }), -1, 'eggAt misses empty corners');

  // 云层未擦开（alpha=255）：触点只擦云，不开始长按
  const before = canvasCalls.erase;
  page.onSceneTouchStart(touch(10, 10));
  assert.ok(canvasCalls.erase > before, 'touching an unerased area erases the cloud');
  assert.strictEqual(page.data.holdingEgg, -1, 'cloud-covered egg is not selectable');

  // 模拟云层已擦开：允许轻点蛋产生回应
  page.cloudIsClear = () => true;
  page.onSceneTouchStart(touch(centerX, centerY));
  assert.strictEqual(page.data.holdingEgg, 0, 'erased cloud lets the egg respond to touch');
  page.onSceneTouchEnd();
  assert.strictEqual(page.data.respondingEgg, 0, 'short tap makes the egg respond');
  assert.ok(page.data.phrase.length > 0, 'responding shows the egg phrase');
  assert.strictEqual(audioPlays, 1, 'sound-on plays the response audio');

  // 长按进度：推进定时器直到进度满，随后跳转认领书
  timeoutCallbacks = [];
  page.data.soundOn = false;
  const holdPage = makePage();
  holdPage.onLoad();
  holdPage.onReady();
  holdPage.cloudIsClear = () => true;
  holdPage.onSceneTouchStart(touch(centerX, centerY));
  assert.strictEqual(holdPage.data.holdingEgg, 0);
  // 伪造时间推进：直接让 eggTick 看到已经过满时长
  holdPage.hold.start = Date.now() - 6000;
  holdPage.eggTick();
  assert.strictEqual(holdPage.data.holdProgress, 1, 'holding for the full duration completes selection');
  flushTimers(); // light 过渡
  flushTimers(); // fade 后跳转
  assert.strictEqual(navigatedTo, '/pre-hatch/pages/certificate/certificate', 'selection navigates to the certificate page');

  // 清理：onUnload 销毁音频上下文
  page.onUnload();
  assert.strictEqual(audioDestroyed, 1, 'unload destroys the audio context');

  console.log('island.test.js: ALL PASS');
} finally {
  Module._load = originalLoad;
  global.Page = originalPage;
  global.wx = originalWx;
  global.setTimeout = originalSetTimeout;
  global.clearTimeout = originalClearTimeout;
}