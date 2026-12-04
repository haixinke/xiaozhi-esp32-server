const assert = require('assert');
const fs = require('fs');
const path = require('path');
const Module = require('module');

const pageDir = __dirname;
const pagePath = require.resolve('./collection-card');
const template = fs.readFileSync(path.join(pageDir, 'collection-card.wxml'), 'utf8');
const styles = fs.readFileSync(path.join(pageDir, 'collection-card.wxss'), 'utf8');
const script = fs.readFileSync(path.join(pageDir, 'collection-card.js'), 'utf8');
const originalLoad = Module._load;
const originalPage = global.Page;

let pageConfig;

Module._load = function (request, parent, isMain) {
  if (request === '../../utils/phone-gate') return { withPhoneGate: (definition) => definition };
  if (parent && parent.filename === pagePath) {
    if (request === '../../utils/pet-store') {
      return {
        getPet: () => null,
        getPetById: (petId) => {
          if (petId === 'pet-b') {
            return { id: 'pet-b', prototype: '玉兔', name: '小玉', hatchedAt: Date.now(), collectionCards: [{ id: 'c3', brief: '兔首卡', style: '锦' }] };
          }
          if (petId === 'pet-nfc') {
            // NFC 领取宠物：破壳首卡带真实领取编号
            return { id: 'pet-nfc', prototype: '锦鲤', name: '小金', eggNo: 7, hatchedAt: Date.now(), collectionCards: [{ id: 'c9', source: 'HATCH', brief: '锦鲤首卡' }] };
          }
          if (petId === 'pet-free') {
            // 免费/历史宠物：无编号，首卡回退旧编号，页面不渲染编号行
            return { id: 'pet-free', prototype: '玉兔', name: '小免', eggNo: null, hatchAt: Date.now(), collectionCards: [{ id: 'c8', source: 'HATCH', brief: '免费首卡' }] };
          }
          return null;
        },
        todayKey: () => '2026-10-04',
        eggNoLabel: (pet) => {
          const no = pet && pet.eggNo;
          return Number.isFinite(no) && no > 0 ? `NO.${String(no).padStart(2, '0')}` : '';
        },
        cardSerial: () => 'EGG-KOI-20261004-000001'
      };
    }
    if (request === '../../utils/invite-api') {
      throw new Error('invite-api must not be required from collection-card.js after ticket 03');
    }
  }
  return originalLoad.call(this, request, parent, isMain);
};

global.Page = (config) => { pageConfig = config; };

function makePage() {
  return {
    ...Object.fromEntries(Object.entries(pageConfig).filter(([, value]) => typeof value === 'function')),
    data: {
      ...pageConfig.data,
      card: { name: '蛋宝宝', serial: '001' }
    },
    setData(changes) { this.data = { ...this.data, ...changes }; }
  };
}

// 性别必须用 SVG 图标渲染：iOS 真机对 ♀/♂ 强制回退到符号/emoji 字体且基线偏低，
// 字体方案（去 FE0F、调行高）均无法垂直居中；未知性别回退文本 genderLabel
assert.match(
  template,
  /<view wx:if="{{genderClass}}" class="gender-icon {{genderClass}}" aria-label="{{genderLabel}}"><\/view>/,
  '性别必须通过 gender-icon SVG 图标展示'
);
assert.match(
  template,
  /<text wx:else class="stat-value">{{genderLabel}}<\/text>/,
  '未知性别必须回退到文本 genderLabel'
);
assert.match(styles, /\.gender-icon--female \{ background-image: url\("data:image\/svg\+xml/, '女性图标必须是内联 SVG');
assert.match(styles, /\.gender-icon--male \{ background-image: url\("data:image\/svg\+xml/, '男性图标必须是内联 SVG');
// 星座符号（♈ 等）仍是字符渲染，必须保留放开裁切的修饰类，避免 iOS 裁掉下半截
assert.match(
  styles,
  /\.stat-value--symbol \{ overflow: visible; line-height: normal; \}/,
  '符号修饰类必须放开 overflow 裁切并使用自然行高'
);
// genderLabel 仅供 Canvas 分享卡与文本回退，必须是文本形态 ♀/♂（不带 U+FE0F）
assert.match(script, /if \(value === 'FEMALE'\) return '♀';/, '女性文本回退必须是文本形态♀');
assert.match(script, /if \(value === 'MALE'\) return '♂';/, '男性文本回退必须是文本形态♂');
assert.doesNotMatch(script, /\ufe0f/, '性别符号不得带 U+FE0F 变体选择符');
assert.match(script, /function genderClass\(value\)/, '必须提供 genderClass 映射 SVG 图标修饰类');
assert.match(
  template,
  /<button wx:if="{{shareReady}}" class="secondary" open-type="share">分享给好友<\/button>/,
  'share button must remain rendered once the page is ready'
);
// 破壳首卡编号行：仅有编号(wx:if)时渲染，无编号的历史/免费卡不渲染
assert.match(
  template,
  /<text wx:if="{{card\.eggNoLabel}}" class="egg-no">{{card\.eggNoLabel}}<\/text>/,
  '破壳首卡必须按 eggNoLabel 条件渲染编号行'
);

(async () => {
  require('./collection-card');
  assert.ok(pageConfig, 'collection-card page should be registered');

// --- onLoad 按 petId 定位宠物（"我的卡册"跨宠物跳转）---
const wxStubs = {
  toastTitles: [],
  navigateBackCount: 0,
  shareMenus: []
};
global.wx = {
  getStorageSync() { return ''; },
  showToast(options) { wxStubs.toastTitles.push(options.title); },
  navigateBack() { wxStubs.navigateBackCount += 1; },
  hideShareMenu(options) { wxStubs.shareMenus.push(options); },
  showShareMenu() {}
};
const onLoadPage = {
  ...Object.fromEntries(Object.entries(pageConfig).filter(([, value]) => typeof value === 'function')),
  data: { ...pageConfig.data },
  setData(changes) { this.data = { ...this.data, ...changes }; }
};
onLoadPage.onLoad({ petId: 'pet-b', index: '0' });
assert.strictEqual(onLoadPage.data.card.id, 'c3', 'onLoad 按 petId 取到对应宠物的卡');
assert.strictEqual(onLoadPage.data.card.name, '小玉', '卡片展示所属宠物名');
assert.strictEqual(onLoadPage.data.pet.name, '小玉', 'pet 为 petId 对应宠物');
wxStubs.toastTitles.length = 0;
onLoadPage.onLoad({ petId: 'pet-x', index: '0' });
assert.strictEqual(wxStubs.toastTitles[0], '收藏卡信息已更新，请刷新后重试', 'petId 未命中缓存时提示并返回，不回退激活宠物');
// navigateBack 有 600ms 延迟，等它触发后再断言
await new Promise((resolve) => setTimeout(resolve, 700));
assert.strictEqual(wxStubs.navigateBackCount, 1, '无卡时返回上一页');

// --- 破壳首卡编号：NFC 宠物展示 NO.xx，无编号宠物回退旧编号且不渲染编号行 ---
const nfcPage = {
  ...Object.fromEntries(Object.entries(pageConfig).filter(([, value]) => typeof value === 'function')),
  data: { ...pageConfig.data },
  setData(changes) { this.data = { ...this.data, ...changes }; }
};
nfcPage.onLoad({ petId: 'pet-nfc', index: '0' });
assert.strictEqual(nfcPage.data.card.eggNoLabel, 'NO.07', 'NFC 首卡展示真实领取编号');
assert.strictEqual(nfcPage.data.card.serial, 'NO.07', 'NFC 首卡分享编号用 NO.xx 而非旧编号');

const freePage = {
  ...Object.fromEntries(Object.entries(pageConfig).filter(([, value]) => typeof value === 'function')),
  data: { ...pageConfig.data },
  setData(changes) { this.data = { ...this.data, ...changes }; }
};
freePage.onLoad({ petId: 'pet-free', index: '0' });
assert.strictEqual(freePage.data.card.eggNoLabel, '', '无编号宠物不渲染编号行');
assert.strictEqual(freePage.data.card.serial, 'EGG-KOI-20261004-000001', '无编号首卡回退旧编号');
delete global.wx;

  const sharePage = makePage();
  // ticket 03: 邀请码下线，分享统一为普通首页路径
  sharePage.setData({ shareReady: true });
  assert.deepStrictEqual(
    sharePage.onShareAppMessage(),
    {
      title: '我孵化了蛋宝宝，编号 001',
      path: '/pages/home/home?v=1&source=home_share'
    },
    'friend sharing must be a plain home share without an invitation code'
  );
  assert.deepStrictEqual(
    sharePage.onShareTimeline(),
    { title: '我孵化了蛋宝宝，编号 001' },
    'timeline sharing must not carry an invitation code'
  );

  const gatedSharePage = makePage();
  gatedSharePage.setData({ shareReady: false });
  assert.strictEqual(gatedSharePage.onShareAppMessage(), false,
    'friend sharing stays gated off until shareReady flips true');

  console.log('collection-card.test.js: ALL PASS');
})().finally(() => {
  Module._load = originalLoad;
  global.Page = originalPage;
  delete require.cache[pagePath];
}).catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
