const assert = require('assert');
const fs = require('fs');
const path = require('path');
const Module = require('module');

const pagePath = require.resolve('./home');
const originalLoad = Module._load;
const originalPage = global.Page;
const originalWx = global.wx;
const originalSetTimeout = global.setTimeout;
const originalClearTimeout = global.clearTimeout;
const originalSetInterval = global.setInterval;
const originalClearInterval = global.clearInterval;
const originalGetApp = global.getApp;

let guideStorage = {};
let guideDeferred = [];
let guideDefer = false;
let guideSelectors = [];
let pageConfig;
let cachedSession = null;
let cachedExpired = false;
let ensureSession = null;
let ensureError = null;
let markPhoneResult = null;
let bindPhoneError = null;
let bindPhoneCalls = 0;
let navigatedTo = null;
let relaunchedTo = null;
let toastTitle = null;
let applySessionArgument = null;
let bindPhonePromise = null;
let requestGetCalls = 0;
let requestGetResult = null;
let requestGetPromise = null;
let requestGetError = null;
let starBalanceCalls = 0;
let showTabBarCalls = 0;
let storedPet = null;

let stageValue = 'empty';
let cuddleResult = { ok: true, alreadyDone: false };
let createCollectionCardResult = { ok: true };
let _lastCuddleCall = null;
let lastRecordTouchCall = null;
let resolveForPetCalls = [];
let nextEnvironmentBoundaryMs = 3600000;
let timerDelay = null;
let timerCallback = null;
let timerIdSequence = 12345;
let clearedTimers = [];
let vibrateCalls = [];
let doodleArtUrlResult = '';
let doodleArtUrlError = null;
let doodleArtUrlPromise = null;
let uploadDoodleResult = '';
let uploadDoodleError = null;
let uploadDoodleCalls = 0;
let saveDoodleCalls = 0;
let _lastSaveDoodleArtUrl = null;
let saveDoodleResult = { ok: true, alreadyDone: false };
let updateNicknameCalls = 0;
let lastNicknameValue = null;
let updateNicknameResult = { ok: true, alreadyDone: false, pet: null };
let getLatestDoodleArtUrlCalls = 0;
let saveDoodleShellCalls = 0;
let _lastSaveDoodleShellPetId = null;
let _lastSaveDoodleShellOperations = null;
let getDoodleShellResult = null;
let getDoodleShellCalls = 0;
let storyStateResult = null;
let dailyNoteTodayResult = null;
let dailyNoteTodayError = null;
let dailyNoteTodayCalls = 0;
let dailyNoteOpenedResult = { awarded: true, amount: 11 };
let dailyNoteOpenedError = null;
let dailyNoteOpenedCalls = 0;
let storyStateError = null;
let getStoryStateCalls = 0;
let lastStoryStatePetId = null;
let cachedPetsArg = null;
let _setActivePetCalls = 0;
let lastActivePet = null;
let petRefreshRevision = 0;
let petSelectionRevision = 0;
let intervalDelay = null;
let intervalCallback = null;
let intervalIdSequence = 555;
let clearedIntervals = [];
let selectorRect = { left: 200, top: 120, width: 130, height: 220 };
let deferPetIcons = false;
let petIconCallbacks = [];

const FIXED_TIMESTAMP = 1754880000000;

const authMock = {
  getSession: () => cachedSession,
  isExpired: () => cachedExpired,
  markPhoneBound: () => { cachedSession = markPhoneResult; return markPhoneResult; }
};

const petStoreMock = {
  getPet: () => storedPet,
  savePetFromVO: (pet) => pet,
  getPetSnapshot: () => {
    const pets = (cachedPetsArg || (storedPet ? [storedPet] : [])).slice();
    const index = pets.findIndex((pet) => storedPet && pet.id === storedPet.id);
    return { pets, pet: storedPet, currentPetIndex: Math.max(0, index) };
  },
  refreshPets: async ({ resetSelection } = {}) => {
    const previous = storedPet;
    const revision = ++petRefreshRevision;
    const selection = petSelectionRevision;
    const list = await requestMock.get();
    if (revision !== petRefreshRevision) return null;
    if (!Array.isArray(list)) throw new Error('invalid list');
    cachedPetsArg = list.map((pet) => ({ ...pet, ...(storedPet !== previous && storedPet && storedPet.id === pet.id ? storedPet : {}), petType: pet.prototype || '' }))
      .sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0));
    const kept = (!resetSelection || selection !== petSelectionRevision) && storedPet
      && cachedPetsArg.find((pet) => pet.id === storedPet.id);
    const pet = kept || cachedPetsArg[0] || null;
    if (pet) petStoreMock.setActivePet(pet);
    else storedPet = null;
    return petStoreMock.getPetSnapshot();
  },
  selectPet: (id) => {
    const pet = (cachedPetsArg || []).find((item) => item.id === id);
    if (pet) petSelectionRevision += 1;
    return pet ? petStoreMock.setActivePet(pet) : null;
  },
  setActivePet: (pet) => {
    _setActivePetCalls += 1;
    lastActivePet = pet;
    storedPet = pet;
    return pet;
  },
  getStage: (pet) => (pet && pet.hatchStatus === 'HATCHED' ? 'hatched' : stageValue),
  getStagePresentation: (stage) => {
    const map = {
      waiting: { homeText: '它还在睡觉，试着叫醒它吧', actionLabel: '孵化修炼手册' },
      hatching: { homeText: '它正在慢慢长大', actionLabel: '孵化修炼手册' },
      soon: { homeText: '蛋壳里传来了动静', actionLabel: '孵化修炼手册' },
      ready: { homeText: '它准备好见你了', actionLabel: '查看破壳结果' },
      hatched: { homeText: '它终于来到你身边了', actionLabel: '和它说说话' }
    };
    return map[stage] || map.waiting;
  },
  getCountdown: () => '还剩 5 天 3 小时',
  getDailyStatus: () => null,
  recordTouch: () => { lastRecordTouchCall = Date.now(); },
  completeCuddle: async () => {
    _lastCuddleCall = Date.now();
    return cuddleResult;
  },
  createCollectionCard: async () => createCollectionCardResult,
  saveDoodle: async (artUrl) => {
    saveDoodleCalls += 1;
    _lastSaveDoodleArtUrl = artUrl;
    return saveDoodleResult;
  },
  saveDoodleShell: (petId, operations) => {
    saveDoodleShellCalls += 1;
    _lastSaveDoodleShellPetId = petId;
    _lastSaveDoodleShellOperations = operations;
  },
  getDoodleShell: () => {
    getDoodleShellCalls += 1;
    return getDoodleShellResult;
  },
  updateNickname: async (name) => {
    updateNicknameCalls += 1;
    lastNicknameValue = name;
    if (updateNicknameResult.ok && storedPet) {
      storedPet = { ...storedPet, name: (updateNicknameResult.pet && updateNicknameResult.pet.name) || name };
      if (cachedPetsArg) cachedPetsArg = cachedPetsArg.map((pet) => pet.id === storedPet.id ? storedPet : pet);
    }
    return updateNicknameResult;
  }
};

const inviteApiMock = {
  getMine: async () => {
    throw new Error('invite-api must not be called from home.js after ticket 03');
  }
};
const shareInviteMock = {
  getPending: () => {
    throw new Error('share-invite must not be called from home.js after ticket 03');
  },
  clearPending: () => {
    throw new Error('share-invite must not be called from home.js after ticket 03');
  }
};
const requestMock = {
  get: async () => {
    requestGetCalls += 1;
    if (requestGetPromise) return requestGetPromise;
    if (requestGetError) throw requestGetError;
    return requestGetResult === null ? (cachedPetsArg || (storedPet ? [storedPet] : [])) : requestGetResult;
  }
};
const wechatApiMock = {
  bindPhone: async (phoneCode) => {
    bindPhoneCalls += 1;
    assert.strictEqual(phoneCode, 'test-phone-code');
    if (bindPhonePromise) return bindPhonePromise;
    if (bindPhoneError) throw bindPhoneError;
  }
};

const incubationEnvMock = {
  resolveForPet: (pet, timestamp) => {
    resolveForPetCalls.push({ pet, timestamp });
    return {
      valid: true,
      season: 'summer',
      weather: 'sunny',
      period: 'day',
      lightPhase: 'midday',
      dateKey: '2026-08-11',
      incubationDay: 3,
      sceneKey: 'summer_sunny_day',
      fullSceneImage: 'https://oss.eggbabe.com/scene/summer_sunny_day.png',
      nestImage: 'https://oss.eggbabe.com/nest/day.png',
      eggImage: 'https://oss.eggbabe.com/egg/summer.png',
      windowImage: 'https://oss.eggbabe.com/window/sunny_day.png',
      className: 'season-summer weather-sunny period-day light-midday'
    };
  },
  // 场景切换器 override 用：按 sceneKey 返回对应场景（匹配 preHatchAssetsMock.SCENE_OPTIONS）
  resolveScene: (env) => {
    const match = (preHatchAssetsMock.SCENE_OPTIONS || []).find(o => o.key === (env && env.sceneKey));
    if (!match) {
      return Object.assign({}, env, {
        valid: false, fullSceneImage: '', nestImage: '', eggImage: '', windowImage: '',
        className: `season-${env && env.season} weather-${env && env.weather} period-${env && env.period} light-${env && env.lightPhase}`
      });
    }
    return Object.assign({}, env, {
      valid: true,
      fullSceneImage: match.background,
      nestImage: match.nest,
      eggImage: match.egg,
      windowImage: `https://oss.eggbabe.com/window/${match.key}.webp`,
      className: match.className
    });
  }
};

const preHatchAssetsMock = {
  INTERACTION_ICONS: {
    wish: '/assets/ui/3d-actions/ui_3d_wishing_fountain_two_tier_simple_256_v04.png',
    learn: '/assets/ui/3d-actions/ui_3d_early_learning_picture_book_simple_256_v03.png',
    draw: '/assets/ui/3d-actions/ui_3d_drawing_palette_256_v02.png'
  },
  SCENE_OPTIONS: [
    {
      key: 'winter_snow_night', season: 'winter', weather: 'snow', period: 'night', lightPhase: 'night',
      className: 'season-winter weather-snow period-night light-night',
      background: 'https://oss.eggbabe.com/scene/winter_snow_night.webp',
      nest: 'https://oss.eggbabe.com/nest/winter_snow_night_nest_pad.webp',
      egg: 'https://oss.eggbabe.com/egg/winter_snow_night_egg_right45.webp'
    },
    {
      key: 'spring_rain_day', season: 'spring', weather: 'rain', period: 'day', lightPhase: 'midday',
      className: 'season-spring weather-rain period-day light-midday',
      background: 'https://oss.eggbabe.com/scene/spring_rain_day.webp',
      nest: 'https://oss.eggbabe.com/nest/spring_rain_day_nest_pad.webp',
      egg: 'https://oss.eggbabe.com/egg/spring_rain_day_egg_right45.webp'
    }
  ]
};

const environmentStateMock = {
  millisecondsUntilNextEnvironmentBoundary: () => {
    timerDelay = nextEnvironmentBoundaryMs;
    return nextEnvironmentBoundaryMs;
  }
};

const doodleApiMock = {
  uploadDoodleImage: async (tempFilePath) => {
    uploadDoodleCalls += 1;
    if (uploadDoodleError) throw uploadDoodleError;
    return uploadDoodleResult;
  },
  getLatestDoodleArtUrl: async () => {
    getLatestDoodleArtUrlCalls += 1;
    if (doodleArtUrlPromise) return doodleArtUrlPromise;
    if (doodleArtUrlError) throw doodleArtUrlError;
    return doodleArtUrlResult;
  }
};

const storyApiMock = {
  getStoryState: async (petId) => {
    getStoryStateCalls += 1;
    lastStoryStatePetId = petId;
    if (storyStateError) throw storyStateError;
    return storyStateResult;
  }
};

// 隔离星星接口，避免冷启动测试落入真实 request/auth 的微信存储依赖
const starApiMock = {
  getBalance: async () => {
    starBalanceCalls += 1;
    return { balance: 0 };
  }
};

const dailyNoteApiMock = {
  getToday: async () => {
    dailyNoteTodayCalls += 1;
    if (dailyNoteTodayError) throw dailyNoteTodayError;
    return dailyNoteTodayResult;
  },
  markOpened: async () => {
    dailyNoteOpenedCalls += 1;
    if (dailyNoteOpenedError) throw dailyNoteOpenedError;
    return dailyNoteOpenedResult;
  }
};

const app = {
  globalData: { authReady: null },
  async ensureLogin() {
    if (ensureError) throw ensureError;
    return ensureSession;
  },
  applySession(session) {
    applySessionArgument = session;
  }
};

// 图标下载可延后完成，用于验证切宠及离开页面时不会回写过期图标。
const petIconsMock = {
  getPetIconUrl(prototype) {
    return prototype === '锦鲤' || prototype === 'KOI'
      ? 'https://oss.eggbabe.com/default-ip/fish/fish-icon.png'
      : 'https://oss.eggbabe.com/default-ip/rabbit/rabbit-icon.png';
  },
  loadPetIcon(prototype, onDone) {
    if (deferPetIcons) petIconCallbacks.push(onDone);
    else onDone(this.getPetIconUrl(prototype));
  }
};

Module._load = function (request, parent, isMain) {
  // 外部游戏 helper 在页面之外用相对路径加载 pet-store：与页面共用同一桩件，
  // 保证 helper 取到的是本测试设置的当前宠物
  if (parent && parent.filename.endsWith('external-game.js') && request === './pet-store') return petStoreMock;
  if (parent && parent.filename === pagePath) {
    if (request === '../../utils/auth') return authMock;
    if (request === '../../utils/pet-store') return petStoreMock;
    if (request === '../../utils/wechat-api') return wechatApiMock;
    if (request === '../../utils/request') return requestMock;
    if (request === '../../utils/invite-api') return inviteApiMock;
    if (request === '../../utils/share-invite') return shareInviteMock;
    if (request === '../../utils/incubation-environment') return incubationEnvMock;
    if (request === '../../utils/environment-state') return environmentStateMock;
    if (request === '../../utils/doodle-api') return doodleApiMock;
    if (request === '../../utils/story-api') return storyApiMock;
    if (request === '../../utils/star-api') return starApiMock;
    if (request === '../../utils/daily-note-api') return dailyNoteApiMock;
    if (request === '../../utils/pet-icons') return petIconsMock;
    if (request === '../../config/pre-hatch-assets') return preHatchAssetsMock;
  }
  return originalLoad.call(this, request, parent, isMain);
};

global.Page = (config) => { pageConfig = config; };
global.getApp = () => app;
global.wx = {
  getStorageSync(key) { return guideStorage[key]; },
  setStorageSync(key, value) { guideStorage[key] = value; },
  navigateTo({ url }) { navigatedTo = url; },
  reLaunch({ url }) { relaunchedTo = url; },
  showTabBar() { showTabBarCalls += 1; },
  showToast({ title }) { toastTitle = title; },
  vibrateShort(opts) { vibrateCalls.push(opts); },
  hideTabBar() {},
  createVideoContext() { return { play: () => {} }; },
  getSystemInfoSync() { return { windowWidth: 375, windowHeight: 667, statusBarHeight: 44, pixelRatio: 2 }; },
  getWindowInfo() { return { windowWidth: 375, windowHeight: 667, statusBarHeight: 44, pixelRatio: 2 }; },
  getMenuButtonBoundingClientRect() { return { bottom: 88 }; },
  createSelectorQuery() {
    return {
      in() { return this; },
      select(selector) { this.selector = selector; guideSelectors.push(selector); return this; },
      boundingClientRect(callback) {
        const rect = this.selector === '.home-guide-bubble' ? { height: 196 } : selectorRect;
        if (guideDefer) guideDeferred.push(() => callback(rect));
        else callback(rect);
        return this;
      },
      exec() {}
    };
  }
};
global.setTimeout = (callback, delay) => {
  timerCallback = callback;
  timerDelay = delay;
  const id = timerIdSequence++;
  return id;
};
global.clearTimeout = (id) => { clearedTimers.push(id); };
global.setInterval = (callback, delay) => {
  intervalCallback = callback;
  intervalDelay = delay;
  const id = intervalIdSequence++;
  return id;
};
global.clearInterval = (id) => { clearedIntervals.push(id); };

async function flushPageTasks() {
  for (let index = 0; index < 12; index += 1) await Promise.resolve();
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

function resetScenario() {
  guideStorage = {};
  guideDeferred = [];
  guideDefer = false;
  guideSelectors = [];
  deferPetIcons = false;
  petIconCallbacks = [];
  cachedSession = null;
  cachedExpired = false;
  ensureSession = null;
  ensureError = null;
  markPhoneResult = null;
  bindPhoneError = null;
  bindPhoneCalls = 0;
  navigatedTo = null;
  relaunchedTo = null;
  toastTitle = null;
  applySessionArgument = null;
  bindPhonePromise = null;
  requestGetCalls = 0;
  requestGetResult = null;
  requestGetPromise = null;
  requestGetError = null;
  starBalanceCalls = 0;
  showTabBarCalls = 0;
  storedPet = null;
  app.globalData = { authReady: null };

  stageValue = 'empty';
  cuddleResult = { ok: true, alreadyDone: false };
  createCollectionCardResult = { ok: true };
  _lastCuddleCall = null;
  lastRecordTouchCall = null;
  resolveForPetCalls = [];
  nextEnvironmentBoundaryMs = 3600000;
  timerDelay = null;
  timerCallback = null;
  timerIdSequence = 12345;
  clearedTimers = [];
  vibrateCalls = [];
  doodleArtUrlResult = '';
  doodleArtUrlError = null;
  doodleArtUrlPromise = null;
  uploadDoodleResult = '';
  uploadDoodleError = null;
  uploadDoodleCalls = 0;
  saveDoodleCalls = 0;
  _lastSaveDoodleArtUrl = null;
  saveDoodleResult = { ok: true, alreadyDone: false };
  updateNicknameCalls = 0;
  lastNicknameValue = null;
  updateNicknameResult = { ok: true, alreadyDone: false, pet: null };
  getLatestDoodleArtUrlCalls = 0;
  saveDoodleShellCalls = 0;
  _lastSaveDoodleShellPetId = null;
  _lastSaveDoodleShellOperations = null;
  getDoodleShellResult = null;
  getDoodleShellCalls = 0;
  storyStateResult = null;
  storyStateError = null;
  getStoryStateCalls = 0;
  lastStoryStatePetId = null;
  dailyNoteTodayResult = null;
  dailyNoteTodayError = null;
  dailyNoteTodayCalls = 0;
  dailyNoteOpenedResult = { awarded: true, amount: 11 };
  dailyNoteOpenedError = null;
  dailyNoteOpenedCalls = 0;
  cachedPetsArg = null;
  _setActivePetCalls = 0;
  lastActivePet = null;
  petRefreshRevision += 1;
  petSelectionRevision = 0;
  intervalDelay = null;
  intervalCallback = null;
  intervalIdSequence = 555;
  clearedIntervals = [];
  selectorRect = { left: 200, top: 120, width: 130, height: 220 };
}

function requirePetStage(stage, options = {}) {
  storedPet = {
    id: 'pet-001',
    prototype: '玉兔',
    name: '小白',
    hatchStartTime: FIXED_TIMESTAMP - 2 * 24 * 60 * 60 * 1000,
    hatchAt: FIXED_TIMESTAMP + 5 * 24 * 60 * 60 * 1000,
    progress: 20,
    hatchStatus: stage === 'hatched' ? 'HATCHED' : 'EGG',
    ...options
  };
  stageValue = stage;
}

// 双宠夹具：锦鲤蛋（先领）+ 玉兔破壳（后领），换宠手势/点选用例共用
function makeTwoPetList() {
  return [
    { id: 'pet-egg', prototype: '锦鲤', name: '鲤鲤', createdAt: FIXED_TIMESTAMP - 3 * 24 * 60 * 60 * 1000, hatchStatus: 'EGG' },
    { id: 'pet-001', prototype: '玉兔', name: '小白', createdAt: FIXED_TIMESTAMP - 2 * 24 * 60 * 60 * 1000, hatchStatus: 'HATCHED' }
  ];
}

async function run() {
  const homeTemplate = fs.readFileSync(path.join(__dirname, 'home.wxml'), 'utf8');
  assert.ok(!homeTemplate.includes('<text class="state-time">{{countdown}}</text>'),
    'home must not reveal the hatching countdown');
  assert.ok(homeTemplate.includes('<view wx:elif="{{!pet}}" class="empty-state">'),
    'home must preserve the empty state after restoration completes');
  assert.ok(homeTemplate.includes('<block wx:if="{{authChecked && !petRestoreLoading}}">'),
    'home must keep all page content hidden while restoring the pet');
  // ticket 02: 邀请码入口下线，空首页不再有「领取好友邀请」分支
  assert.ok(!homeTemplate.includes('wx:if="{{hasPendingInvite}}"'),
    'home must drop the dedicated friend-invite CTA branch');
  assert.ok(!homeTemplate.includes('open-type="share"'),
    'home should rely on the native top-right menu instead of inline share buttons');
  assert.ok(homeTemplate.includes('wx:if="{{petRestoreError}}"'),
    'home should render a dedicated pet restoration error state');
  assert.ok(homeTemplate.includes('<incubation-scene'),
    'home.wxml must render incubation-scene component for pre-hatch stages');
  assert.ok(homeTemplate.includes('<daily-window-detail'),
    'home.wxml must render daily-window-detail component');
  assert.ok(homeTemplate.includes('class="companion-section companion-section--incubating"'),
    'home.wxml must render the floating companion-section dock');
  assert.ok(homeTemplate.includes('companion-primary-dock'),
    'companion entries must sit inside the static project primary dock');
  assert.ok(homeTemplate.includes('wx:for="{{companionActions}}"'),
    'companion-section must iterate companionActions');
  assert.ok(homeTemplate.includes('data-key="{{item.key}}"'),
    'companion items must carry data-key');
  assert.ok(homeTemplate.includes('bindtap="onCompanionTap"'),
    'companion items must bind onCompanionTap');
  assert.ok(homeTemplate.includes('class="hatch-entry"'),
    'home.wxml must render hatch-entry for ready stage');
  assert.ok(homeTemplate.includes('wx:if="{{stage === \'ready\'}}"'),
    'hatch-entry must be conditionally rendered for ready stage');
  assert.ok(homeTemplate.includes('content--incubating'),
    'incubating stages must render the full-screen content variant');
  assert.ok(homeTemplate.includes('pet-view--incubating'),
    'incubating stages must render the full-screen pet view variant');
  assert.ok(homeTemplate.includes('<nav-bar wx:if="{{!pet}}"'),
    'nav-bar only renders before a pet is claimed, so the scene stays full screen');
  assert.ok(homeTemplate.includes('bindtap="onPetNameTap"'),
    'the pet name pill must open the naming sheet');
  assert.ok(homeTemplate.includes('class="name-sheet"'),
    'home.wxml must render the naming sheet');
  assert.ok(homeTemplate.includes('maxlength="10"'),
    'the naming input keeps the 10 character limit');
  assert.ok(homeTemplate.includes('class="story-bg"'),
    'post-hatch home must render the story scene as a full-screen background');
  assert.ok(homeTemplate.includes('class="story-track"'),
    'post-hatch home must wrap the story scene in a draggable track');
  assert.ok(homeTemplate.indexOf('class="story-track"') > homeTemplate.indexOf('</scroll-view>'),
    'story track must live outside the scroll-view so the fixed background is not clipped into white borders');
  assert.ok(homeTemplate.includes('bindtouchmove="onStoryDragMove"'),
    'post-hatch home must handle drag gestures for the story background');
  assert.ok(!homeTemplate.includes('class="state-card"'),
    'post-hatch home must not render the static stage text card');
  assert.ok(homeTemplate.includes('class="story-chat-entry"'),
    'post-hatch home must render the bottom-left chat entry icon');
  assert.ok(homeTemplate.includes('wx:if="{{dailyNote || storyAtHome}}"'),
    'entry slot shows for the daily note in any scene and for chat only at home');
  assert.ok(homeTemplate.includes('wx:elif="{{storyAtHome}}"'),
    'chat icon must stay gated on the at-home story scene');
  assert.ok(!homeTemplate.includes('class="story-photo-entry"'),
    'photo entry lives inside the toolbox rather than on the scene');
  assert.ok(homeTemplate.includes('src="{{storyChatIcon}}"'),
    'chat entry icon must render the prototype-based image');
  assert.ok(!homeTemplate.includes('home-actions__chat'),
    'post-hatch home must not render the full-width chat button');
  assert.ok(homeTemplate.includes('image="{{storyTagImageUrl}}"'),
    'post-hatch home must feed the story window tag image into the window detail layer');
  assert.ok(homeTemplate.includes('bindtap="onStoryWindowTap"'),
    'post-hatch home must render the story window hotspot');
  assert.ok(homeTemplate.includes('wx:if="{{storyWindowAvailable}}"'),
    'the story window hotspot must be gated by storyWindowAvailable');
  // 小纸条游戏邀请：仅游戏类型名的胶囊按钮，不渲染图标与可得星星数
  assert.ok(homeTemplate.includes('{{dailyNoteSnapshot.game.gameTypeName || \'小游戏\'}}'),
    'daily-note game button shows only the game type name');
  assert.ok(!homeTemplate.includes('dailyNoteSnapshot.game.icon'),
    'daily-note game button must not render the game icon');
  assert.ok(!homeTemplate.includes('dailyNoteSnapshot.game.earnStars'),
    'daily-note game button must not render the earnable star count');
  // 指示点可点选（方案D）：去掉 pointer-events: none 后提供 100% 可靠换宠入口
  assert.ok(homeTemplate.includes('bindtap="onPetDotTap"'),
    'pet switch dots must be tappable to switch pets');
  assert.ok(/pet-switch-dot[^>]*aria-label/.test(homeTemplate),
    'each dot carries an aria-label for screen readers');
  const dotsWxss = fs.readFileSync(path.join(__dirname, 'home.wxss'), 'utf8');
  assert.ok(!/pet-switch-dots\s*{[^}]*pointer-events:\s*none/.test(dotsWxss),
    'pet-switch-dots container must not swallow taps (pointer-events: none removed)');

  require('./home');
  assert.ok(pageConfig, 'home page should be registered');

  // 存量破壳账号必须在首页恢复绑定门槛，不能因当前选择另一只蛋而绕过。
  resetScenario();
  cachedSession = { userId: 42, hasPhone: false };
  requirePetStage('hatched');
  const unboundHatchedPage = makePage();
  unboundHatchedPage.onLoad();
  unboundHatchedPage.onShow();
  await flushPageTasks();
  assert.strictEqual(unboundHatchedPage.data.showPhoneAuthorization, true,
    'a restored unbound hatched account must complete phone binding');

  resetScenario();
  cachedSession = { userId: 42, hasPhone: false };
  requirePetStage('hatching');
  cachedPetsArg = [storedPet, { id: 'other-pet', hatchStatus: 'HATCHED' }];
  const multiPetGate = makePage();
  multiPetGate.onLoad();
  multiPetGate.onShow();
  assert.strictEqual(multiPetGate.data.showPhoneAuthorization, true,
    'cached account-wide state blocks immediately even when the selected pet is an egg');
  await flushPageTasks();

  // NFC 渠道替换邀请码破壳宠物后，以服务端剩余全是蛋的结果解除旧门槛。
  resetScenario();
  cachedSession = { userId: 42, hasPhone: false };
  requirePetStage('hatched', { id: 'old-invite-pet' });
  app.globalData.phoneBindingRequired = true;
  requestGetResult = [{ id: 'new-nfc-egg', hatchStatus: 'EGG', prototype: '锦鲤' }];
  const replacedInvitePage = makePage();
  replacedInvitePage.onLoad();
  replacedInvitePage.onShow();
  assert.strictEqual(replacedInvitePage.data.showPhoneAuthorization, true, 'cached data cannot clear a prior server requirement');
  await flushPageTasks();
  assert.strictEqual(replacedInvitePage.data.showPhoneAuthorization, false, 'authoritative all-egg state clears the replaced invite gate');
  assert.strictEqual(app.globalData.phoneBindingRequired, false);

  // 接口先完成时仍完整播放视频，视频先完成时仍等待服务端确认。
  resetScenario();
  cachedSession = { userId: 42, hasPhone: false };
  requirePetStage('ready');
  const apiFirst = makePage();
  apiFirst.onLoad();
  apiFirst.onShow();
  apiFirst.doHatch();
  await flushPageTasks();
  assert.strictEqual(apiFirst.data.showPhoneAuthorization, false, 'API completion never interrupts the hatch video');
  requestGetResult = [{ ...storedPet, hatchStatus: 'HATCHED' }];
  apiFirst.onHatchVideoEnded();
  await flushPageTasks();
  assert.strictEqual(apiFirst.data.showPhoneAuthorization, true, 'binding starts after both the video and API finish');

  resetScenario();
  cachedSession = { userId: 42, hasPhone: false };
  requirePetStage('ready');
  let resolveHatch;
  createCollectionCardResult = new Promise((resolve) => { resolveHatch = resolve; });
  const videoFirst = makePage();
  videoFirst.onLoad();
  videoFirst.onShow();
  videoFirst.doHatch();
  videoFirst.onHatchVideoEnded();
  await flushPageTasks();
  assert.strictEqual(videoFirst.data.hatching, true, 'video completion waits for the pending hatch transaction');
  assert.strictEqual(videoFirst.data.showPhoneAuthorization, false);
  requestGetResult = [{ ...storedPet, hatchStatus: 'HATCHED' }];
  resolveHatch({ ok: true });
  await flushPageTasks();
  assert.strictEqual(videoFirst.data.showPhoneAuthorization, true);

  resetScenario();
  cachedSession = { userId: 42, hasPhone: false };
  requirePetStage('ready');
  createCollectionCardResult = { ok: false };
  const failedHatch = makePage();
  failedHatch.onLoad();
  failedHatch.onShow();
  failedHatch.doHatch();
  failedHatch.onHatchVideoError();
  await flushPageTasks();
  assert.strictEqual(failedHatch.data.hatching, false, 'video errors use the existing hatch failure recovery');
  assert.strictEqual(failedHatch.data.showPhoneAuthorization, false, 'failed hatch never requires binding');
  assert.strictEqual(toastTitle, '破壳失败，请稍后重试');

  // ===== 既有业务回归断言（分享、设备绑定、冷启动） =====
  // ticket 03: 邀请码下线，分享不再携带 inviteCode
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  const sharePage = makePage();
  sharePage.onLoad();
  await flushPageTasks();
  assert.deepStrictEqual(
    sharePage.onShareAppMessage(),
    {
      title: '一起来养蛋宝宝吧',
      path: '/pages/home/home?v=1&source=home_share'
    },
    'friend sharing must be a plain home share without an invitation code'
  );
  assert.deepStrictEqual(
    sharePage.onShareTimeline(),
    {
      title: '一起来养蛋宝宝吧'
    },
    'timeline sharing must not carry an invitation code'
  );

  // ===== 领养仪式迁入 pre-hatch 分包后，空态按钮改为跳转擦云选蛋页 =====
  // 空首页点击「进入快乐仙岛」跳转分包页面，不再原地 POST /pet/adopt
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  const enterIslandPage = makePage();
  enterIslandPage.onEnterIsland();
  assert.strictEqual(navigatedTo, '/pre-hatch/pages/island/island', 'empty state enters the island subpackage page');

  // 未绑定手机号：同样允许进入擦云流程，领养入口不弹手机号授权
  resetScenario();
  cachedSession = { userId: 42, hasPhone: false };
  const unboundEnterPage = makePage();
  unboundEnterPage.onEnterIsland();
  assert.strictEqual(navigatedTo, '/pre-hatch/pages/island/island', 'unbound users can enter the island');
  assert.strictEqual(unboundEnterPage.data.showPhoneAuthorization, false, 'entering the island does not ask for a phone number');

  // 登录态失效：提示并停留，不跳转
  resetScenario();
  cachedSession = null;
  const expiredEnterPage = makePage();
  expiredEnterPage.onEnterIsland();
  assert.strictEqual(navigatedTo, null, 'expired session does not navigate to the island');
  assert.strictEqual(toastTitle, '登录状态已失效，请重新进入');

  // 空首页 WXML 必须展示「进入快乐仙岛」按钮并绑定 onEnterIsland
  assert.ok(homeTemplate.includes('bindtap="onEnterIsland"'),
    'home.wxml must bind onEnterIsland for the empty-state adoption CTA');
  assert.ok(homeTemplate.includes('进入快乐仙岛'),
    'home.wxml must render the 「进入快乐仙岛」 label on the empty state');
  assert.ok(!homeTemplate.includes('bindtap="onFreeAdopt"'),
    'home.wxml must no longer call onFreeAdopt in place');
  assert.ok(!homeTemplate.includes('bindtap="onAddDevice"'),
    'home.wxml must no longer navigate to the invite-code add-device page from the empty state');
  assert.ok(!homeTemplate.includes('领取好友邀请'),
    'home.wxml must drop the invite-code CTA (ticket 03 removes invite entries entirely)');

  resetScenario();
  cachedSession = { userId: 42, hasPhone: false };
  app.globalData.authReady = Promise.resolve(cachedSession);
  const browsingPage = makePage();
  browsingPage.onLoad();
  await flushPageTasks();
  assert.strictEqual(browsingPage.data.authChecked, true, 'valid unbound users can browse home');
  assert.strictEqual(relaunchedTo, null, 'valid unbound users are not redirected to welcome');

  resetScenario();
  const hatchedPet = { id: 'pet-1', hatchStatus: 'HATCHED', prototype: '玉兔' };
  let resolvePetList;
  app.globalData.authReady = Promise.resolve({ userId: 42, hasPhone: true });
  requestGetPromise = new Promise((resolve) => { resolvePetList = resolve; });
  const coldStartPage = makePage();
  coldStartPage.onLoad();
  await flushPageTasks();
  assert.strictEqual(requestGetCalls, 1, 'cold start restores the server pet after login');
  assert.strictEqual(coldStartPage.data.petRestoreLoading, true,
    'empty state remains hidden while the server pet is restoring');
  resolvePetList([hatchedPet]);
  await new Promise((resolve) => setImmediate(resolve));
  // home 在缓存列表上补 petType 别名（prototype 的 WXML 安全名，见 CLAUDE.md）
  const hatchedPetWithAlias = { ...hatchedPet, petType: '玉兔' };
  assert.deepStrictEqual(lastActivePet, hatchedPetWithAlias, 'server pet is saved to local cache');
  assert.deepStrictEqual(cachedPetsArg, [hatchedPetWithAlias], 'server pet list is written to the multi-pet cache');
  assert.strictEqual(coldStartPage.data.petRestoreLoading, false,
    'restoration completes after the server pet is returned');
  assert.strictEqual(coldStartPage.data.stage, 'hatched', 'hatched server pet renders the success state');
  assert.strictEqual(showTabBarCalls, 0,
    'custom floating tab bar replaces the native tab bar after restoration');

  // ===== 手机号授权断言 =====
  resetScenario();
  ensureSession = { userId: 42, hasPhone: false };
  markPhoneResult = { userId: 42, hasPhone: true };
  const authorizationPage = makePage();
  authorizationPage.setData({ showPhoneAuthorization: true });
  await authorizationPage.onAuthorizePhone({ detail: { code: 'test-phone-code' } });
  assert.strictEqual(bindPhoneCalls, 1);
  assert.deepStrictEqual(applySessionArgument, markPhoneResult, 'bound session syncs with app state');
  assert.strictEqual(authorizationPage.data.showPhoneAuthorization, false);
  assert.strictEqual(authorizationPage.data.authorizingPhone, false);
  assert.strictEqual(navigatedTo, null, 'post-hatch binding stays on home');

  resetScenario();
  const rejectedPage = makePage();
  rejectedPage.setData({ showPhoneAuthorization: true });
  await rejectedPage.onAuthorizePhone({ detail: {} });
  assert.strictEqual(bindPhoneCalls, 0, 'rejected phone authorization does not bind');
  assert.strictEqual(navigatedTo, null, 'rejected phone authorization does not navigate');
  assert.strictEqual(rejectedPage.data.authorizingPhone, false);
  assert.strictEqual(toastTitle, '需要绑定手机号后才能继续使用');
  assert.strictEqual(rejectedPage.data.showPhoneAuthorization, true, 'refusal keeps the binding requirement');

  resetScenario();
  const missingCodePage = makePage();
  await missingCodePage.onAuthorizePhone();
  assert.strictEqual(bindPhoneCalls, 0, 'missing phone code does not bind');
  assert.strictEqual(navigatedTo, null, 'missing phone code does not navigate');
  assert.strictEqual(missingCodePage.data.authorizingPhone, false);

  resetScenario();
  ensureSession = null;
  const invalidSessionPage = makePage();
  await invalidSessionPage.onAuthorizePhone({ detail: { code: 'test-phone-code' } });
  assert.strictEqual(bindPhoneCalls, 0, 'invalid login session does not bind');
  assert.strictEqual(navigatedTo, null, 'invalid login session does not navigate');
  assert.strictEqual(invalidSessionPage.data.authorizingPhone, false);

  resetScenario();
  ensureSession = { userId: 42, hasPhone: false };
  bindPhoneError = new Error('bind failed');
  const failedBindPage = makePage();
  failedBindPage.setData({ showPhoneAuthorization: true });
  await failedBindPage.onAuthorizePhone({ detail: { code: 'test-phone-code' } });
  assert.strictEqual(bindPhoneCalls, 1, 'binding failure still attempts exactly once');
  assert.strictEqual(navigatedTo, null, 'binding failure does not navigate');
  assert.strictEqual(failedBindPage.data.authorizingPhone, false);
  assert.strictEqual(failedBindPage.data.showPhoneAuthorization, true, 'binding failure keeps the completed hatch gated');
  bindPhoneError = null;
  markPhoneResult = { userId: 42, hasPhone: true };
  await failedBindPage.onAuthorizePhone({ detail: { code: 'test-phone-code' } });
  assert.strictEqual(bindPhoneCalls, 2, 'failed binding can be retried explicitly');
  assert.strictEqual(failedBindPage.data.showPhoneAuthorization, false, 'confirmed successful retry releases the gate');

  resetScenario();
  const closePage = makePage();
  closePage.setData({ showPhoneAuthorization: true });
  closePage.noop();
  assert.strictEqual(closePage.data.showPhoneAuthorization, true, 'tapping the mask cannot skip binding');
  assert.ok(!homeTemplate.includes('onClosePhoneAuthorization'), 'binding dialog has no skip action');
  closePage.onPhonePrivacy();
  assert.strictEqual(navigatedTo, '/pages/privacy/privacy', 'privacy remains accessible before binding');

  resetScenario();
  ensureSession = { userId: 42, hasPhone: false };
  markPhoneResult = { userId: 42, hasPhone: true };
  let resolveBind;
  bindPhonePromise = new Promise((resolve) => { resolveBind = resolve; });
  const concurrentPage = makePage();
  const firstAuthorization = concurrentPage.onAuthorizePhone({ detail: { code: 'test-phone-code' } });
  await flushPageTasks();
  const secondAuthorization = concurrentPage.onAuthorizePhone({ detail: { code: 'test-phone-code' } });
  assert.strictEqual(bindPhoneCalls, 1, 'concurrent taps start only one phone bind');
  resolveBind();
  await Promise.all([firstAuthorization, secondAuthorization]);
  assert.strictEqual(bindPhoneCalls, 1, 'concurrent taps bind only once');
  assert.strictEqual(navigatedTo, null, 'successful binding does not navigate to adoption');
  assert.strictEqual(concurrentPage.data.authorizingPhone, false);

  // ===== Task 7 新增断言：破壳前场景集成 =====
  // 1. 孵化期：environment 被解析且非空
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageHatching = makePage();
  pageHatching.onLoad();
  pageHatching.onShow();
  assert.strictEqual(resolveForPetCalls.length, 1, 'pre-hatch stage resolves environment once on show');
  assert.strictEqual(pageHatching.data.environment && pageHatching.data.environment.weather, 'sunny', 'environment is set');
  assert.strictEqual(timerDelay, nextEnvironmentBoundaryMs, 'environment refresh scheduled');

  // 2. hatched：不解析环境（environment 保持 null）
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched', { sceneUrl: 'https://oss.eggbabe.com/scene/home.png' });
  const pageHatched = makePage();
  pageHatched.onLoad();
  pageHatched.onShow();
  assert.strictEqual(resolveForPetCalls.length, 0, 'hatched stage does not resolve environment');
  assert.strictEqual(pageHatched.data.environment, null, 'hatched environment stays null');

  // 3. onEggTap 事件 -> 调 petStore.recordTouch（沿用现有业务逻辑）
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageTap = makePage();
  pageTap.onLoad();
  pageTap.onShow();
  pageTap.onEggTap();
  assert.ok(lastRecordTouchCall, 'onEggTap records touch via petStore');
  assert.ok(vibrateCalls.length > 0, 'onEggTap triggers vibration');

  // 4. onWindowTap：windowImage 非空 -> dailyWindowVisible=true；空串 -> 不打开
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageWindow = makePage();
  pageWindow.onLoad();
  pageWindow.onShow();
  pageWindow.onWindowTap({ detail: { left: 100, top: 120, width: 120, height: 160 } });
  assert.strictEqual(pageWindow.data.dailyWindowVisible, true, 'window tap opens detail when image exists');
  assert.ok(pageWindow.data.dailyWindowOriginStyle.includes('--daily-window-origin-left:100px'),
    'origin style captures left position');

  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageWindowEmpty = makePage();
  pageWindowEmpty.onLoad();
  pageWindowEmpty.onShow();
  pageWindowEmpty.setData({ environment: { ...pageWindowEmpty.data.environment, windowImage: '' } });
  pageWindowEmpty.onWindowTap({ detail: { left: 100, top: 120, width: 120, height: 160 } });
  assert.notStrictEqual(pageWindowEmpty.data.dailyWindowVisible, true,
    'window tap does nothing when windowImage is empty');

  // 5. onDailyWindowClosed -> dailyWindowVisible=false
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageClose = makePage();
  pageClose.onLoad();
  pageClose.onShow();
  pageClose.onWindowTap({ detail: { left: 0, top: 0, width: 1, height: 1 } });
  assert.strictEqual(pageClose.data.dailyWindowVisible, true);
  pageClose.onDailyWindowClosed();
  assert.strictEqual(pageClose.data.dailyWindowVisible, false, 'close sets visible false');

  // 6. 时段定时器：setTimeout 延迟等于 millisecondsUntilNextEnvironmentBoundary 返回值
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('soon');
  nextEnvironmentBoundaryMs = 45000;
  const pageTimer = makePage();
  pageTimer.onLoad();
  pageTimer.onShow();
  assert.strictEqual(timerDelay, 45000, 'timer delay matches next boundary');

  // 7. onHide/onUnload 清 environmentTimer
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageLifecycle = makePage();
  pageLifecycle.onLoad();
  pageLifecycle.onShow();
  const lifecycleTimerId = pageLifecycle.environmentTimer;
  assert.ok(typeof lifecycleTimerId !== 'undefined' && lifecycleTimerId !== null, 'environment timer is set');
  const toolboxState = { toolboxVisible: true };
  pageLifecycle.getTabBar = () => ({ setData(change) { Object.assign(toolboxState, change); } });
  pageLifecycle.onHide();
  assert.strictEqual(toolboxState.toolboxVisible, false, 'home hide closes the custom tabBar toolbox');
  assert.ok(clearedTimers.includes(lifecycleTimerId), 'onHide clears environment timer');
  clearedTimers = [];
  pageLifecycle.onUnload();
  assert.strictEqual(pageLifecycle.environmentTimer, null, 'onUnload leaves environment timer cleared');

  // 8. onLampTap 切换 lampOn
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageLamp = makePage();
  pageLamp.onLoad();
  pageLamp.onShow();
  assert.strictEqual(pageLamp.data.lampOn, false, 'lamp defaults off');
  pageLamp.onLampTap();
  assert.strictEqual(pageLamp.data.lampOn, true, 'lamp toggles on');
  pageLamp.onLampTap();
  assert.strictEqual(pageLamp.data.lampOn, false, 'lamp toggles off');

  // ===== Task 8 新增断言：companion 图标入口 =====
  // 1. companionActions 包含 wish/learn/draw 且携带图标与锁定状态
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageCompanion = makePage();
  pageCompanion.onLoad();
  pageCompanion.onShow();
  const actions = pageCompanion.data.companionActions;
  assert.ok(Array.isArray(actions), 'companionActions is array');
  assert.strictEqual(actions.length, 3, 'companionActions has three entries');
  assert.deepStrictEqual(actions.map(a => a.key), ['wish', 'learn', 'draw'], 'companionActions keys order');
  actions.forEach((a) => {
    assert.ok(a.icon, `companion action ${a.key} has icon`);
    assert.ok(a.title, `companion action ${a.key} has title`);
    assert.ok('locked' in a, `companion action ${a.key} has locked field`);
  });

  // 2. 解锁 wish 时点击跳转 /pages/wish/wish（300ms setTimeout 后触发 wx.navigateTo）
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageWish = makePage();
  pageWish.onLoad();
  pageWish.onShow();
  pageWish.setData({ wishUnlocked: true, learnUnlocked: true });
  pageWish.onCompanionTap({ currentTarget: { dataset: { key: 'wish' } } });
  assert.strictEqual(timerDelay, 300, 'wish navigation delayed 300ms');
  assert.ok(typeof timerCallback === 'function', 'wish navigation scheduled');
  timerCallback();
  assert.strictEqual(navigatedTo, '/pages/wish/wish', 'wish tap navigates to wish page');

  // 3. 早教班领养后即可直接进入（无 24h 解锁门槛），点击跳转
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching', { createdAt: Date.now() - 2 * 60 * 60 * 1000 }); // 2 小时前领养
  const pageLearnYoung = makePage();
  pageLearnYoung.onLoad();
  pageLearnYoung.onShow();
  pageLearnYoung.onCompanionTap({ currentTarget: { dataset: { key: 'learn' } } });
  assert.strictEqual(timerDelay, 300, 'learn navigation delayed 300ms');
  assert.ok(typeof timerCallback === 'function', 'learn navigation scheduled');
  timerCallback();
  assert.strictEqual(navigatedTo, '/pages/lesson/lesson', 'learn tap navigates to lesson page within the first day');
  assert.strictEqual(pageLearnYoung.data.feedback, '', 'learn tap shows no locked feedback');

  // 4. draw 点击打开涂鸦编辑器（不再显示占位 toast），并把本地缓存的 shell 传给编辑器恢复画布
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const cachedShell = [{ type: 'stroke', tool: 'brush', points: [{ x: 0.3, y: 0.3 }], width: 0.03, color: '#526B4D' }];
  getDoodleShellResult = cachedShell;
  const pageDraw = makePage();
  pageDraw.onLoad();
  pageDraw.onShow();
  pageDraw.onCompanionTap({ currentTarget: { dataset: { key: 'draw' } } });
  assert.strictEqual(pageDraw.data.doodleEditorVisible, true, 'draw entry opens the doodle editor');
  assert.strictEqual(getDoodleShellCalls, 1, 'opening the editor reads the local shell cache');
  assert.deepStrictEqual(pageDraw.data.doodleInitialOperations, cachedShell, 'cached shell passed to editor for restore');
  assert.strictEqual(navigatedTo, null, 'draw entry does not navigate away');
  assert.strictEqual(toastTitle, null, 'draw entry no longer shows the placeholder toast');

  // 4b. 无本地缓存时打开编辑器传空数组（空白开局）
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  getDoodleShellResult = null;
  const pageDrawEmpty = makePage();
  pageDrawEmpty.onLoad();
  pageDrawEmpty.onShow();
  pageDrawEmpty.onCompanionTap({ currentTarget: { dataset: { key: 'draw' } } });
  assert.deepStrictEqual(pageDrawEmpty.data.doodleInitialOperations, [], 'no cache opens editor with empty operations');

  // 5. wish 未解锁时点击给出 feedback，不跳转
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageWishLocked = makePage();
  pageWishLocked.onLoad();
  pageWishLocked.onShow();
  pageWishLocked.setData({ wishUnlocked: false, learnUnlocked: true });
  pageWishLocked.onCompanionTap({ currentTarget: { dataset: { key: 'wish' } } });
  assert.strictEqual(pageWishLocked.data.feedback, '许愿池还在准备中。', 'locked wish shows feedback');
  assert.strictEqual(navigatedTo, null, 'locked wish does not navigate');

  // 6. ready 态渲染破壳入口按钮并显示「查看破壳结果」文案
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('ready', { hatchAt: FIXED_TIMESTAMP });
  const pageReady = makePage();
  pageReady.onLoad();
  pageReady.onShow();
  assert.strictEqual(pageReady.data.stage, 'ready', 'ready stage is recognized');
  assert.strictEqual(pageReady.data.actionLabel, '查看破壳结果', 'ready stage action label invites hatch');

  // 7. ready 态点击破壳入口调 doHatch（启动破壳视频遮罩）
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('ready', { hatchAt: FIXED_TIMESTAMP });
  const pageReadyHatch = makePage();
  pageReadyHatch.onLoad();
  pageReadyHatch.onShow();
  pageReadyHatch.onPrimaryAction();
  assert.strictEqual(pageReadyHatch.data.hatching, true, 'ready onPrimaryAction starts hatching overlay');

  // 8. 涂鸦保存事务成功后，home 只消费已确认的 artUrl，不再重复持久化
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageSave = makePage();
  pageSave.onLoad();
  pageSave.onShow();
  pageSave.setData({ doodleEditorVisible: true });
  const shellOps = [{ type: 'stroke', tool: 'brush', points: [{ x: 0.2, y: 0.2 }], width: 0.03, color: '#526B4D' }];
  await pageSave.onDoodleSaved({
    detail: { ok: true, petId: 'pet-001', artUrl: 'https://oss.eggbabe.com/doodle/pet-001.png', operations: shellOps, empty: false }
  });
  assert.strictEqual(saveDoodleShellCalls, 0, 'home does not duplicate the editor save transaction');
  assert.strictEqual(uploadDoodleCalls, 0, 'home does not upload an already committed artwork');
  assert.strictEqual(saveDoodleCalls, 0, 'home does not submit a second DOODLE action');
  assert.strictEqual(pageSave.data.eggArtUrl, 'https://oss.eggbabe.com/doodle/pet-001.png', 'eggArtUrl updated for scene art layer');
  assert.strictEqual(pageSave.data.doodleEditorVisible, true, 'editor stays open after a successful save; only manual back returns home');

  // 9. 保存空作品会清掉旧作品；未保存关闭不改变 home 当前展示
  pageSave.setData({ eggArtUrl: 'https://oss.eggbabe.com/doodle/old.png' });
  await pageSave.onDoodleSaved({ detail: { ok: true, petId: 'pet-001', artUrl: '', operations: [], empty: true } });
  assert.strictEqual(pageSave.data.eggArtUrl, '', 'empty committed artwork restores the original environment egg');
  pageSave.onDoodleSaved({
    detail: { ok: true, petId: 'another-pet', artUrl: 'https://oss.eggbabe.com/doodle/wrong-pet.png', operations: [], empty: false }
  });
  assert.strictEqual(pageSave.data.eggArtUrl, '', 'home ignores a saved event that belongs to another pet');
  pageSave.setData({ eggArtUrl: 'https://oss.eggbabe.com/doodle/kept.png' });
  pageSave.onDoodleEditorClose();
  assert.strictEqual(pageSave.data.eggArtUrl, 'https://oss.eggbabe.com/doodle/kept.png', 'discarding unsaved edits keeps the last committed artwork');
  assert.strictEqual(pageSave.data.doodleEditorVisible, false, 'closing the editor returns to home');

  // 10. onShow 孵化期回显最新涂鸦 artUrl
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  doodleArtUrlResult = 'https://oss.eggbabe.com/doodle/existing.png';
  const pageRestore = makePage();
  pageRestore.onLoad();
  pageRestore.onShow();
  // getLatestDoodleArtUrl 是异步的，等待微任务落定后再断言
  await flushPageTasks();
  assert.strictEqual(pageRestore.data.eggArtUrl, 'https://oss.eggbabe.com/doodle/existing.png', 'onShow restores the latest doodle artUrl onto the scene');

  // 11. 服务端明确返回空作品时清掉旧图，冷启动恢复宠物后也会拉取作品
  doodleArtUrlResult = '';
  pageRestore.setData({ eggArtUrl: 'https://oss.eggbabe.com/doodle/stale.png' });
  pageRestore.restoreDoodleArt(pageRestore.data.pet);
  await flushPageTasks();
  assert.strictEqual(pageRestore.data.eggArtUrl, '', 'an empty server artwork clears a stale local preview');

  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  stageValue = 'hatching';
  requestGetResult = [{ id: 'pet-cold-start', hatchStatus: 'HATCHING', prototype: '玉兔' }];
  doodleArtUrlResult = 'https://oss.eggbabe.com/doodle/cold-start.png';
  const coldStartDoodlePage = makePage();
  await coldStartDoodlePage.loadPetFromServer();
  await flushPageTasks();
  assert.strictEqual(getLatestDoodleArtUrlCalls, 1, 'cold start restores artwork after loading the pet');
  assert.strictEqual(coldStartDoodlePage.data.eggArtUrl, 'https://oss.eggbabe.com/doodle/cold-start.png', 'cold start shows the committed artwork');

  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  let resolveOldDoodleRestore;
  doodleArtUrlPromise = new Promise(resolve => { resolveOldDoodleRestore = resolve; });
  const restoreRacePage = makePage();
  restoreRacePage.onLoad();
  restoreRacePage.setData({ pet: storedPet });
  const oldRestoreTask = restoreRacePage.restoreDoodleArt(storedPet);
  restoreRacePage.onDoodleSaved({
    detail: { ok: true, petId: 'pet-001', artUrl: 'https://oss.eggbabe.com/doodle/new-save.png', operations: [], empty: false }
  });
  resolveOldDoodleRestore('https://oss.eggbabe.com/doodle/old-restore.png');
  await oldRestoreTask;
  assert.strictEqual(
    restoreRacePage.data.eggArtUrl,
    'https://oss.eggbabe.com/doodle/new-save.png',
    'an older restore response must not overwrite a newer manual save'
  );

  doodleArtUrlPromise = null;
  doodleArtUrlError = new Error('restore failed');
  restoreRacePage.setData({ pet: { ...storedPet, id: 'pet-002' } });
  const failedChangedPetRestore = restoreRacePage.restoreDoodleArt(restoreRacePage.data.pet);
  assert.strictEqual(restoreRacePage.data.eggArtUrl, '', 'switching pets clears the previous pet artwork before restore completes');
  await failedChangedPetRestore;

  // 12. 命名弹层：打开回填当前名字，输入限 10 字符
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageName = makePage();
  pageName.onLoad();
  pageName.onShow();
  pageName.onPetNameTap();
  assert.strictEqual(pageName.data.showNameSheet, true, 'tapping the name pill opens the naming sheet');
  assert.strictEqual(pageName.data.nameDraft, '小白', 'the sheet pre-fills the current pet name');
  pageName.onNameInput({ detail: { value: '一二三四五六七八九十十一' } });
  assert.strictEqual(pageName.data.nameCount, 10, 'the naming input is capped at 10 characters');

  // 13. 命名保存成功：调用 pet-store 并关闭弹层
  updateNicknameResult = { ok: true, alreadyDone: false, pet: { name: '小白白' } };
  pageName.onNameInput({ detail: { value: '小白白' } });
  await pageName.onSaveName();
  assert.strictEqual(updateNicknameCalls, 1, 'saving delegates to petStore.updateNickname');
  assert.strictEqual(lastNicknameValue, '小白白', 'the trimmed draft reaches pet-store');
  assert.strictEqual(pageName.data.showNameSheet, false, 'sheet closes after a successful save');
  assert.strictEqual(pageName.data.pet.name, '小白白', 'the new name renders on the page');

  // 14. 命名保存失败：弹层保留并展示错误
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  updateNicknameResult = { ok: false, message: '昵称含有不适合的内容，请换一个' };
  const pageNameFail = makePage();
  pageNameFail.onLoad();
  pageNameFail.onShow();
  pageNameFail.onPetNameTap();
  pageNameFail.onNameInput({ detail: { value: '诈骗蛋' } });
  await pageNameFail.onSaveName();
  assert.strictEqual(pageNameFail.data.showNameSheet, true, 'sheet stays open when saving fails');
  assert.strictEqual(pageNameFail.data.nameError, '昵称含有不适合的内容，请换一个', 'the failure message surfaces inline');
  assert.strictEqual(pageNameFail.data.savingName, false, 'saving state resets after failure');

  // 14b. 改名后上下切换宠物再切回：名称不得回退旧值（回归：onSaveName 必须同步 this.data.pets，
  // 否则 switchCurrentPet 用列表里的旧对象 setActivePet 覆盖新缓存）
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching', { name: '旧名字' });
  requestGetResult = [
    { id: 'pet-001', prototype: '玉兔', name: '旧名字', hatchStatus: 'EGG', createdAt: 1 },
    { id: 'pet-002', prototype: '玉兔', name: '宝宝B', hatchStatus: 'EGG', createdAt: 2 }
  ];
  updateNicknameResult = { ok: true, alreadyDone: false, pet: { name: '新名字' } };
  const pageRename = makePage();
  pageRename.onLoad();
  pageRename.onShow();
  // 等待 loadPetFromServer 静默刷新落地（两只宠物进列表）
  await flushPageTasks();
  assert.strictEqual(pageRename.data.pets.length, 2, 'server list seeds both incubator pets');
  assert.strictEqual(pageRename.data.pet.name, '旧名字', 'current pet starts with the old name');
  pageRename.onPetNameTap();
  pageRename.onNameInput({ detail: { value: '新名字' } });
  await pageRename.onSaveName();
  assert.strictEqual(pageRename.data.pet.name, '新名字', 'rename renders the new name immediately');
  // 切走再切回；预取与渲染无关本用例，替换为即时完成
  pageRename.prefetchPetAssets = () => Promise.resolve();
  pageRename.switchCurrentPet(1);
  await flushPageTasks();
  assert.strictEqual(pageRename.data.pet.name, '宝宝B', 'swiping down activates the second pet');
  pageRename.switchCurrentPet(0);
  await flushPageTasks();
  assert.strictEqual(lastActivePet && lastActivePet.name, '新名字',
    'switching back must activate the renamed pet, not a stale list copy');
  assert.strictEqual(pageRename.data.pet.name, '新名字',
    'the renamed name must survive switching away and back');

  // 15. 破壳前未命名：打开 home 自动弹出命名框
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching', { name: '' });
  const pageUnnamed = makePage();
  pageUnnamed.onLoad();
  pageUnnamed.onShow();
  assert.strictEqual(pageUnnamed.data.showNameSheet, true, 'unnamed pre-hatch pet auto-opens the naming sheet on home entry');
  assert.strictEqual(pageUnnamed.data.nameDraft, '', 'auto-opened sheet starts with an empty draft');

  // 16. 破壳前已命名：不自动弹
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching', { name: '小白' });
  const pageNamed = makePage();
  pageNamed.onLoad();
  pageNamed.onShow();
  assert.strictEqual(pageNamed.data.showNameSheet, false, 'named pet does not auto-open the naming sheet');

  // 17. 已破壳未命名：不自动弹（仅破壳前引导命名）
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched', { name: '' });
  const pageHatchedUnnamed = makePage();
  pageHatchedUnnamed.onLoad();
  pageHatchedUnnamed.onShow();
  assert.strictEqual(pageHatchedUnnamed.data.showNameSheet, false, 'hatched pet does not auto-open the naming sheet');

  // 18. 场景切换器：展开菜单
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageTester = makePage();
  pageTester.onLoad();
  pageTester.onShow();
  assert.strictEqual(pageTester.data.sceneTesterKey, 'auto', 'scene tester defaults to auto (live environment)');
  assert.strictEqual(pageTester.data.sceneTesterLabel, '实时环境', 'scene tester default label is live environment');
  pageTester.onSceneTesterToggle();
  assert.strictEqual(pageTester.data.sceneTesterOpen, true, 'toggling opens the scene tester menu');
  assert.strictEqual(pageTester.data.sceneTesterOptions.length, 3, 'options = auto + mocked SCENE_OPTIONS');
  assert.strictEqual(pageTester.data.sceneTesterOptions[0].key, 'auto', 'first option is live environment');

  // 19. 场景切换器：选具体场景 → override 生效 + environment 更新 + 定时器暂停
  pageTester.onSceneTesterSelect({ currentTarget: { dataset: { scene: 'winter_snow_night' } } });
  assert.strictEqual(pageTester.data.sceneTesterOpen, false, 'selecting closes the menu');
  assert.strictEqual(pageTester.data.sceneTesterKey, 'winter_snow_night', 'selected scene key reflected');
  assert.strictEqual(pageTester.data.sceneTesterLabel, '冬季 · 降雪 · 夜晚', 'selected scene label composed from season/weather/period');
  assert.ok(pageTester.sceneTestOverride, 'manual override is set after selecting a scene');
  assert.strictEqual(pageTester.sceneTestOverride.key, 'winter_snow_night', 'override holds the selected scene option');
  assert.strictEqual(pageTester.data.environment.className, 'season-winter weather-snow period-night light-night', 'environment rebuilt from override via resolveScene');
  assert.strictEqual(pageTester.data.environment.eggImage, 'https://oss.eggbabe.com/egg/winter_snow_night_egg_right45.webp', 'override egg uses the OSS url of the selected scene');
  const timerIdAfterManual = pageTester.environmentTimer;
  assert.strictEqual(timerIdAfterManual, null, 'manual mode pauses the auto-refresh timer');

  // 20. 场景切换器：选另一场景再切回'实时环境' → 恢复自动推导与定时刷新
  pageTester.onSceneTesterSelect({ currentTarget: { dataset: { scene: 'spring_rain_day' } } });
  assert.strictEqual(pageTester.data.environment.className, 'season-spring weather-rain period-day light-midday', 'switching scenes rebuilds environment');
  pageTester.onSceneTesterSelect({ currentTarget: { dataset: { scene: 'auto' } } });
  assert.strictEqual(pageTester.sceneTestOverride, null, 'selecting auto clears the override');
  assert.strictEqual(pageTester.data.sceneTesterKey, 'auto', 'auto key reflected after switching back');
  assert.strictEqual(pageTester.data.environment.className, 'season-summer weather-sunny period-day light-midday', 'auto mode restores live-derived environment');
  assert.ok(typeof timerCallback === 'function', 'auto mode reschedules the environment refresh timer');

  // 21. 涂鸦编辑器打开时切换器不可用
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pageTesterDoodle = makePage();
  pageTesterDoodle.onLoad();
  pageTesterDoodle.onShow();
  pageTesterDoodle.setData({ doodleEditorVisible: true });
  pageTesterDoodle.onSceneTesterToggle();
  assert.strictEqual(pageTesterDoodle.data.sceneTesterOpen, false, 'scene tester stays closed while doodle editor is open');

  // ===== 破壳后故事场景断言 =====
  // 22. hatched：拉取故事状态写入场景字段，并按 10 分钟间隔轮询
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched', { sceneUrl: 'https://oss.eggbabe.com/scene/home.png' });
  storyStateResult = {
    bigSceneName: '在家', smallSceneName: '卧室',
    imageUrl: 'https://oss.eggbabe.com/story/bedroom.png',
    tagImageUrl: 'https://oss.eggbabe.com/story/window.png'
  };
  const pageStory = makePage();
  pageStory.onLoad();
  pageStory.onShow();
  await flushPageTasks();
  assert.strictEqual(getStoryStateCalls >= 1, true, 'hatched home loads the story state');
  assert.strictEqual(lastStoryStatePetId, 'pet-001', 'story state is queried by pet id');
  assert.strictEqual(pageStory.data.storyImageUrl, 'https://oss.eggbabe.com/story/bedroom.png', 'story image url drives the background');
  assert.strictEqual(pageStory.data.storyTagImageUrl, 'https://oss.eggbabe.com/story/window.png', 'story tag image url stored');
  assert.strictEqual(pageStory.data.storyWindowAvailable, true, 'home bedroom with a tag image enables the window hotspot');
  assert.strictEqual(pageStory.data.storyAtHome, true, 'at-home big scene enables the chat icon');
  assert.strictEqual(intervalDelay, 600000, 'story state refreshes every 10 minutes');
  assert.ok(pageStory.storyTimer, 'story refresh interval is active');

  // 23. 窗户可用条件：非卧室、非在家、无窗景图均不可用
  const windowOffCases = [
    { bigSceneName: '在家', smallSceneName: '客厅', imageUrl: 'u', tagImageUrl: 't' },
    { bigSceneName: '户外', smallSceneName: '卧室', imageUrl: 'u', tagImageUrl: 't' },
    { bigSceneName: '在家', smallSceneName: '卧室', imageUrl: 'u', tagImageUrl: null }
  ];
  for (const state of windowOffCases) {
    resetScenario();
    cachedSession = { userId: 42, hasPhone: true };
    requirePetStage('hatched');
    storyStateResult = state;
    const pageWindowOff = makePage();
    pageWindowOff.onLoad();
    pageWindowOff.onShow();
    await flushPageTasks();
    await flushPageTasks();
    assert.strictEqual(pageWindowOff.data.storyWindowAvailable, false,
      `window hotspot must stay off for ${state.bigSceneName}/${state.smallSceneName}/tag=${state.tagImageUrl}`);
  }

  // 24. 后端返回 null（无激活状态）：场景字段清空
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  storyStateResult = null;
  const pageStoryEmpty = makePage();
  pageStoryEmpty.onLoad();
  pageStoryEmpty.onShow();
  await flushPageTasks();
  assert.strictEqual(pageStoryEmpty.data.storyImageUrl, '', 'null story state clears the background');
  assert.strictEqual(pageStoryEmpty.data.storyWindowAvailable, false, 'null story state disables the window hotspot');
  assert.strictEqual(pageStoryEmpty.data.storyAtHome, false, 'null story state keeps the chat icon hidden');

  // 24b. 非"在家"大场景：聊天 icon 隐藏，但有小纸条时信封仍显示
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  dailyNoteTodayResult = { date: '2026-11-01', title: '户外', content: 'c', game: null };
  storyStateResult = {
    bigSceneName: '户外', smallSceneName: '公园',
    imageUrl: 'https://oss.eggbabe.com/story/park.png', tagImageUrl: ''
  };
  const pageOutdoor = makePage();
  pageOutdoor.onLoad();
  pageOutdoor.onShow();
  await flushPageTasks();
  assert.strictEqual(pageOutdoor.data.stage, 'hatched', 'non-home big scene still renders the post-hatch scene');
  assert.strictEqual(pageOutdoor.data.storyAtHome, false, 'non-home big scene keeps the chat icon hidden');
  assert.deepStrictEqual(pageOutdoor.data.dailyNote, dailyNoteTodayResult,
    'non-home big scene still exposes the envelope through the daily note');

  // 25. 破壳前：不拉取故事状态
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatching');
  const pagePreHatchStory = makePage();
  pagePreHatchStory.onLoad();
  pagePreHatchStory.onShow();
  assert.strictEqual(getStoryStateCalls, 0, 'pre-hatch home does not query the story state');
  assert.strictEqual(pagePreHatchStory.data.storyImageUrl, '', 'pre-hatch home keeps story fields empty');

  // 26. 点击窗户热区：弹层打开并携带热区原点；关闭后复原
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pageStoryWindow = makePage();
  pageStoryWindow.onLoad();
  pageStoryWindow.onShow();
  pageStoryWindow.setData({ storyWindowAvailable: true, storyTagImageUrl: 'https://oss.eggbabe.com/story/window.png' });
  pageStoryWindow.onStoryWindowTap();
  assert.strictEqual(pageStoryWindow.data.storyWindowVisible, true, 'window tap opens the story window layer');
  assert.ok(pageStoryWindow.data.storyWindowOriginStyle.includes('--daily-window-origin-left:200px'),
    'origin style captures the hotspot rect');
  pageStoryWindow.onStoryWindowClosed();
  assert.strictEqual(pageStoryWindow.data.storyWindowVisible, false, 'closing hides the story window layer');

  // 27. 窗户不可用时不打开弹层
  pageStoryWindow.setData({ storyWindowAvailable: false });
  pageStoryWindow.onStoryWindowTap();
  assert.strictEqual(pageStoryWindow.data.storyWindowVisible, false, 'window tap does nothing when the hotspot is unavailable');

  // 28. onHide/onUnload 清理故事轮询定时器
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pageStoryLifecycle = makePage();
  pageStoryLifecycle.onLoad();
  pageStoryLifecycle.onShow();
  const storyTimerId = pageStoryLifecycle.storyTimer;
  assert.ok(storyTimerId, 'story interval is set after show');
  pageStoryLifecycle.onHide();
  assert.ok(clearedIntervals.includes(storyTimerId), 'onHide clears the story interval');
  pageStoryLifecycle.onUnload();
  assert.strictEqual(pageStoryLifecycle.storyTimer, null, 'onUnload leaves the story interval cleared');

  // 29. 拉取失败保留旧场景
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pageStoryFail = makePage();
  pageStoryFail.onLoad();
  pageStoryFail.onShow();
  await flushPageTasks();
  pageStoryFail.setData({ storyImageUrl: 'https://oss.eggbabe.com/story/old.png' });
  storyStateError = new Error('network unavailable');
  await pageStoryFail.loadStoryState();
  assert.strictEqual(pageStoryFail.data.storyImageUrl, 'https://oss.eggbabe.com/story/old.png',
    'a failed story refresh keeps the previous scene');

  // 30. 背景横向拖拽：超过阈值才平移，位移按增益 1.8 放大，范围钳制在 [-屏宽, 0]
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pageDrag = makePage();
  pageDrag.onLoad();
  pageDrag.onShow();
  pageDrag.setData({ storyImageUrl: 'https://oss.eggbabe.com/story/pano.png' });
  pageDrag.onStoryDragStart({ touches: [{ clientX: 300 }] });
  pageDrag.onStoryDragMove({ touches: [{ clientX: 295 }] });
  assert.strictEqual(pageDrag.data.storyScrollX, 0, 'movement below the threshold does not drag the background');
  pageDrag.onStoryDragMove({ touches: [{ clientX: 100 }] });
  assert.strictEqual(pageDrag.data.storyScrollX, -360, 'drag translates the track by the gesture delta times the 1.8 gain');
  pageDrag.onStoryDragMove({ touches: [{ clientX: -500 }] });
  assert.strictEqual(pageDrag.data.storyScrollX, -375, 'drag is clamped to one screen width (mock windowWidth 375)');
  pageDrag.onStoryDragMove({ touches: [{ clientX: 900 }] });
  assert.strictEqual(pageDrag.data.storyScrollX, 0, 'drag is clamped at the right edge');
  pageDrag.onStoryDragEnd();

  // 31. 拖拽后的 tap 不触发窗户弹层；无故事背景时拖拽不生效
  pageDrag.setData({ storyWindowAvailable: true, storyTagImageUrl: 'https://oss.eggbabe.com/story/window.png' });
  pageDrag.onStoryDragStart({ touches: [{ clientX: 300 }] });
  pageDrag.onStoryDragMove({ touches: [{ clientX: 100 }] });
  pageDrag.onStoryDragEnd();
  pageDrag.onStoryWindowTap();
  assert.strictEqual(pageDrag.data.storyWindowVisible, false, 'a tap after dragging does not open the window layer');
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pageNoBg = makePage();
  pageNoBg.onLoad();
  pageNoBg.onShow();
  pageNoBg.onStoryDragStart({ touches: [{ clientX: 300 }] });
  pageNoBg.onStoryDragMove({ touches: [{ clientX: 100 }] });
  assert.strictEqual(pageNoBg.data.storyScrollX, 0, 'no story background means no drag');

  // 31a. 多宠换宠手势不被历史拖拽标志卡死（回归：_storyDragMoved 跨手势残留曾导致划不回）
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pageSwitchBack = makePage();
  pageSwitchBack.onLoad();
  pageSwitchBack.onShow();
  requestGetResult = makeTwoPetList().map((vo) => ({ ...vo }));
  await pageSwitchBack.loadPetFromServer();
  assert.strictEqual(pageSwitchBack.data.currentPetIndex, 0, 'first load lands on the earliest adopted pet');
  // 模拟上滑切到破壳宠物（index 1）。切换改为预取就绪后置换：先等预取 promise，
  // 再 flush 淡入回调（renderPet 后的解锁 setTimeout）
  pageSwitchBack.onPetSwipeStart({ touches: [{ clientX: 187, clientY: 500 }] });
  pageSwitchBack.onPetSwipeEnd({ changedTouches: [{ clientX: 187, clientY: 300 }] });
  await new Promise((resolve) => setImmediate(resolve));
  await new Promise((resolve) => setImmediate(resolve));
  const fadeInTimer = timerCallback;
  if (typeof fadeInTimer === 'function') fadeInTimer();
  assert.strictEqual(pageSwitchBack.data.currentPetIndex, 1, 'swipe up switches to the second pet');
  await flushPageTasks();
  // 在故事空间横向拖拽一次（drag.moved=true，置位 _storyDragMoved）。必须先有 storyImageUrl，
  // 否则 onStoryDragStart 直接 return，标志不会置位、测试就复现不了 bug
  pageSwitchBack.setData({ storyImageUrl: 'https://oss.eggbabe.com/story/pano.png' });
  pageSwitchBack.onStoryDragStart({ touches: [{ clientX: 300 }] });
  pageSwitchBack.onStoryDragMove({ touches: [{ clientX: 100 }] });
  pageSwitchBack.onStoryDragEnd();
  // 下滑想切回：新手势 touchstart 先到 .page——必须清掉残留标志，否则换宠被误拦
  pageSwitchBack.onPetSwipeStart({ touches: [{ clientX: 187, clientY: 300 }] });
  pageSwitchBack.onPetSwipeEnd({ changedTouches: [{ clientX: 187, clientY: 500 }] });
  await new Promise((resolve) => setImmediate(resolve));
  await new Promise((resolve) => setImmediate(resolve));
  const fadeInTimer2 = timerCallback;
  if (typeof fadeInTimer2 === 'function') fadeInTimer2();
  assert.strictEqual(pageSwitchBack.data.currentPetIndex, 0,
    'swipe down after a horizontal story drag switches back to the first pet (stale drag flag cleared)');

  // 31b. 主轴判定（方案A）：垂直换宠滑动带横向漂移时——背景零位移、手势不被吞
  // 旧实现 6px 横拖阈值 + 只看 dx：漂移超 6px 背景被误拖（1.8 增益放大），且 moved 置位吞掉换宠
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pageAxis = makePage();
  pageAxis.onLoad();
  pageAxis.onShow();
  const petListAxis = makeTwoPetList();
  requestGetResult = petListAxis.map((vo) => ({ ...vo }));
  await pageAxis.loadPetFromServer();
  assert.strictEqual(pageAxis.data.currentPetIndex, 0, 'axis scenario starts on the first pet');
  pageAxis.setData({ storyImageUrl: 'https://oss.eggbabe.com/story/pano.png' });
  // 真实事件序：子节点（pet-view/热区）touchstart 先触发故事拖拽起点，再冒泡到 .page 换宠起点；
  // 两 handler 对共享标志均幂等清零，先后次序不影响行为
  pageAxis.onStoryDragStart({ touches: [{ clientX: 300, clientY: 500 }] });
  pageAxis.onPetSwipeStart({ touches: [{ clientX: 300, clientY: 500 }] });
  // 上滑换宠，手指带 8px 横向漂移
  pageAxis.onStoryDragMove({ touches: [{ clientX: 305, clientY: 480 }] });
  pageAxis.onStoryDragMove({ touches: [{ clientX: 298, clientY: 440 }] });
  pageAxis.onStoryDragMove({ touches: [{ clientX: 292, clientY: 400 }] });
  assert.strictEqual(pageAxis.data.storyScrollX, 0, 'vertical swipe with drift never drags the background');
  pageAxis.onStoryDragEnd();
  pageAxis.onPetSwipeEnd({ changedTouches: [{ clientX: 292, clientY: 400 }] });
  await new Promise((resolve) => setImmediate(resolve));
  await new Promise((resolve) => setImmediate(resolve));
  const axisFadeIn = timerCallback;
  if (typeof axisFadeIn === 'function') axisFadeIn();
  assert.strictEqual(pageAxis.data.currentPetIndex, 1,
    'vertical gesture is not swallowed by the story drag flag');

  // 31c. 主轴判定：45 度附近水平优先——|dx| >= |dy| 锁水平，背景照常拖拽
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pageAxisH = makePage();
  pageAxisH.onLoad();
  pageAxisH.onShow();
  pageAxisH.setData({ storyImageUrl: 'https://oss.eggbabe.com/story/pano.png' });
  pageAxisH.onStoryDragStart({ touches: [{ clientX: 300, clientY: 500 }] });
  pageAxisH.onStoryDragMove({ touches: [{ clientX: 270, clientY: 470 }] });
  assert.strictEqual(pageAxisH.data.storyScrollX, -54,
    'diagonal swipe (|dx| >= |dy|) locks horizontal and drags the background');
  pageAxisH.onStoryDragEnd();

  // 31d. 主轴一次锁死不反悔：垂直锁定后中途拐成水平，背景保持原位不动
  pageAxisH.onStoryDragStart({ touches: [{ clientX: 300, clientY: 500 }] });
  pageAxisH.onStoryDragMove({ touches: [{ clientX: 300, clientY: 480 }] });
  pageAxisH.onStoryDragMove({ touches: [{ clientX: 400, clientY: 380 }] });
  assert.strictEqual(pageAxisH.data.storyScrollX, -54,
    'axis lock is one-way: a gesture locked vertical stays vertical');
  pageAxisH.onStoryDragEnd();

  // 31d-2. 锁垂直的手势不受 onPetSwipeEnd 终点 45 度校验否决：
  // 上滑早期锁垂直（dy 主导），后期横向漂移追平 |dx|>=|dy|——终点校验若仍按整体位移判，
  // 会落入「背景没动 + 换宠也没发生」的两不沾区。锁死语义 = 垂直轴消费到底
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pageLockV = makePage();
  pageLockV.onLoad();
  pageLockV.onShow();
  requestGetResult = makeTwoPetList().map((vo) => ({ ...vo }));
  await pageLockV.loadPetFromServer();
  pageLockV.setData({ storyImageUrl: 'https://oss.eggbabe.com/story/pano.png' });
  pageLockV.onStoryDragStart({ touches: [{ clientX: 300, clientY: 500 }] });
  pageLockV.onPetSwipeStart({ touches: [{ clientX: 300, clientY: 500 }] });
  // 早期明显垂直：锁 vertical
  pageLockV.onStoryDragMove({ touches: [{ clientX: 302, clientY: 430 }] });
  // 后期横向漂移追平 |dx|=|dy|=120：终点 (420, 380)
  pageLockV.onStoryDragMove({ touches: [{ clientX: 420, clientY: 380 }] });
  assert.strictEqual(pageLockV.data.storyScrollX, 0, 'vertical-locked gesture never drags the background');
  pageLockV.onStoryDragEnd();
  pageLockV.onPetSwipeEnd({ changedTouches: [{ clientX: 420, clientY: 380 }] });
  await new Promise((resolve) => setImmediate(resolve));
  await new Promise((resolve) => setImmediate(resolve));
  const lockVFadeIn = timerCallback;
  if (typeof lockVFadeIn === 'function') lockVFadeIn();
  assert.strictEqual(pageLockV.data.currentPetIndex, 1,
    'a vertical-locked swipe still switches pets even when final drift makes |dx| >= |dy|');

  // 31e. 指示点可点选换宠（方案D）：点第 n 个 dot 直接切到第 n 只宠物，弹层打开时不响应
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pageDots = makePage();
  pageDots.onLoad();
  pageDots.onShow();
  const petListDots = makeTwoPetList();
  requestGetResult = petListDots.map((vo) => ({ ...vo }));
  await pageDots.loadPetFromServer();
  assert.strictEqual(pageDots.data.currentPetIndex, 0, 'dots scenario starts on the first pet');
  pageDots.onPetDotTap({ currentTarget: { dataset: { index: 1 } } });
  await new Promise((resolve) => setImmediate(resolve));
  await new Promise((resolve) => setImmediate(resolve));
  const dotFadeIn = timerCallback;
  if (typeof dotFadeIn === 'function') dotFadeIn();
  assert.strictEqual(pageDots.data.currentPetIndex, 1, 'tapping the second dot switches to the second pet');
  // 点当前宠物的 dot：幂等，不触发切换
  pageDots.onPetDotTap({ currentTarget: { dataset: { index: 1 } } });
  assert.strictEqual(pageDots.data.currentPetIndex, 1, 'tapping the active dot is a no-op');
  // 弹层打开期间点 dot：不响应（与手势换宠同一闸门）
  pageDots.setData({ showNameSheet: true });
  pageDots.onPetDotTap({ currentTarget: { dataset: { index: 0 } } });
  assert.strictEqual(pageDots.data.currentPetIndex, 1, 'dots do not switch while a sheet is open');

  // 32. 聊天入口按原型加载线上 PNG，未知原型使用玉兔。
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched', { prototype: '玉兔' });
  const pageRabbitIcon = makePage();
  pageRabbitIcon.onLoad();
  pageRabbitIcon.onShow();
  assert.strictEqual(pageRabbitIcon.data.storyChatIcon, 'https://oss.eggbabe.com/default-ip/rabbit/rabbit-icon.png', 'rabbit prototype loads the online rabbit icon');

  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched', { prototype: '锦鲤' });
  const pageKoiIcon = makePage();
  pageKoiIcon.onLoad();
  pageKoiIcon.onShow();
  assert.strictEqual(pageKoiIcon.data.storyChatIcon, 'https://oss.eggbabe.com/default-ip/fish/fish-icon.png', 'koi prototype loads the online fish icon');

  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched', { prototype: '未知兽' });
  const pageEggIcon = makePage();
  pageEggIcon.onLoad();
  pageEggIcon.onShow();
  assert.strictEqual(pageEggIcon.data.storyChatIcon, 'https://oss.eggbabe.com/default-ip/rabbit/rabbit-icon.png', 'unknown prototype falls back to the online rabbit icon');

  // 下载完成前不给 image 远程地址，且旧宠物、隐藏、卸载后的回调不能覆盖当前页面。
  resetScenario();
  deferPetIcons = true;
  requirePetStage('hatched');
  const pageCachedIcon = makePage();
  assert.strictEqual(pageCachedIcon.data.storyChatIcon, '');
  pageCachedIcon.renderPet(storedPet);
  assert.strictEqual(pageCachedIcon.data.storyChatIcon, '', 'pending download does not trigger image direct loading');
  pageCachedIcon.renderPet({ ...storedPet, id: 'pet-koi', prototype: '锦鲤' });
  petIconCallbacks[1]('wxfile://saved/fish.png');
  petIconCallbacks[0]('wxfile://saved/rabbit.png');
  assert.strictEqual(pageCachedIcon.data.storyChatIcon, 'wxfile://saved/fish.png', 'late rabbit download cannot replace the fish icon');
  pageCachedIcon.renderPet(storedPet);
  assert.strictEqual(pageCachedIcon.data.storyChatIcon, '', 'switching prototype clears the previous icon');
  const hiddenIconCallback = petIconCallbacks[2];
  pageCachedIcon.onHide();
  hiddenIconCallback('wxfile://saved/rabbit.png');
  assert.strictEqual(pageCachedIcon.data.storyChatIcon, '', 'hidden page ignores late icon downloads');
  pageCachedIcon.renderPet(storedPet);
  pageCachedIcon.onUnload();
  petIconCallbacks[3]('wxfile://saved/rabbit.png');
  assert.strictEqual(pageCachedIcon.data.storyChatIcon, '', 'unloaded page ignores late icon downloads');

  // 32a. 百宝箱写真入口跟随当前已破壳宠物，不受故事场景限制。
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pagePhotoEntry = makePage();
  pagePhotoEntry.onLoad();
  pagePhotoEntry.onShow();
  let photoTabData;
  pagePhotoEntry.getTabBar = () => ({ setData(data) { photoTabData = data; } });
  pagePhotoEntry.syncTabBar();
  assert.strictEqual(photoTabData.photoPetId, 'pet-001');
  pagePhotoEntry.setData({ pet: { id: 'pet-002' } });
  pagePhotoEntry.syncTabBar();
  assert.strictEqual(photoTabData.photoPetId, 'pet-002', '写真入口跟随切换后的宠物');
  pagePhotoEntry.setData({ stage: 'waiting' });
  pagePhotoEntry.syncTabBar();
  assert.strictEqual(photoTabData.photoPetId, '', '未破壳时隐藏写真入口');

  // 32b. 百宝箱整体仅对已破壳宠物显示；未破壳时连同 tabBar 一起隐藏
  assert.strictEqual(photoTabData.hidden, true, '未破壳时隐藏整个百宝箱');
  pagePhotoEntry.setData({ stage: 'hatched', pet: { id: 'pet-001' } });
  pagePhotoEntry.syncTabBar();
  assert.strictEqual(photoTabData.hidden, false, '已破壳时显示百宝箱');
  pagePhotoEntry.setData({ stage: 'ready' });
  pagePhotoEntry.syncTabBar();
  assert.strictEqual(photoTabData.hidden, true, '待破壳(ready)仍隐藏百宝箱');
  pagePhotoEntry.setData({ stage: 'empty', pet: null });
  pagePhotoEntry.syncTabBar();
  assert.strictEqual(photoTabData.hidden, true, '无宠物时隐藏百宝箱');

  // 33. 背景图加载后按真实宽高比扩展轨道，初始居中，整张图任何区域都能拖到
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pagePano = makePage();
  pagePano.onLoad();
  pagePano.onShow();
  pagePano.setData({ storyImageUrl: 'https://oss.eggbabe.com/story/pano.png' });
  // 2823x1672 全景，屏高 667 → 轨道宽 round(667 * 2823/1672) = 1126
  pagePano.onStoryBgLoad({ detail: { width: 2823, height: 1672 } });
  assert.strictEqual(pagePano.data.storyTrackWidthPx, 1126, 'track width follows the image aspect ratio');
  assert.ok(pagePano.data.storyTrackWidthStyle.includes('width:1126px'), 'track width style written');
  assert.ok(pagePano.data.storyWindowHotspotStyle.includes('left:631px'), 'window hotspot repositioned to 56% of the track');
  assert.strictEqual(pagePano.data.storyScrollX, -376, 'initial scroll position centers the track (-round((1126-375)/2))');
  pagePano.onStoryDragStart({ touches: [{ clientX: 800 }] });
  pagePano.onStoryDragMove({ touches: [{ clientX: 0 }] });
  assert.strictEqual(pagePano.data.storyScrollX, -751, 'drag range extends to track width minus one screen (1126-375)');
  pagePano.onStoryDragEnd();
  // 同尺寸图重复加载：保留用户当前拖拽位置，不重新居中
  pagePano.onStoryBgLoad({ detail: { width: 2823, height: 1672 } });
  assert.strictEqual(pagePano.data.storyScrollX, -751, 'reloading a same-size image keeps the dragged position');
  // 竖图（宽<高）：轨道不窄于屏宽，不可拖
  pagePano.onStoryBgLoad({ detail: { width: 600, height: 1200 } });
  assert.strictEqual(pagePano.data.storyTrackWidthPx, 375, 'portrait image falls back to one screen width without drag');
  assert.strictEqual(pagePano.data.storyScrollX, 0, 'portrait image has no scroll offset');

  // 34. 故事状态 caption toast：首弹 5000ms 后淡出；相同 caption 轮询不重弹；caption 变化再弹
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  storyStateResult = {
    bigSceneName: '在家', smallSceneName: '卧室',
    imageUrl: 'u', tagImageUrl: 't',
    caption: '阳光正好，我在卧室发呆'
  };
  const pageCaption = makePage();
  pageCaption.onLoad();
  pageCaption.onShow();
  await flushPageTasks();
  assert.strictEqual(pageCaption.data.storyCaptionToastText, '阳光正好，我在卧室发呆', 'caption toast shows the story state caption');
  assert.strictEqual(pageCaption.data.storyCaptionToastVisible, true, 'caption toast fades in');
  assert.strictEqual(timerDelay, 5000, 'caption toast displays for 5000ms');
  // 展示结束：先淡出，180ms 后卸载文本
  timerCallback();
  assert.strictEqual(pageCaption.data.storyCaptionToastVisible, false, 'caption toast fades out after 5000ms');
  assert.strictEqual(timerDelay, 180, 'caption toast fade lasts 180ms');
  timerCallback();
  assert.strictEqual(pageCaption.data.storyCaptionToastText, '', 'caption toast text unmounted after fade');

  // 相同 caption 再次轮询：不重弹、不动计时器
  const clearedBeforeRepoll = clearedTimers.length;
  await pageCaption.loadStoryState();
  await flushPageTasks();
  assert.strictEqual(pageCaption.data.storyCaptionToastText, '', 'same caption does not re-show the toast');
  assert.strictEqual(clearedTimers.length, clearedBeforeRepoll, 'same caption does not touch toast timers');

  // caption 变化：再次弹出
  storyStateResult = { ...storyStateResult, caption: '有点困了，想小憩一下' };
  await pageCaption.loadStoryState();
  await flushPageTasks();
  assert.strictEqual(pageCaption.data.storyCaptionToastText, '有点困了，想小憩一下', 'changed caption re-shows the toast');
  assert.strictEqual(pageCaption.data.storyCaptionToastVisible, true, 'changed caption toast fades in again');

  // 35. caption toast 去重：onShow 内 renderPet(缓存) + renderPet(服务端刷新) 各触发一次
  // refreshStoryState，首开与返回主页都只能弹一条 caption（池长 1 时每次 rotate 恰好消费 1 次随机数）
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  // 服务端刷新返回相同宠物，使 onShow 内 renderPet 执行两次（缓存回显 + 服务端刷新）
  requestGetResult = [{ id: 'pet-001', hatchStatus: 'HATCHED', prototype: '玉兔' }];
  storyStateResult = {
    bigSceneName: '在家', smallSceneName: '卧室',
    imageUrl: 'u', tagImageUrl: 't',
    caption: '只有一条配文'
  };
  const pageDup = makePage();
  let randomCalls = 0;
  const originalRandom = Math.random;
  Math.random = () => { randomCalls += 1; return 0.42; };
  pageDup.onLoad();
  pageDup.onShow();
  for (let i = 0; i < 6; i++) await Promise.resolve();
  assert.strictEqual(pageDup.data.storyCaptionToastText, '只有一条配文', 'first open shows the caption toast');
  assert.strictEqual(randomCalls, 1, 'first open rotates the caption exactly once');
  // 模拟离开再返回：onHide 只清计时器不清轮换池，onShow 双次 refreshStoryState 不得重弹
  pageDup.onHide();
  randomCalls = 0;
  pageDup.onShow();
  for (let i = 0; i < 6; i++) await Promise.resolve();
  Math.random = originalRandom;
  assert.strictEqual(randomCalls, 1, 'returning home rotates the caption exactly once');

  // 36. 松手惯性：快速甩动松手后继续衰减滚动并撞边界停住；停稳后松手不启动惯性
  resetScenario();
  cachedSession = { userId: 42, hasPhone: true };
  requirePetStage('hatched');
  const pageInertia = makePage();
  pageInertia.onLoad();
  pageInertia.onShow();
  pageInertia.setData({ storyImageUrl: 'https://oss.eggbabe.com/story/pano.png' });
  // 轨道宽 1126，初始居中 -376，可平移范围 [-751, 0]
  pageInertia.onStoryBgLoad({ detail: { width: 2823, height: 1672 } });
  // 快速甩动：200px/16ms，经增益后速度约 -22.5 px/ms
  pageInertia.onStoryDragStart({ touches: [{ clientX: 700 }], timeStamp: 1000 });
  pageInertia.onStoryDragMove({ touches: [{ clientX: 500 }], timeStamp: 1016 });
  assert.strictEqual(pageInertia.data.storyScrollX, -736, 'gain-amplified flick lands at base + delta * 1.8');
  pageInertia.onStoryDragEnd({ timeStamp: 1032 });
  assert.ok(pageInertia._storyInertiaTimer, 'a fast flick starts the inertia timer on release');
  // 手动推进一帧：速度衰减后单帧位移约 -338px，直接撞到左边界并停止
  intervalCallback();
  assert.strictEqual(pageInertia.data.storyScrollX, -751, 'inertia frame clamps at the left edge');
  assert.strictEqual(pageInertia._storyInertiaTimer, null, 'inertia stops after hitting the boundary');
  // 停稳后松手（采样已过期）：不启动惯性
  pageInertia.onStoryDragStart({ touches: [{ clientX: 700 }], timeStamp: 2000 });
  pageInertia.onStoryDragMove({ touches: [{ clientX: 600 }], timeStamp: 2016 });
  pageInertia.onStoryDragEnd({ timeStamp: 2200 });
  assert.strictEqual(pageInertia._storyInertiaTimer, null, 'a settled finger does not start inertia');
  // 先向右拖离左边界，再慢速拖动：速度低于启动阈值，不启动惯性
  pageInertia.onStoryDragStart({ touches: [{ clientX: 100 }], timeStamp: 2500 });
  pageInertia.onStoryDragMove({ touches: [{ clientX: 200 }], timeStamp: 3000 });
  pageInertia.onStoryDragEnd({ timeStamp: 3100 });
  assert.strictEqual(pageInertia._storyInertiaTimer, null, 'stale release after the reposition drag does not start inertia');
  pageInertia.onStoryDragStart({ touches: [{ clientX: 700 }], timeStamp: 4000 });
  pageInertia.onStoryDragMove({ touches: [{ clientX: 690 }], timeStamp: 4500 });
  pageInertia.onStoryDragEnd({ timeStamp: 4510 });
  assert.strictEqual(pageInertia._storyInertiaTimer, null, 'a slow drag below the velocity floor does not start inertia');
  // onHide 清理进行中的惯性定时器
  pageInertia._startStoryInertia(-1);
  const inertiaTimerId = pageInertia._storyInertiaTimer;
  assert.ok(inertiaTimerId, 'inertia timer is running before hide');
  pageInertia.onHide();
  assert.strictEqual(pageInertia._storyInertiaTimer, null, 'onHide stops the inertia timer');
  assert.ok(clearedIntervals.includes(inertiaTimerId), 'onHide clears the inertia interval');

  // ===== 小纸条信封入口 =====
  // 破壳且有未读小纸条：dailyNote 就位并播抵达动效
  resetScenario();
  dailyNoteTodayResult = {
    date: '2026-11-01',
    title: '今日小纸条',
    content: '第一行\n第二行',
    game: { gameType: 'LISTEN_TO_YOU', gameTypeName: '听你说', icon: 'https://oss.example/icon.png', description: '听你说', earnStars: 5 }
  };
  const notePage = makePage();
  notePage.setData({ pet: { id: 'pet-1', hatchStatus: 'HATCHED', prototype: '玉兔' } });
  requestGetResult = [{ id: 'pet-1', hatchStatus: 'HATCHED', prototype: '玉兔' }];
  await notePage.loadPetFromServer();
  await new Promise((resolve) => setImmediate(resolve));
  assert.strictEqual(dailyNoteTodayCalls, 1, 'hatched pet triggers today query');
  assert.deepStrictEqual(notePage.data.dailyNote, dailyNoteTodayResult, 'today note is stored');
  assert.strictEqual(notePage.data.dailyNoteArriving, true, 'arrival animation plays on first note');

  // 打开成功：弹层快照、+N、清空 dailyNote、重拉星星余额
  const starCallsBeforeOpen = starBalanceCalls;
  await notePage.onDailyNoteTap();
  assert.strictEqual(dailyNoteOpenedCalls, 1, 'tap triggers opened call');
  assert.strictEqual(notePage.data.dailyNoteVisible, true, 'overlay shows on tap');
  assert.deepStrictEqual(notePage.data.dailyNoteSnapshot, dailyNoteTodayResult, 'snapshot keeps overlay content');
  assert.strictEqual(notePage.data.dailyNoteAwardedStars, 11, 'awarded stars come from opened response');
  assert.strictEqual(notePage.data.dailyNote, null, 'dailyNote cleared after successful open');
  assert.ok(starBalanceCalls > starCallsBeforeOpen, 'star balance refetches after open');

  // 关闭弹层：快照清空
  notePage.onDailyNoteClose();
  assert.strictEqual(notePage.data.dailyNoteVisible, false, 'overlay closes');
  assert.strictEqual(notePage.data.dailyNoteSnapshot, null, 'snapshot cleared on close');

  // 已打开/无内容：today 返回 null，入口回聊天 icon，不播动效
  resetScenario();
  dailyNoteTodayResult = null;
  const openedPage = makePage();
  requestGetResult = [{ id: 'pet-1', hatchStatus: 'HATCHED', prototype: '玉兔' }];
  await openedPage.loadPetFromServer();
  await new Promise((resolve) => setImmediate(resolve));
  assert.strictEqual(openedPage.data.dailyNote, null, 'null today falls back to chat icon');
  assert.strictEqual(openedPage.data.dailyNoteArriving, false, 'no arrival animation without note');

  // 查询失败：静默回退 null
  resetScenario();
  dailyNoteTodayError = new Error('network');
  const failPage = makePage();
  requestGetResult = [{ id: 'pet-1', hatchStatus: 'HATCHED', prototype: '玉兔' }];
  await failPage.loadPetFromServer();
  await new Promise((resolve) => setImmediate(resolve));
  assert.strictEqual(failPage.data.dailyNote, null, 'today query failure falls back silently');

  // 未破壳：不发起 today 查询
  resetScenario();
  const eggPage = makePage();
  requestGetResult = [{ id: 'pet-2', hatchStatus: 'EGG', prototype: '玉兔' }];
  await eggPage.loadPetFromServer();
  await new Promise((resolve) => setImmediate(resolve));
  assert.strictEqual(dailyNoteTodayCalls, 0, 'egg stage does not query today');

  // 打开失败：Toast 提示，dailyNote 保留（红点不销）
  resetScenario();
  dailyNoteTodayResult = { date: '2026-11-01', title: 't', content: 'c', game: null };
  dailyNoteOpenedError = new Error('opened failed');
  const openFailPage = makePage();
  requestGetResult = [{ id: 'pet-1', hatchStatus: 'HATCHED', prototype: '玉兔' }];
  await openFailPage.loadPetFromServer();
  await new Promise((resolve) => setImmediate(resolve));
  await openFailPage.onDailyNoteTap();
  assert.strictEqual(toastTitle, '打开失败，请重试', 'open failure toasts');
  assert.deepStrictEqual(openFailPage.data.dailyNote, dailyNoteTodayResult, 'dailyNote kept for retry');
  assert.strictEqual(openFailPage.data.dailyNoteAwardedStars, 0, 'no awarded stars on failure');

  // 重复打开返回 awarded=false：不展示 +N
  resetScenario();
  dailyNoteTodayResult = { date: '2026-11-01', title: 't', content: 'c', game: null };
  dailyNoteOpenedResult = { awarded: false, amount: 0 };
  const repeatPage = makePage();
  requestGetResult = [{ id: 'pet-1', hatchStatus: 'HATCHED', prototype: '玉兔' }];
  await repeatPage.loadPetFromServer();
  await new Promise((resolve) => setImmediate(resolve));
  await repeatPage.onDailyNoteTap();
  assert.strictEqual(repeatPage.data.dailyNoteAwardedStars, 0, 'not-awarded repeat shows no +N');

  // 一起画与活动入口共用当前宠物门槛；进入成功时关闭小纸条，拒绝时保留。
  storedPet = { id: 'hatched', hatchStatus: 'HATCHED', prototype: '玉兔' };
  repeatPage.setData({ dailyNoteVisible: true, dailyNoteSnapshot: { game: { gameType: 'DRAW_TOGETHER' } } });
  repeatPage.onDailyNoteGameTap();
  assert.strictEqual(navigatedTo, '/drawing/pages/draw/draw?source=letter');
  assert.strictEqual(repeatPage.data.dailyNoteVisible, false);
  storedPet = { id: 'egg', hatchStatus: 'EGG' };
  navigatedTo = null;
  repeatPage.setData({ dailyNoteVisible: true, dailyNoteSnapshot: { game: { gameType: 'DRAW_TOGETHER' } } });
  repeatPage.onDailyNoteGameTap();
  assert.strictEqual(navigatedTo, null);
  assert.strictEqual(repeatPage.data.dailyNoteVisible, true);

  // 外部游戏：优先按分类分流到 webview 页，查询参数与锚点经路由编码完整还原；
  // 纸条保持打开，可重复点击 H5 不产生扣费/计次（本分支不调用任何游戏接口）。
  // 同时按当前宠物原型追加形象参数（玉兔 → pet=rabbit），插在锚点之前。
  storedPet = { id: 'hatched', hatchStatus: 'HATCHED', prototype: '玉兔' };
  navigatedTo = null;
  toastTitle = null;
  const externalGame = {
    gameType: 'TRAVEL',
    gameCategory: 'EXTERNAL',
    jumpUrl: 'https://games.example.com/h5/maze?level=3&channel=note#stage-2'
  };
  const externalGameWithPet = 'https://games.example.com/h5/maze?level=3&channel=note&pet=rabbit#stage-2';
  repeatPage.setData({ dailyNoteVisible: true, dailyNoteSnapshot: { game: externalGame } });
  repeatPage.onDailyNoteGameTap();
  assert.strictEqual(navigatedTo,
    `/pages/webview/webview?url=${encodeURIComponent(externalGameWithPet)}`,
    'external game opens the shared webview page with the full encoded url and the current pet param');
  assert.strictEqual(repeatPage.data.dailyNoteVisible, true, 'daily note overlay stays open for replay');
  assert.strictEqual(toastTitle, null, 'no toast on successful external navigation');

  // 外部游戏链接缺失/空白：提示并停留在纸条弹层，不导航
  navigatedTo = null;
  toastTitle = null;
  repeatPage.setData({ dailyNoteVisible: true, dailyNoteSnapshot: { game: { gameType: 'TRAVEL', gameCategory: 'EXTERNAL', jumpUrl: '   ' } } });
  repeatPage.onDailyNoteGameTap();
  assert.strictEqual(navigatedTo, null, 'blank external link does not navigate');
  assert.strictEqual(toastTitle, '暂时打不开，请稍后再试', 'blank external link shows an understandable toast');
  assert.strictEqual(repeatPage.data.dailyNoteVisible, true, 'overlay stays so the user can close or retry');

  // 外部游戏链接带首尾空白：trim 后导航（服务端落库前已 trim，此处兜底防御）
  navigatedTo = null;
  toastTitle = null;
  repeatPage.setData({ dailyNoteVisible: true, dailyNoteSnapshot: { game: { gameType: 'TRAVEL', gameCategory: 'EXTERNAL', jumpUrl: `  ${externalGame.jumpUrl}  ` } } });
  repeatPage.onDailyNoteGameTap();
  assert.strictEqual(navigatedTo,
    `/pages/webview/webview?url=${encodeURIComponent(externalGameWithPet)}`,
    'url with surrounding whitespace navigates with the trimmed address');
  assert.strictEqual(toastTitle, null, 'no toast on successful trimmed navigation');

  // 旧响应缺少分类：按游戏类型分流，听你说进原生页，未知类型保留敬请期待
  navigatedTo = null;
  toastTitle = null;
  repeatPage.setData({ dailyNoteVisible: true, dailyNoteSnapshot: { game: { gameType: 'LISTEN_TO_YOU' } } });
  repeatPage.onDailyNoteGameTap();
  assert.strictEqual(navigatedTo, '/pages/listen/listen', 'legacy response without category keeps gameType routing');
  assert.strictEqual(repeatPage.data.dailyNoteVisible, false, 'listen entry closes the overlay as before');
  navigatedTo = null;
  toastTitle = null;
  repeatPage.setData({ dailyNoteVisible: true, dailyNoteSnapshot: { game: { gameType: 'MEET_YOU' } } });
  repeatPage.onDailyNoteGameTap();
  assert.strictEqual(navigatedTo, null, 'unimplemented internal game does not navigate');
  assert.strictEqual(toastTitle, '敬请期待', 'unimplemented internal game keeps the coming-soon prompt');

  // 草地寻蛋：小纸条入口总是以纯玩模式打开（不调孵化奖励、不结算星星），先关闭弹层再跳转
  navigatedTo = null;
  toastTitle = null;
  repeatPage.setData({ dailyNoteVisible: true, dailyNoteSnapshot: { game: { gameType: 'GRASS_FIND_EGG', gameTypeName: '草地寻蛋' } } });
  repeatPage.onDailyNoteGameTap();
  assert.strictEqual(navigatedTo, '/pages/lesson/lesson?scene=play',
    'grass find egg from daily note opens the game page in play-only mode');
  assert.strictEqual(repeatPage.data.dailyNoteVisible, false, 'grass find egg closes the note overlay before navigating');
  assert.strictEqual(toastTitle, null, 'grass find egg navigates without a toast');

  // 初次相伴：命名优先、真实组件目标、三步完成与账号隔离。
  resetScenario();
  cachedSession = { userId: 'guide-a', token: 'must-not-store', openid: 'must-not-store' };
  requirePetStage('waiting', { name: '' });
  let guide = makePage();
  guide.selectComponent = (selector) => {
    assert.strictEqual(selector, '#home-incubation-scene');
    return { id: 'scene-scope' };
  };
  guide.setData({ authChecked: true, pets: [storedPet] });
  guide.renderPet(storedPet);
  await flushPageTasks();
  assert.strictEqual(guide.data.homeGuideVisible, false, 'naming must take priority');
  guide.onCloseNameSheet();
  await flushPageTasks();
  assert.strictEqual(guide.data.homeGuideVisible, true);
  assert.ok(guideSelectors.includes('.egg'), 'measure egg inside the scene component');
  assert.strictEqual(guide.data.homeGuideArrow, 'up');
  assert.ok(guide.data.homeGuideArrowStyle.includes('249px'), 'arrow uses the measured target center');
  guide.onHomeGuideNext();
  await flushPageTasks();
  assert.strictEqual(guide.data.homeGuideStep, 1);
  assert.ok(guideSelectors.includes('.companion-primary-dock'));
  assert.strictEqual(guide.data.homeGuideArrow, 'down');
  guide.onHomeGuideNext();
  await flushPageTasks();
  assert.strictEqual(guide.data.homeGuideStep, 2);
  assert.strictEqual(guide.data.homeGuideArrow, '', 'centered final step has no arrow');
  guide.onHomeGuideNext();
  assert.deepStrictEqual(guideStorage, { 'home-adoption-guide-v1:guide-a': true });
  assert.strictEqual(guide.data.homeGuideVisible, false);
  guide.syncHomeGuide();
  await flushPageTasks();
  assert.strictEqual(guide.data.homeGuideVisible, false);
  const reopenedGuide = makePage();
  reopenedGuide.selectComponent = () => ({});
  reopenedGuide.setData({ authChecked: true, petRestoreLoading: false, pet: storedPet, stage: 'waiting' });
  reopenedGuide.syncHomeGuide();
  await flushPageTasks();
  assert.strictEqual(reopenedGuide.data.homeGuideVisible, false, 'completion survives a fresh page instance');
  cachedSession = { userId: 'guide-b' };
  guide.syncHomeGuide();
  await flushPageTasks();
  assert.strictEqual(guide.data.homeGuideStep, 0);
  assert.strictEqual(guide.data.homeGuideVisible, true, 'another account gets its own guide');
  guide.onHomeGuideFinish();
  assert.strictEqual(guideStorage['home-adoption-guide-v1:guide-b'], true, 'skip persists completion');

  resetScenario();
  cachedSession = { userId: 'guide-life' };
  requirePetStage('soon');
  guide = makePage();
  guide.selectComponent = () => ({});
  guide.setData({ authChecked: true, pets: [storedPet] });
  guide.renderPet(storedPet);
  await flushPageTasks();
  guide.onHomeGuideNext();
  await flushPageTasks();
  guide.onHide();
  assert.strictEqual(guide.data.homeGuideVisible, false);
  assert.deepStrictEqual(guideStorage, {}, 'hiding must not mark guide complete');
  guide._iconPageInactive = false;
  guide.syncHomeGuide();
  await flushPageTasks();
  assert.strictEqual(guide.data.homeGuideStep, 1, 'resume unfinished step on same pet');
  assert.strictEqual(guide.data.homeGuideVisible, true);
  for (const flag of ['showPhoneAuthorization', 'showNameSheet', 'doodleEditorVisible', 'dailyWindowVisible', 'storyWindowVisible', 'dailyNoteVisible', 'hatching']) {
    guide.setData({ [flag]: true });
    guide.syncHomeGuide();
    assert.strictEqual(guide.data.homeGuideVisible, false, flag + ' blocks the guide');
    guide.setData({ [flag]: false });
    guide.syncHomeGuide();
    await flushPageTasks();
    assert.strictEqual(guide.data.homeGuideVisible, true, flag + ' closing resumes the guide');
  }
  guide.setData({ stage: 'ready' });
  guide.syncHomeGuide();
  assert.strictEqual(guide.data.homeGuideVisible, false, 'ready must never be covered');
  guide.setData({ stage: 'hatched', pet: { ...storedPet, hatchStatus: 'HATCHED' } });
  guide.syncHomeGuide();
  assert.strictEqual(guide.data.homeGuideVisible, false);
  guide.setData({ stage: 'waiting', pet: { ...storedPet, id: 'other-egg' } });
  guide.syncHomeGuide();
  await flushPageTasks();
  assert.strictEqual(guide.data.homeGuideStep, 0, 'switching pet remeasures from the first target');
  assert.strictEqual(guide.data.homeGuideVisible, true);
  cachedSession = null;
  guide.onHomeGuideFinish();
  assert.deepStrictEqual(guideStorage, {}, 'stale account cannot persist completion');
  assert.strictEqual(guide.data.homeGuideVisible, false);

  resetScenario();
  cachedSession = { userId: 'old-account' };
  requirePetStage('waiting');
  guide = makePage();
  guide.selectComponent = () => ({});
  guide.setData({ authChecked: true, petRestoreLoading: false, pet: storedPet, stage: 'waiting' });
  guideDefer = true;
  guide.syncHomeGuide();
  await flushPageTasks();
  cachedSession = { userId: 'new-account' };
  guideDeferred.splice(0).forEach((callback) => callback());
  assert.strictEqual(guide.data.homeGuideVisible, false, 'old account geometry must not reveal guide');
  guide.syncHomeGuide();
  await flushPageTasks();
  guide.onHide();
  guideDeferred.splice(0).forEach((callback) => callback());
  assert.strictEqual(guide.data.homeGuideVisible, false, 'late measurements cannot reopen hidden page');

  resetScenario();
  cachedSession = { userId: 'small-screen' };
  requirePetStage('waiting');
  guide = makePage();
  guide.selectComponent = () => ({});
  guide.setData({ authChecked: true, petRestoreLoading: false, pet: storedPet, stage: 'waiting' });
  const getWindowInfo = wx.getWindowInfo;
  wx.getWindowInfo = () => ({ windowWidth: 320, windowHeight: 480, statusBarHeight: 24, safeArea: { top: 24, bottom: 460 } });
  selectorRect = { left: 56, top: 220, width: 208, height: 208 };
  guide.syncHomeGuide();
  await flushPageTasks();
  assert.strictEqual(guide.data.homeGuideArrow, 'down', 'small screen places bubble above egg');
  assert.ok(guide.data.homeGuideStyle.includes('top:36px'), 'bubble stays below status safe area');
  assert.ok(guide.data.homeGuideStyle.includes('width:288px'), 'bubble fits narrow screen');
  guide.onResize();
  await flushPageTasks();
  assert.strictEqual(guide.data.homeGuideVisible, true, 'resize remeasures visible guide');
  guide.pauseHomeGuide();
  selectorRect = null;
  guide.syncHomeGuide();
  await flushPageTasks();
  assert.strictEqual(guide.data.homeGuideVisible, false, 'missing egg never falls back to a fake target');
  wx.getWindowInfo = getWindowInfo;
  const guideMask = homeTemplate.match(/<view[^>]*class="home-guide-mask"[^>]*>/)[0];
  assert.ok(guideMask.includes('catchtouchmove="noop"'), 'transparent mask intercepts switching gestures');
  assert.ok(!/catchtouch(?:start|end|cancel)=/.test(guideMask), 'mask must not cancel child button taps');
  assert.ok(homeTemplate.includes("homeGuideStep === 2 ? '知道了' : '下一步'"));

  console.log('home.test.js: ALL PASS');
}

run().finally(() => {
  Module._load = originalLoad;
  global.Page = originalPage;
  global.getApp = originalGetApp;
  global.wx = originalWx;
  global.setTimeout = originalSetTimeout;
  global.clearTimeout = originalClearTimeout;
  global.setInterval = originalSetInterval;
  global.clearInterval = originalClearInterval;
  delete require.cache[pagePath];
}).catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
