const assert = require('assert');

const storage = new Map();
global.wx = {
  getStorageSync(key) { return storage.has(key) ? storage.get(key) : ''; },
  setStorageSync(key, value) { storage.set(key, value); },
  removeStorageSync(key) { storage.delete(key); }
};

const petStore = require('./pet-store');

const accountKeys = [
  'eggbaby_mvp_pet_v1',
  'eggbaby_mvp_user_v1',
  'eggbaby_mvp_identity_v1',
  'eggbaby_active_pet_v1',
  'eggbaby_profile_v1',
  'eggbaby_deregister_request_v1'
];

accountKeys.forEach((key) => storage.set(key, { value: key }));
storage.set('eggbaby_theme', 'light');

petStore.clearAccountData();

accountKeys.forEach((key) => assert.strictEqual(storage.has(key), false,
  `account key ${key} should be removed`));
assert.strictEqual(storage.get('eggbaby_theme'), 'light',
  'non-account preference should be preserved');

// --- savePetFromVO: 字段映射与 stage 派生 ---
petStore.saveUser({ id: 42, nickname: '蛋友' });

const now = Date.now();
const hatchDurationMs = 24 * 60 * 60 * 1000;
const HATCH_TOTAL_MINUTES = 24 * 60;
const pad2 = (n) => String(n).padStart(2, '0');
const dateKey = (ms) => {
  const d = new Date(ms);
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`;
};
const todayStr = dateKey(now);
const eggVO = {
  id: 'pet-1',
  userId: 42,
  deviceId: null,
  nickname: '',
  hatchStatus: 'EGG',
  hatchStartTime: new Date(now).toISOString(),
  expectedHatchTime: new Date(now + hatchDurationMs).toISOString(),
  acceleratedMinutes: 0,
  prototype: '锦鲤',
  createDate: new Date(now).toISOString(),
  todayMood: '开心',
  todayMoodSentence: '蛋壳里传来轻轻的回应。',
  todayMoodDate: todayStr
};
const egg = petStore.savePetFromVO(eggVO);
assert.strictEqual(egg.id, 'pet-1', 'savePetFromVO maps id');
assert.strictEqual(egg.prototype, '锦鲤', 'savePetFromVO maps prototype');
assert.strictEqual(egg.name, '', 'savePetFromVO maps empty nickname');
assert.strictEqual(egg.progress, 0, 'no accelerated minutes -> 0% progress');
assert.strictEqual(egg.hatchStatus, 'EGG', 'savePetFromVO maps hatchStatus');
assert.strictEqual(egg.hatchAt, now + hatchDurationMs, 'hatchAt derived from expectedHatchTime');
assert.strictEqual(egg.collectionCards.length, 0, 'EGG has empty collectionCards');
assert.strictEqual(egg.todayMood, '开心', 'savePetFromVO maps todayMood');
assert.strictEqual(petStore.getActivePetId(), 'pet-1', 'activePetId set on save');

// stage: EGG + 距破壳恰为 24h 基线 -> soon（hatchAt - now <= DAY，正好压线）
assert.strictEqual(petStore.getStage(egg), 'soon', 'EGG at 24h baseline -> soon');
// stage: EGG + 即将破壳(<=1天) -> soon
const soonVO = { ...eggVO, expectedHatchTime: new Date(now + 3 * 60 * 60 * 1000).toISOString() };
const soonPet = petStore.savePetFromVO(soonVO);
assert.strictEqual(petStore.getStage(soonPet), 'soon', 'EGG within 1 day -> soon');
// stage: EGG + 已到破壳时间 -> ready
const readyVO = { ...eggVO, expectedHatchTime: new Date(now - 1000).toISOString() };
const readyPet = petStore.savePetFromVO(readyVO);
assert.strictEqual(petStore.getStage(readyPet), 'ready', 'EGG past expected -> ready');
// stage: 已破壳 -> hatched
const hatchedVO = { ...eggVO, hatchStatus: 'HATCHED', expectedHatchTime: new Date(now - 8 * 24 * 60 * 60 * 1000).toISOString() };
const hatchedPet = petStore.savePetFromVO(hatchedVO);
assert.strictEqual(petStore.getStage(hatchedPet), 'hatched', 'HATCHED -> hatched');

// progress 派生: acceleratedMinutes=720 -> round(720/1440*100)=50
const partialVO = { ...eggVO, acceleratedMinutes: 720 };
const partialPet = petStore.savePetFromVO(partialVO);
assert.strictEqual(partialPet.progress, 50, 'progress derived from acceleratedMinutes');
// 50% 进度时距破壳恰为 24h，hatchAt - now <= DAY 压线 -> soon（单轨 Model X 下 soon 优先于 hatching）
assert.strictEqual(petStore.getStage(partialPet), 'soon', 'progress>0 within 24h -> soon');

// getDailyStatus 优先用后端 mood(todayMoodDate 为今天)
petStore.savePetFromVO(eggVO);
const daily = petStore.getDailyStatus();
assert.strictEqual(daily.mood, '开心', 'getDailyStatus prefers backend todayMood');
assert.strictEqual(daily.line, '蛋壳里传来轻轻的回应。', 'getDailyStatus uses backend sentence');
assert.strictEqual(daily.source, 'backend', 'getDailyStatus marked backend source');

// 跨天旧缓存：todayMoodDate 是昨天 → 不能再用后端旧心情，防止“今日状态三天不变”
const staleMoodVO = { ...eggVO, todayMood: '低落', todayMoodSentence: '它今天有一点点没精神。', todayMoodDate: dateKey(now - 24 * 60 * 60 * 1000) };
petStore.savePetFromVO(staleMoodVO);
const staleDaily = petStore.getDailyStatus();
assert.notStrictEqual(staleDaily.source, 'backend', 'stale todayMoodDate must not be served as backend mood');

// getCountdown 用 expectedHatchTime
assert.ok(petStore.getCountdown(egg).includes('还剩'), 'getCountdown returns remaining text');

// 无后端心情时走本地 fallback
const noMoodVO = { ...eggVO, todayMood: '', todayMoodSentence: '' };
petStore.savePetFromVO(noMoodVO);
const fallbackDaily = petStore.getDailyStatus();
assert.ok(fallbackDaily, 'getDailyStatus local fallback returns a status');
assert.notStrictEqual(fallbackDaily.source, 'backend', 'fallback not marked backend');

// savePetFromVO 不得把 recordTouch 写入的互动时间重置回 createdAt，
// 否则老宠物本地 fallback 心情 inactiveDays 恒大 → 永远"低落"
const oldPetVO = {
  ...eggVO,
  createDate: new Date(now - 10 * 24 * 60 * 60 * 1000).toISOString(),
  hatchStartTime: new Date(now - 10 * 24 * 60 * 60 * 1000).toISOString()
};
petStore.savePetFromVO(oldPetVO);
petStore.recordTouch();
const refreshed = petStore.savePetFromVO(oldPetVO);
assert.ok(refreshed.lastInteractionAt >= now, 'savePetFromVO preserves recordTouch lastInteractionAt');

petStore.clearAccountData();
assert.strictEqual(petStore.getActivePetId(), null, 'activePetId cleared on account clear');

// --- savePetFromVO: 破壳后身份字段映射 ---
const hatchedIdentityVO = {
  ...eggVO,
  hatchStatus: 'HATCHED',
  expectedHatchTime: new Date(now - 8 * 24 * 60 * 60 * 1000).toISOString(),
  hatchedAt: new Date(now - 8 * 24 * 60 * 60 * 1000).toISOString(),
  bazi: '庚子', wuxing: '金水', zodiac: 'aquarius',
  mbti: 'ENFP', personality: '热烈又好奇', personalityBrief: '好运小福星',
  gender: 'FEMALE', bloodType: 'A', avatarUrl: 'https://img/koi.png',
  sceneUrl: 'https://oss.eggbabe.com/default-scenes/fish/scenes-fish-3.jpg',
  todayMoodDate: petStore.todayKey()
};
const hatchedIdentity = petStore.savePetFromVO(hatchedIdentityVO);
assert.strictEqual(hatchedIdentity.bazi, '庚子', 'maps bazi');
assert.strictEqual(hatchedIdentity.mbti, 'ENFP', 'maps mbti');
assert.strictEqual(hatchedIdentity.personality, '热烈又好奇', 'maps personality');
assert.strictEqual(hatchedIdentity.gender, 'FEMALE', 'maps gender');
assert.strictEqual(hatchedIdentity.bloodType, 'A', 'maps bloodType');
assert.strictEqual(hatchedIdentity.avatarUrl, 'https://img/koi.png', 'maps avatarUrl');
assert.strictEqual(hatchedIdentity.sceneUrl, 'https://oss.eggbabe.com/default-scenes/fish/scenes-fish-3.jpg', 'maps sceneUrl');
assert.strictEqual(hatchedIdentity.zodiac, '水瓶座', 'maps zodiac');

// collectionCards 映射
const cardsVO = {
  ...hatchedIdentityVO,
  collectionCards: [{ id: 'card-1', imageUrl: 'https://img/card.png', brief: 'test', source: 'HATCH', sortOrder: 0 }]
};
const cardsPet = petStore.savePetFromVO(cardsVO);
assert.strictEqual(cardsPet.collectionCards.length, 1, 'maps collectionCards array');
assert.strictEqual(cardsPet.collectionCards[0].imageUrl, 'https://img/card.png', 'collectionCards[0].imageUrl');

// --- getStage 不再有 prepared 分支 ---
// 构造一个 progress=100 但未到破壳时间的 pet（单轨下应落到 ready 或 soon 而非 prepared）
const fullProgressVO = {
  ...eggVO,
  acceleratedMinutes: HATCH_TOTAL_MINUTES,
  expectedHatchTime: new Date(now + hatchDurationMs).toISOString()
};
const fullProgressPet = petStore.savePetFromVO(fullProgressVO);
assert.strictEqual(fullProgressPet.progress, 100, '100% progress');
// acceleratedMinutes=1440 -> expectedHatchTime 被压到 hatchStartTime(=now)，now >= expected -> ready
// 但 savePetFromVO 用 vo.expectedHatchTime 原值(now+24h)，故这里仍 soon/hatching；
// 真实场景由后端重算 expectedHatchTime 返回。此处只校验无 prepared 返回。
assert.notStrictEqual(petStore.getStage(fullProgressPet), 'prepared', 'no prepared stage');

// --- savePetFromVO: 冷启动破壳宠物生成完整收藏卡(非 placeholder) ---
petStore.clearAccountData();
petStore.saveUser({ id: 42, nickname: '蛋友' });
const coldHatchedVO = {
  ...eggVO,
  hatchStatus: 'HATCHED',
  expectedHatchTime: new Date(now - 8 * 24 * 60 * 60 * 1000).toISOString(),
  hatchedAt: new Date(now - 8 * 24 * 60 * 60 * 1000).toISOString(),
  bazi: '庚子', wuxing: '金水', zodiac: 'aquarius',
  mbti: 'ENFP', personality: '热烈又好奇', personalityBrief: '好运小福星',
  gender: 'FEMALE', bloodType: 'A', avatarUrl: 'https://img/koi.png'
};
const coldHatched = petStore.savePetFromVO(coldHatchedVO);
assert.ok(coldHatched.collectionCards, 'cold-start hatched pet has collectionCards array');
assert.strictEqual(coldHatched.collectionCards.length, 0, 'cold-start without backend cards has empty array');

// --- savePetFromVO: 合并前端独占字段(shell/preferences)，不被后端 VO 清空 ---
petStore.clearAccountData();
petStore.saveUser({ id: 42, nickname: '蛋友' });
const tk = petStore.todayKey();
petStore.savePet({
  id: 'pet-1', ownerId: 42, prototype: '锦鲤', name: '小金',
  createdAt: now, hatchAt: now + hatchDurationMs, progress: 50, stage: 'hatching',
  lastInteractionAt: now,
  tasks: { nicknameDone: true, cuddleDate: tk, wishDate: '', lessonDate: '', doodleDone: false },
  preferences: { wishes: [{ date: tk, value: '安静陪伴你' }], lessons: [{ date: tk, value: '学会勇敢' }] },
  shell: { color: '#FF0000', colorName: '正红', pattern: '波点' },
  dailyStatus: { date: tk, mood: '开心', line: 'x', source: 'local-fallback' },
  collectionCards: [], inviteCodes: ['EGG-1'], messages: [{ text: 'hi' }],
  hatchStatus: 'EGG', acceleratedMinutes: 720
});
const mergeVO = {
  id: 'pet-1', userId: 42, hatchStatus: 'EGG', prototype: '锦鲤',
  acceleratedMinutes: 780,
  expectedHatchTime: new Date(now + hatchDurationMs).toISOString(),
  hatchStartTime: new Date(now).toISOString(),
  createDate: new Date(now).toISOString(),
  nickname: '小金'
};
const merged = petStore.savePetFromVO(mergeVO);
assert.strictEqual(merged.shell.color, '#FF0000', 'merge preserves existing shell.color');
assert.strictEqual(merged.shell.colorName, '正红', 'merge preserves existing shell.colorName');
assert.strictEqual(merged.shell.pattern, '波点', 'merge preserves existing shell.pattern');
assert.strictEqual(merged.preferences.lessons.length, 1, 'merge preserves existing preferences.lessons');
assert.strictEqual(merged.preferences.lessons[0].value, '学会勇敢', 'merge preserves lesson value');
assert.strictEqual(merged.tasks.nicknameDone, true, 'merge preserves existing tasks');
assert.strictEqual(merged.inviteCodes[0], 'EGG-1', 'merge preserves existing inviteCodes');
assert.strictEqual(merged.messages[0].text, 'hi', 'merge preserves existing messages');
assert.strictEqual(merged.dailyStatus.mood, '开心', 'merge preserves existing dailyStatus');
assert.strictEqual(merged.acceleratedMinutes, 780, 'merge takes acceleratedMinutes from vo');
assert.strictEqual(merged.name, '小金', 'merge keeps name when backend nickname present');

// --- updateNickname: 破壳后直接 PUT /pet/update，不再走 hatch-action(10209) ---
const petApi = require('./pet-api');

async function runUpdateNicknameTests() {
  const origSubmit = petApi.submitHatchAction;
  const origUpdate = petApi.updateNickname;
  let submitCalls = 0;
  let updateCalls = 0;

  try {
    petApi.submitHatchAction = async () => { submitCalls += 1; throw new Error('should not be called'); };
    petApi.updateNickname = async (petId, nickname) => {
      updateCalls += 1;
      return { ...hatchedIdentityVO, id: petId, nickname };
    };

    // 破壳：跳过 hatch-action，直接 PUT
    petStore.clearAccountData();
    petStore.saveUser({ id: 42, nickname: '蛋友' });
    petStore.savePetFromVO(hatchedIdentityVO);
    const hatchedResult = await petStore.updateNickname('小白');
    assert.strictEqual(hatchedResult.ok, true, 'hatched rename succeeds');
    assert.strictEqual(submitCalls, 0, 'hatched pet must not call hatch-action (10209)');
    assert.strictEqual(updateCalls, 1, 'hatched pet goes straight to PUT /pet/update');
    assert.strictEqual(hatchedResult.pet.name, '小白', 'hatched rename updates local name');
    assert.strictEqual(hatchedResult.alreadyDone, true, 'hatched rename reports alreadyDone');

    // 孵化期首次：走 hatch-action，不调 PUT
    submitCalls = 0;
    updateCalls = 0;
    petApi.submitHatchAction = async (petId, type, payload) => {
      submitCalls += 1;
      assert.strictEqual(type, 'NICKNAME', 'egg rename submits NICKNAME action');
      return { alreadyDone: false, pet: { ...eggVO, id: petId, nickname: payload.nickname } };
    };
    petStore.clearAccountData();
    petStore.saveUser({ id: 42, nickname: '蛋友' });
    petStore.savePetFromVO(eggVO);
    const eggResult = await petStore.updateNickname('小金');
    assert.strictEqual(eggResult.ok, true, 'egg first rename succeeds');
    assert.strictEqual(submitCalls, 1, 'egg rename calls hatch-action once');
    assert.strictEqual(updateCalls, 0, 'egg first rename skips PUT');
    assert.strictEqual(eggResult.alreadyDone, false, 'egg first rename not alreadyDone');

    // 孵化期重复：alreadyDone 兜底走 PUT
    submitCalls = 0;
    updateCalls = 0;
    petApi.submitHatchAction = async () => { submitCalls += 1; return { alreadyDone: true, pet: null }; };
    petApi.updateNickname = async (petId, nickname) => {
      updateCalls += 1;
      return { ...eggVO, id: petId, nickname };
    };
    petStore.clearAccountData();
    petStore.saveUser({ id: 42, nickname: '蛋友' });
    petStore.savePetFromVO(eggVO);
    const redoResult = await petStore.updateNickname('小金2');
    assert.strictEqual(redoResult.ok, true, 'egg rename redo succeeds');
    assert.strictEqual(submitCalls, 1, 'redo still calls hatch-action first');
    assert.strictEqual(updateCalls, 1, 'alreadyDone falls back to PUT /pet/update');
  } finally {
    petApi.submitHatchAction = origSubmit;
    petApi.updateNickname = origUpdate;
  }

  console.log('pet-store.test.js: ALL PASS');
}

// --- getPetById / getAllPets：多宠物缓存读取（"我的卡册"跨宠物聚合依赖） ---
petStore.clearAccountData();
petStore.saveUser({ id: 42, nickname: '蛋友' });
const multiA = petStore.mapPetFromVO({ ...eggVO, id: 'pet-a', nickname: '小金', collectionCards: [{ id: 'c1' }] });
const multiB = petStore.mapPetFromVO({ ...eggVO, id: 'pet-b', prototype: '玉兔', nickname: '小玉', collectionCards: [{ id: 'c2' }, { id: 'c3' }] });
petStore.cachePets([multiA, multiB]);
assert.strictEqual(petStore.getPetById('pet-b').name, '小玉', 'getPetById 按 id 取到对应宠物');
assert.strictEqual(petStore.getPetById('pet-a').id, 'pet-a', 'getPetById 取到第一只宠物');
assert.strictEqual(petStore.getPetById('pet-x'), null, 'getPetById 未知 id 返回 null');
assert.strictEqual(petStore.getPetById(''), null, 'getPetById 空 id 返回 null');
assert.strictEqual(petStore.getAllPets().length, 2, 'getAllPets 返回全部缓存宠物');
// ownerId 隔离：换账号后缓存宠物不可见
petStore.saveUser({ id: 43, nickname: '别人' });
assert.strictEqual(petStore.getPetById('pet-a'), null, 'getPetById ownerId 不匹配返回 null');
assert.strictEqual(petStore.getAllPets().length, 0, 'getAllPets 换账号后为空');
petStore.clearAccountData();
petStore.saveUser({ id: 42, nickname: '蛋友' });

// --- replacePets：整体重建缓存（服务端删除的宠物不再残留） ---
petStore.cachePets([multiA, multiB]);
assert.strictEqual(petStore.getAllPets().length, 2, 'replacePets 前提：两只宠物在缓存');
petStore.replacePets([multiA]);
assert.strictEqual(petStore.getAllPets().length, 1, 'replacePets 只保留给定宠物');
assert.strictEqual(petStore.getPetById('pet-b'), null, 'replacePets 后被移除的宠物不可见');
petStore.replacePets([]);
assert.strictEqual(petStore.getAllPets().length, 0, 'replacePets 空数组清空缓存');
console.log('pet-store getPetById/getAllPets/replacePets: PASS');

// --- mapPetFromVO: companionDays（连续陪伴天数，用户级）映射 ---
// 正常下发：透传数值
const withDays = petStore.mapPetFromVO({ ...eggVO, id: 'pet-days-1', companionDays: 7 });
assert.strictEqual(withDays.companionDays, 7, 'companionDays 正常透传');
// 0 是合法值（昨天无记录），不能落回默认外的值
const zeroDays = petStore.mapPetFromVO({ ...eggVO, id: 'pet-days-2', companionDays: 0 });
assert.strictEqual(zeroDays.companionDays, 0, 'companionDays=0 保留');
// 后端未下发（undefined/缺失）：兜底 0
const missingDays = petStore.mapPetFromVO({ ...eggVO, id: 'pet-days-3' });
assert.strictEqual(missingDays.companionDays, 0, 'companionDays 缺失时兜底 0');
console.log('pet-store mapPetFromVO companionDays: PASS');

// --- mapPetFromVO: eggNo（NFC 领取编号）透传与旧响应/旧缓存兼容 ---
// 正常下发：透传编号
const withEggNo = petStore.mapPetFromVO({ ...eggVO, id: 'pet-no-1', eggNo: 7 });
assert.strictEqual(withEggNo.eggNo, 7, 'eggNo 正常透传');
// 后端未下发（旧响应）/缺失字段：兜底 null
const missingEggNo = petStore.mapPetFromVO({ ...eggVO, id: 'pet-no-2' });
assert.strictEqual(missingEggNo.eggNo, null, 'eggNo 缺失时兜底 null');
console.log('pet-store mapPetFromVO eggNo: PASS');

// --- eggNoLabel: NO. 前缀 + 个位数补零，两位及以上保留完整数字 ---
assert.strictEqual(petStore.eggNoLabel({ eggNo: 1 }), 'NO.01', '个位数补一个前导零');
assert.strictEqual(petStore.eggNoLabel({ eggNo: 9 }), 'NO.09');
assert.strictEqual(petStore.eggNoLabel({ eggNo: 10 }), 'NO.10', '两位数不补零');
assert.strictEqual(petStore.eggNoLabel({ eggNo: 99 }), 'NO.99');
assert.strictEqual(petStore.eggNoLabel({ eggNo: 100 }), 'NO.100', '三位数保留完整数字');
// 无编号（免费/设备出生/历史/旧缓存）：返回空串，调用方据此回退旧编号或不渲染
assert.strictEqual(petStore.eggNoLabel({ eggNo: null }), '', 'null 编号返回空串');
assert.strictEqual(petStore.eggNoLabel({}), '', '缺失字段返回空串');
assert.strictEqual(petStore.eggNoLabel(null), '', '无宠物返回空串');
assert.strictEqual(petStore.eggNoLabel({ eggNo: 0 }), '', '0 非法编号返回空串');
console.log('pet-store eggNoLabel: PASS');

runUpdateNicknameTests().catch((err) => {
  console.error(err);
  process.exit(1);
});
