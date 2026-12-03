const assert = require('assert');
const Module = require('module');

const pagePath = require.resolve('./certificate');
const originalLoad = Module._load;
const originalPage = global.Page;
const originalWx = global.wx;
const originalSetTimeout = global.setTimeout;
const originalClearTimeout = global.clearTimeout;

let pageConfig;
let adoptResult = null;
let adoptError = null;
let adoptCalls = 0;
let savedPetVO = null;
let switchedTo = null;
let navigatedBack = 0;
let toastTitle = null;
let noticeText = null;

const petApiMock = {
  adoptFree: async () => {
    adoptCalls += 1;
    if (adoptError) throw adoptError;
    return adoptResult;
  }
};
const petStoreMock = {
  savePetFromVO: (vo) => { savedPetVO = vo; return vo; }
};

Module._load = function (request, parent, isMain) {
  if (parent && parent.filename === pagePath) {
    if (request === '../../../utils/pet-api') return petApiMock;
    if (request === '../../../utils/pet-store') return petStoreMock;
    if (request === '../../config/onboarding') return { durations: { seal: 2000 } };
  }
  return originalLoad.call(this, request, parent, isMain);
};

global.Page = (config) => { pageConfig = config; };
global.wx = {
  getWindowInfo() { return { statusBarHeight: 44 }; },
  createSelectorQuery() {
    return {
      in() { return this; },
      select() { return this; },
      boundingClientRect(callback) { callback({ left: 100, top: 100, right: 200, bottom: 200 }); return this; },
      fields() { return this; },
      exec(callback) { callback([{ node: { width: 0, height: 0, getContext: () => new Proxy({}, {
        get: (target, prop) => prop in target ? target[prop] : () => ({ addColorStop() {} }),
        set: (target, prop, value) => { target[prop] = value; return true; }
      }) } }]); }
    };
  },
  canvasToTempFilePath(options) { options.success({ tempFilePath: '/tmp/cert.png' }); },
  saveImageToPhotosAlbum({ success }) { success(); },
  switchTab({ url }) { switchedTo = url; },
  navigateBack() { navigatedBack += 1; },
  showToast({ title }) { toastTitle = title; },
  getPrivacySetting({ success }) { success({ needAuthorization: false }); },
  requirePrivacyAuthorize({ success }) { success(); }
};
global.setTimeout = (callback) => { callback(); return 0; };
global.clearTimeout = () => {};

function makePage() {
  return {
    ...pageConfig,
    data: { ...pageConfig.data },
    showSystemNotice(text) { noticeText = text; },
    setData(changes, callback) {
      this.data = { ...this.data, ...changes };
      if (callback) callback();
    }
  };
}

function resetScenario() {
  adoptResult = null;
  adoptError = null;
  adoptCalls = 0;
  savedPetVO = null;
  switchedTo = null;
  navigatedBack = 0;
  toastTitle = null;
  noticeText = null;
}

async function run() {
  require('./certificate');
  assert.ok(pageConfig, 'certificate page should be registered');

  // 盖章成功：创建蛋、保存缓存、进入完成态，并用服务端 createDate 校正日期
  resetScenario();
  adoptResult = { id: 'pet-1', createDate: '2026-12-03 10:00:00' };
  const page = makePage();
  page.onLoad();
  assert.ok(page.data.date.includes('年'), 'onLoad pre-fills a local today date');
  await page.adopt();
  assert.strictEqual(adoptCalls, 1, 'sealing creates the pet exactly once');
  assert.deepStrictEqual(savedPetVO, adoptResult, 'created pet is saved to the local cache');
  assert.strictEqual(page.data.completed, true, 'successful adopt enters the completed state');
  assert.strictEqual(page.data.date, '2026年12月3日', 'certificate date uses the server createDate');

  // 完成态：带 TA 回家跳首页，返回按钮失效
  page.onGoHome();
  assert.strictEqual(switchedTo, '/pages/home/home', 'go-home switches to the home tab');
  page.onBack();
  assert.strictEqual(navigatedBack, 0, 'completed certificate cannot navigate back');

  // 盖章失败：保持未完成，停留本页可重试
  resetScenario();
  adoptError = { userMessage: '网络异常，请稍后重试' };
  const failPage = makePage();
  failPage.onLoad();
  await failPage.adopt();
  assert.strictEqual(failPage.data.completed, false, 'failed adopt does not show success');
  assert.strictEqual(failPage.data.sealPressing, false, 'seal is released on failure');
  assert.strictEqual(noticeText, '网络异常，请稍后重试', 'failure surfaces the server message');

  // 10206 已存在：提示后引导回家
  resetScenario();
  adoptError = { code: 10206 };
  const existsPage = makePage();
  existsPage.onLoad();
  await existsPage.adopt();
  assert.strictEqual(existsPage.data.completed, false, 'already-adopted does not mint another certificate');
  assert.strictEqual(noticeText, '你已经领养过蛋宝宝了');
  assert.strictEqual(switchedTo, '/pages/home/home', 'already-adopted users are sent home');

  // 未完成时返回：回首页（不回欢迎页，避免被重新带回仪式）
  resetScenario();
  const backPage = makePage();
  backPage.onLoad();
  backPage.onBack();
  assert.strictEqual(switchedTo, '/pages/home/home', 'incomplete certificate returns home');
  assert.strictEqual(navigatedBack, 0, 'incomplete certificate does not pop back to welcome');

  // 证书导出：生成 PNG 并保存到相册
  resetScenario();
  const savePage = makePage();
  savePage.onLoad();
  savePage.data.completed = true;
  await savePage.onSaveImage();
  assert.strictEqual(toastTitle, '已保存到相册', 'saving the certificate reports success');

  console.log('certificate.test.js: ALL PASS');
}

run().finally(() => {
  Module._load = originalLoad;
  global.Page = originalPage;
  global.wx = originalWx;
  global.setTimeout = originalSetTimeout;
  global.clearTimeout = originalClearTimeout;
}).catch((error) => {
  console.error(error);
  process.exitCode = 1;
});