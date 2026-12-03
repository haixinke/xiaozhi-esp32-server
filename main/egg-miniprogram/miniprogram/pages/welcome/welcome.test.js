const assert = require('assert');
const Module = require('module');

const welcomePath = require.resolve('./welcome');
const originalLoad = Module._load;
const originalPage = global.Page;
const originalGetApp = global.getApp;
const originalWx = global.wx;
const originalNow = Date.now;

let pageConfig;
let ensureCalls = 0;
let switchedTo = null;
let redirectTo = null;
let navigatedTo = null;
let ensureSession = null;
let cachedSession = null;
let cachedExpired = false;
let pendingIntent = null;
let listPetsResult = [];
let listPetsError = null;
let listPetsCalls = 0;

const authMock = {
  getSession: () => cachedSession,
  isExpired: () => cachedExpired
};

const nfcIntentMock = {
  getPendingNfcClaimIntent: () => pendingIntent
};

// welcome 进入仙岛前会查一次宠物列表：有蛋进首页，无蛋进擦云选蛋分包
const petApiMock = {
  listPets: async () => {
    listPetsCalls += 1;
    if (listPetsError) throw listPetsError;
    return listPetsResult;
  }
};

const app = {
  globalData: { userId: null, hasPhone: null, welcomeCompleted: false },
  async ensureLogin() {
    ensureCalls += 1;
    return ensureSession;
  },
  applySession(session) {
    this.globalData.userId = session ? session.userId : null;
    this.globalData.hasPhone = session ? session.hasPhone : null;
  }
};

Module._load = function (request, parent, isMain) {
  if (parent && parent.filename === welcomePath) {
    if (request === '../../utils/auth') return authMock;
    if (request === '../../utils/pet-api') return petApiMock;
    if (request === '../../utils/nfc-claim-intent') return nfcIntentMock;
    if (request === '../../utils/share-invite') {
      throw new Error('share-invite must not be required from welcome.js after ticket 03');
    }
  }
  return originalLoad.call(this, request, parent, isMain);
};

global.Page = (config) => { pageConfig = config; };
global.getApp = () => app;
global.wx = {
  switchTab({ url }) { switchedTo = url; },
  redirectTo({ url }) { redirectTo = url; },
  navigateTo({ url }) { navigatedTo = url; }
};

function makePage() {
  return {
    ...pageConfig,
    data: { ...pageConfig.data },
    setData(changes) {
      this.data = { ...this.data, ...changes };
    }
  };
}

function resetScenario() {
  ensureCalls = 0;
  switchedTo = null;
  redirectTo = null;
  navigatedTo = null;
  ensureSession = null;
  cachedSession = null;
  cachedExpired = false;
  pendingIntent = null;
  listPetsResult = [];
  listPetsError = null;
  listPetsCalls = 0;
  app.globalData = { userId: null, hasPhone: null, welcomeCompleted: false };
}

async function run() {
  require('./welcome');
  assert.ok(pageConfig, 'welcome page should be registered');

  // 同步路径：本地已有有效未绑定会话停留欢迎页，不调用 ensureLogin
  resetScenario();
  cachedSession = { userId: 42, hasPhone: false };
  cachedExpired = false;
  const syncPage = makePage();
  await syncPage.onLoad();
  assert.strictEqual(switchedTo, null, 'cached valid unbound session stays on welcome');
  assert.strictEqual(ensureCalls, 0, 'synchronous path should not call ensureLogin');
  assert.strictEqual(syncPage.data.ready, true, 'ready is rendered for valid unbound session');
  assert.strictEqual(syncPage.data.hasPendingInvite, undefined,
    'welcome no longer tracks pending invite state (ticket 03)');

  // 异步路径：本地无 session，静默登录后未绑定手机号 → 停留欢迎页
  resetScenario();
  ensureSession = { userId: 42, hasPhone: false };
  const asyncUnboundPage = makePage();
  await asyncUnboundPage.onLoad();
  assert.strictEqual(switchedTo, null, 'user after silent login without phone stays on welcome');
  assert.strictEqual(asyncUnboundPage.data.ready, true, 'ready set to true for async login');
  assert.strictEqual(asyncUnboundPage.data.hasPendingInvite, undefined,
    'welcome no longer surfaces pending invite copy (ticket 03)');

  // 异步路径：本地无 session，静默登录后已绑定手机号 → 跳转首页
  resetScenario();
  ensureSession = { userId: 42, hasPhone: true };
  const asyncPhonePage = makePage();
  await asyncPhonePage.onLoad();
  assert.strictEqual(switchedTo, '/pages/home/home', 'user after silent login with phone enters home');
  assert.strictEqual(asyncPhonePage.data.ready, true, 'ready set to true for async login');

  // 点击入口：无蛋 → 进入擦云选蛋分包
  resetScenario();
  const entered = makePage();
  await entered.onEnterIsland();
  assert.strictEqual(navigatedTo, '/pre-hatch/pages/island/island', 'entry without pet enters the island flow');
  assert.strictEqual(switchedTo, null, 'entry without pet does not switchTab to home');
  assert.strictEqual(listPetsCalls, 1, 'entry queries the pet list once');
  assert.strictEqual(app.globalData.welcomeCompleted, true, 'entry button marks welcome as completed');

  // 点击入口：已有蛋宝宝 → 跳过认领仪式进首页
  resetScenario();
  listPetsResult = [{ id: 'pet-1' }];
  const enteredWithPet = makePage();
  await enteredWithPet.onEnterIsland();
  assert.strictEqual(switchedTo, '/pages/home/home', 'entry with an existing pet goes straight home');
  assert.strictEqual(navigatedTo, null, 'existing pet skips the island flow');

  // 点击入口：列表拉取失败 → 兜底回首页（空态仍有入口）
  resetScenario();
  listPetsError = new Error('network');
  const enteredOnError = makePage();
  await enteredOnError.onEnterIsland();
  assert.strictEqual(switchedTo, '/pages/home/home', 'failed list request falls back to home');

  // NFC意图 + 已绑定手机号（同步路径）→ 跳转领取页
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  cachedExpired = false;
  pendingIntent = { type: 'NFC_CLAIM', claimRef: 'ABCDEFGHIJ1234567890_-' };
  const nfcSyncPage = makePage();
  await nfcSyncPage.onLoad();
  assert.strictEqual(redirectTo, '/pages/nfc-claim/nfc-claim', 'NFC intent + phone bound navigates to claim page');
  assert.strictEqual(switchedTo, null, 'NFC intent should not switchTab to home');
  assert.strictEqual(app.globalData.welcomeCompleted, true, 'NFC navigation marks welcome completed');

  // NFC意图 + 异步登录后已绑定手机号 → 跳转领取页
  resetScenario();
  ensureSession = { userId: 42, hasPhone: true };
  pendingIntent = { type: 'NFC_CLAIM', claimRef: 'ABCDEFGHIJ1234567890_-' };
  const nfcAsyncPage = makePage();
  await nfcAsyncPage.onLoad();
  assert.strictEqual(redirectTo, '/pages/nfc-claim/nfc-claim', 'NFC intent after async login navigates to claim page');
  assert.strictEqual(switchedTo, null, 'NFC intent after async login should not switchTab to home');

  // NFC意图 + 无手机号（同步路径）→ 优先进入领取页
  resetScenario();
  cachedSession = { userId: 42, hasPhone: false };
  cachedExpired = false;
  pendingIntent = { type: 'NFC_CLAIM', claimRef: 'ABCDEFGHIJ1234567890_-' };
  const nfcNoPhonePage = makePage();
  await nfcNoPhonePage.onLoad();
  assert.strictEqual(redirectTo, '/pages/nfc-claim/nfc-claim', 'NFC intent without phone enters claim page');
  assert.strictEqual(switchedTo, null, 'NFC intent without phone does not switchTab');

  // NFC意图 + 异步登录后无手机号 → 优先进入领取页
  resetScenario();
  ensureSession = { userId: 42, hasPhone: false };
  pendingIntent = { type: 'NFC_CLAIM', claimRef: 'ABCDEFGHIJ1234567890_-' };
  const nfcAsyncNoPhonePage = makePage();
  await nfcAsyncNoPhonePage.onLoad();
  assert.strictEqual(redirectTo, '/pages/nfc-claim/nfc-claim', 'NFC intent after async login without phone enters claim page');
  assert.strictEqual(switchedTo, null, 'NFC intent after async login without phone does not switchTab');

  // 点击入口 + NFC意图 → 进入领取页而非首页
  resetScenario();
  pendingIntent = { type: 'NFC_CLAIM', claimRef: 'ABCDEFGHIJ1234567890_-' };
  const nfcEnterPage = makePage();
  await nfcEnterPage.onEnterIsland();
  assert.strictEqual(redirectTo, '/pages/nfc-claim/nfc-claim', 'entry button with NFC intent enters claim page');
  assert.strictEqual(switchedTo, null, 'entry button with NFC intent does not switchTab');
  assert.strictEqual(listPetsCalls, 0, 'NFC intent short-circuits before querying pets');
  assert.strictEqual(app.globalData.welcomeCompleted, true, 'entry button with NFC intent marks welcome completed');

  // 无NFC意图 + 已绑定手机号 → 正常跳转首页
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  cachedExpired = false;
  pendingIntent = null;
  const noNfcPage = makePage();
  await noNfcPage.onLoad();
  assert.strictEqual(switchedTo, '/pages/home/home', 'no NFC intent navigates to home');
  assert.strictEqual(redirectTo, null, 'no NFC intent does not redirectTo');

  console.log('welcome.test.js: ALL PASS');
}

run().finally(() => {
  Module._load = originalLoad;
  global.Page = originalPage;
  global.getApp = originalGetApp;
  global.wx = originalWx;
  Date.now = originalNow;
});
