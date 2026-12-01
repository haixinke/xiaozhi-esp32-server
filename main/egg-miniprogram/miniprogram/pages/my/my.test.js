const assert = require('assert');
const fs = require('fs');
const path = require('path');
const Module = require('module');

const pagePath = require.resolve('./my');
const originalLoad = Module._load;
const originalPage = global.Page;
const originalWx = global.wx;

let pageConfig;

Module._load = function (request, parent, isMain) {
  if (request === '../../utils/phone-gate') return { withPhoneGate: (definition) => definition };
  if (parent && parent.filename === pagePath) {
    if (request === '../../utils/pet-store') {
      return { getUser: () => null, getPet: () => null, syncUserProfile() {} };
    }
    if (request === '../../utils/request') return { get: () => Promise.resolve(null) };
    if (request === '../../utils/invite-api') {
      throw new Error('invite-api must not be required from my.js after ticket 03');
    }
  }
  return originalLoad.call(this, request, parent, isMain);
};

global.Page = (config) => { pageConfig = config; };
global.wx = {
  hideShareMenu() {},
  showShareMenu() {},
  navigateTo() {}
};

function makePage() {
  return {
    ...Object.fromEntries(Object.entries(pageConfig).filter(([, value]) => typeof value === 'function')),
    data: { ...pageConfig.data },
    setData(changes) { this.data = { ...this.data, ...changes }; }
  };
}

(async () => {
  require('./my');
  assert.ok(pageConfig, 'my page should be registered');

  //  ticket 03: 「我的激活码」入口与所有邀请码逻辑下线
  const template = fs.readFileSync(path.join(__dirname, 'my.wxml'), 'utf8');
  assert.ok(!template.includes('我的激活码'),
    'my page must drop the 「我的激活码」 menu entry');
  assert.ok(!template.includes('onNavCodes'),
    'my page must drop the onNavCodes handler binding');
  // 菜单原顺序保留：卡册 → 对话记录 → 系统设置 → 帮助中心
  const albumIdx = template.indexOf('我的卡册');
  const chatIdx = template.indexOf('对话记录');
  const settingsIdx = template.indexOf('系统设置');
  const helpIdx = template.indexOf('帮助中心');
  assert.ok(albumIdx > 0 && chatIdx > albumIdx && settingsIdx > chatIdx && helpIdx > settingsIdx,
    'my page menu order must remain 卡册 → 对话记录 → 系统设置 → 帮助中心');

  // ticket 03: 分享不再携带邀请码，也不再等待任何异步"取码"过程
  const page = makePage();
  assert.deepStrictEqual(
    page.onShareAppMessage(),
    {
      title: '一起来养蛋宝宝吧',
      path: '/pages/home/home?v=1&source=home_share'
    },
    'friend sharing must be a plain home share without an invitation code'
  );
  assert.deepStrictEqual(
    page.onShareTimeline(),
    { title: '一起来养蛋宝宝吧' },
    'timeline sharing must not carry an invitation code'
  );
  assert.strictEqual(page.data.shareReady, undefined,
    'shareReady gating must be removed when the invite lookup is gone');
  assert.strictEqual(typeof page.prepareShare, 'undefined',
    'prepareShare must be removed when the invite lookup is gone');
  assert.strictEqual(typeof page.loadShareInviteCode, 'undefined',
    'loadShareInviteCode must be removed when the invite lookup is gone');
  assert.strictEqual(typeof page.isUsableShareInvite, 'undefined',
    'isUsableShareInvite must be removed when the invite lookup is gone');
  assert.strictEqual(typeof page.onNavCodes, 'undefined',
    'onNavCodes must be removed with the 我的激活码 entry');

  console.log('my.test.js: ALL PASS');
})().finally(() => {
  Module._load = originalLoad;
  global.Page = originalPage;
  global.wx = originalWx;
  delete require.cache[pagePath];
}).catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
