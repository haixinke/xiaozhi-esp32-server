const assert = require('assert');
const fs = require('fs');
const path = require('path');
const Module = require('module');

const pageDir = __dirname;
const pagePath = require.resolve('./album');
const template = fs.readFileSync(path.join(pageDir, 'album.wxml'), 'utf8');
// WXML 必须把 petId 放进 dataset，否则点击跳转缺参数
assert.match(template, /data-pet-id="\{\{item\.petId\}\}"/, '卡片点击必须携带 petId');
// WXML 必须按 gapBefore 加 gap-before 类，相邻破壳卡才有额外间距
assert.match(template, /item\.gapBefore \? 'gap-before'/, '卡片必须支持 gapBefore 间距类');

let pageConfig = null;
let petsProvider = null;
let listPetsResult = null;
let listPetsError = null;
let navigateToUrl = null;
let refreshSequence = 0;
// 受控延迟的 listPets 队列：每项是一个 () => Promise，供乱序测试注入
const pendingListPets = [];

const storage = new Map();
global.wx = {
  getStorageSync(key) { return storage.has(key) ? storage.get(key) : ''; },
  setStorageSync(key, value) { storage.set(key, value); },
  removeStorageSync(key) { storage.delete(key); },
  navigateTo(options) { navigateToUrl = options.url; }
};

const originalLoad = Module._load;
Module._load = function (request, parent, isMain) {
  if (request === '../../utils/phone-gate') return { withPhoneGate: (definition) => definition };
  if (parent && parent.filename === pagePath) {
    if (request === '../../utils/pet-store') {
      const store = {
        getPetById: (petId) => (petsProvider ? petsProvider.find((p) => String(p.id) === String(petId)) || null : null),
        getAllPets: () => (petsProvider ? petsProvider.slice() : []),
        eggNoLabel: (pet) => {
          const no = pet && pet.eggNo;
          return Number.isFinite(no) && no > 0 ? `NO.${String(no).padStart(2, '0')}` : '';
        },
        refreshPets: async () => {
          const sequence = ++refreshSequence;
          if (listPetsError) throw listPetsError;
          const list = pendingListPets.length ? await pendingListPets.shift()() : listPetsResult;
          if (sequence !== refreshSequence) return null;
          if (!Array.isArray(list)) throw new Error('invalid list');
          petsProvider = list.map((vo) => ({ id: vo.id, prototype: vo.prototype, name: vo.nickname || '', collectionCards: vo.collectionCards || [] }));
          return { pets: petsProvider };
        }
      };
      return store;
    }

  }
  return originalLoad.call(this, request, parent, isMain);
};

global.Page = (config) => { pageConfig = config; };

function makePage() {
  return {
    ...Object.fromEntries(Object.entries(pageConfig).filter(([, value]) => typeof value === 'function')),
    data: JSON.parse(JSON.stringify(pageConfig.data)),
    setData(changes) { this.data = { ...this.data, ...changes }; }
  };
}

(async () => {
  require('./album');
  assert.ok(pageConfig, 'album page should be registered');

  // --- 多宠物聚合：拍平所有宠物的收藏卡，按 createDate 正序，tie 按 sortOrder 升序 ---
  petsProvider = [
    {
      id: 'pet-a', prototype: '锦鲤', name: '小金', eggNo: 100,
      collectionCards: [
        { id: 'c1', brief: '首卡', source: 'HATCH', createDate: '2026-10-01 10:00:00', sortOrder: 0 },
        { id: 'c2', brief: '第二张', source: 'PHOTO', createDate: '2026-10-03 09:00:00', sortOrder: 1 }
      ]
    },
    {
      id: 'pet-b', prototype: '玉兔', name: '小玉', eggNo: 7,
      collectionCards: [
        { id: 'c3', brief: '兔首卡', source: 'HATCH', createDate: '2026-10-03 09:00:00', sortOrder: 0 }
      ]
    }
  ];
  listPetsResult = null;
  listPetsError = new Error('network unavailable');
  const page = makePage();
  await page.onShow();

  // 网络失败时回退缓存渲染（Q3）
  assert.strictEqual(page.data.cards.length, 3, '全部宠物的卡都被聚合');
  assert.strictEqual(page.data.cards[0].id, 'c1', 'createDate 最早的排最前');
  assert.strictEqual(page.data.cards[2].id, 'c2', 'createDate 正序，最晚排最后');
  // createDate 相同的 c2 与 c3：tie 按 sortOrder 升序 → c3(0) 在 c2(1) 前
  assert.strictEqual(page.data.cards[1].id, 'c3', 'tie-break by sortOrder asc');
  assert.strictEqual(page.data.cards[0].name, '小金', '每张卡带所属宠物名');
  assert.strictEqual(page.data.cards[1].name, '小玉', '每张卡带所属宠物名 (2)');
  assert.strictEqual(page.data.cards[1].petId, 'pet-b', '每张卡带 petId 供跳转');
  assert.strictEqual(page.data.cards[0].index, 0, 'index 为该宠物 collectionCards 内下标');

  // --- 破壳首卡编号：按归属宠物取编号，仅 HATCH 卡展示，三位数保留完整 ---
  assert.strictEqual(page.data.cards[0].eggNoLabel, 'NO.100', 'pet-a 破壳首卡带自己编号 NO.100');
  assert.strictEqual(page.data.cards[1].eggNoLabel, 'NO.07', 'pet-b 破壳首卡带自己编号 NO.07，个位数补零');
  assert.strictEqual(page.data.cards[2].eggNoLabel, '', '非 HATCH 卡不展示编号');

  // --- gapBefore：相邻两张都是破壳卡时，后一张带间距标记 ---
  assert.strictEqual(page.data.cards[0].gapBefore, false, '首张卡无 gapBefore');
  assert.strictEqual(page.data.cards[1].gapBefore, true, 'c3 与前一卡 c1 都是 HATCH，加间距');
  assert.strictEqual(page.data.cards[2].gapBefore, false, 'c2 非 HATCH，不加间距');

  // --- 跳转：单卡页带 petId（Q1）---
  // WXML 用 data-pet-id，dataset 归一化为 camelCase petId
  page.onOpen({ currentTarget: { dataset: { index: 1, petId: 'pet-a' } } });
  assert.strictEqual(
    navigateToUrl,
    '/pages/collection-card/collection-card?petId=pet-a&index=1',
    '跳转单卡页必须带 petId 与该宠物内的 index'
  );

  // --- 空宠物/空卡 ---
  petsProvider = [{ id: 'pet-c', prototype: '玉兔', name: '蛋蛋', collectionCards: [] }];
  const emptyPage = makePage();
  await emptyPage.onShow();
  assert.strictEqual(emptyPage.data.cards.length, 0, '无卡宠物不产生条目');
  assert.match(template, /卡册还是空的/, '空态文案保留');

  // --- 无编号历史宠物（eggNo 缺失的旧缓存）：首卡不渲染编号，沿用既有行为 ---
  petsProvider = [
    { id: 'pet-hist', prototype: '玉兔', name: '老兔', collectionCards: [{ id: 'ch', brief: '历史首卡', source: 'HATCH', createDate: '2026-09-01 08:00:00', sortOrder: 0 }] }
  ];
  listPetsResult = null;
  listPetsError = new Error('network unavailable');
  const histPage = makePage();
  await histPage.onShow();
  assert.strictEqual(histPage.data.cards.length, 1, '历史首卡仍展示');
  assert.strictEqual(histPage.data.cards[0].eggNoLabel, '', '无编号历史宠物首卡不渲染编号');
  // 卡册条目编号文案：有编号时拼接 "破壳首卡 · NO.xx"
  assert.match(template, /item\.eggNoLabel \? ' · ' \+ item\.eggNoLabel : ''/, '卡册条目按 eggNoLabel 拼接编号');
  listPetsError = null;

  // --- 网络刷新成功：按服务端列表重建缓存 ---
  petsProvider = [];
  listPetsError = null;
  listPetsResult = [
    { id: 'pet-a', prototype: '锦鲤', nickname: '小金', collectionCards: [{ id: 'c1', createDate: '2026-09-01 08:00:00', sortOrder: 0 }] }
  ];
  const refreshedPage = makePage();
  await refreshedPage.onShow();
  assert.strictEqual(refreshedPage.data.cards.length, 1, '刷新成功后按接口数据渲染');
  assert.strictEqual(refreshedPage.data.cards[0].name, '小金', '刷新后 pet 名取自后端 nickname');

  // --- 服务端删除宠物：重建后幽灵宠物不残留 ---
  listPetsResult = [];
  const afterDeletePage = makePage();
  await afterDeletePage.onShow();
  assert.strictEqual(afterDeletePage.data.cards.length, 0, '空宠物列表重建缓存后卡册清空');

  // --- 乱序防护：慢的旧响应晚到不得重建缓存 ---
  petsProvider = [{ id: 'pet-z', name: '旧宠', collectionCards: [{ id: 'cz', createDate: '2026-01-01 00:00:00', sortOrder: 0 }] }];
  listPetsResult = null;
  listPetsError = null;
  let resolveOld;
  // 两次 onShare：第一次挂起（慢），第二次立即返回空列表（快）
  pendingListPets.push(() => new Promise((resolve) => { resolveOld = resolve; }));
  pendingListPets.push(() => Promise.resolve([]));
  const racingPage = makePage();
  const first = racingPage.onShow();
  const second = racingPage.onShow();
  // 快的新响应先落地（清空缓存），慢的旧响应后到（带幽灵宠物）
  await second;
  resolveOld([{ id: 'pet-ghost', collectionCards: [] }]);
  await first;
  assert.strictEqual(petsProvider.length, 0, '旧响应不重建缓存（乱序丢弃）');

  console.log('album.test.js: ALL PASS');
})().finally(() => {
  Module._load = originalLoad;
  delete require.cache[pagePath];
}).catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
