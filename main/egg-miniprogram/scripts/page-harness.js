// 页面生命周期测试替身：模拟 Page 注册、getApp 与 wx API 的最小集合，
// 使页面测试只声明被测页面用到的 wx API，不重复书写全局安装/恢复样板。
// 只模拟最小 API 面，不声称复刻微信运行时。
//
// 用法：
//   const harness = createPageHarness({
//     wx: {
//       navigateTo({ url }) { harness.calls.push({ type: 'navigateTo', url }); },
//       getWindowInfo() { return { windowWidth: 375, statusBarHeight: 44 }; },
//     },
//     globalData: { authReady: null },
//   });
//   const page = harness.loadPage(require.resolve('./island'));
//   page.onLoad();
//   ...
//   harness.restore();   // 放 finally 里
//
// 约定：
// - wx 选项只列被测页面实际调用的 API；harness 内置 navigateTo/redirectTo/
//   switchTab/navigateBack 的最小记录实现，其余 API 由调用方提供。
// - setData 同步合并 data（与微信「data 立即可读」的语义一致），支持 callback。
// - fakeTimers: true 时接管 setTimeout/clearTimeout 为可控队列，用 harness.flushTimers() 推进。
// - stubTimers: true 时把 setTimeout 替换为同步执行并返回固定 id（clearTimeout 空操作），
//   用于页面内部用真实 setTimeout 排程、测试结束后定时器会在 wx 已恢复后触发的场景。
// - restore() 恢复 Page/getApp/wx/setTimeout/clearTimeout 的原值。

function createPageHarness(options = {}) {
  const { wx: wxOverrides = {}, globalData = {}, fakeTimers = false, stubTimers = false } = options;

  const previous = {
    Page: global.Page,
    getApp: global.getApp,
    wx: global.wx,
    setTimeout: global.setTimeout,
    clearTimeout: global.clearTimeout,
  };

  let pageConfig = null;

  const app = { globalData: { ...globalData } };
  global.getApp = () => app;
  global.Page = (config) => { pageConfig = config; };

  // 内置导航 API：记录到 calls，可被 wxOverrides 同名键覆盖
  const calls = [];
  const builtinWx = {
    navigateTo({ url } = {}) { calls.push({ type: 'navigateTo', url }); },
    redirectTo({ url } = {}) { calls.push({ type: 'redirectTo', url }); },
    switchTab({ url } = {}) { calls.push({ type: 'switchTab', url }); },
    navigateBack() { calls.push({ type: 'navigateBack' }); },
  };
  global.wx = { ...builtinWx, ...wxOverrides };

  // 可控定时器队列：island 的 eggTick / 跳转过渡依赖它
  let timerId = 1;
  let pendingTimers = [];
  if (fakeTimers) {
    global.setTimeout = (callback, delay) => {
      const id = timerId++;
      pendingTimers.push({ callback, delay, id });
      return id;
    };
    global.clearTimeout = (id) => {
      pendingTimers = pendingTimers.filter((item) => item.id !== id);
    };
  }

  // 同步定时器桩：certificate 内部用真实 setTimeout 排程（如成功后 1200ms 自动回家），
  // 测试结束后真实定时器会在 wx 已恢复后触发。stubTimers 让回调在 harness 存活期内
  // 同步跑完，避免悬挂回调引用已卸载的全局。
  if (stubTimers && !fakeTimers) {
    global.setTimeout = (callback) => { callback(); return 0; };
    global.clearTimeout = () => {};
  }

  function flushTimers() {
    const pending = pendingTimers;
    pendingTimers = [];
    pending.forEach((item) => item.callback());
  }

  // 加载页面模块并返回实例。resolved 为 require.resolve 后的绝对路径；
  // 每次 loadPage 前清 require 缓存并重新捕获 Page 注册，便于同文件多实例。
  function loadPage(resolved) {
    delete require.cache[resolved];
    pageConfig = null;
    require(resolved);
    if (!pageConfig) {
      throw new Error(`模块未注册 Page: ${resolved}`);
    }
    return makePage();
  }

  function makePage() {
    if (!pageConfig) {
      throw new Error('请先 loadPage');
    }
    const page = Object.create(pageConfig);
    page.data = JSON.parse(JSON.stringify(pageConfig.data || {}));
    page.setData = function setData(patch, callback) {
      for (const [key, value] of Object.entries(patch || {})) {
        this.data[key] = value;
      }
      if (typeof callback === 'function') callback();
    };
    return page;
  }

  function restore() {
    for (const [key, value] of Object.entries(previous)) {
      if (value === undefined) {
        delete global[key];
      } else {
        global[key] = value;
      }
    }
  }

  return {
    app,
    calls,
    loadPage,
    makePage,
    flushTimers,
    restore,
    get pageConfig() { return pageConfig; },
    wx: global.wx,
  };
}

module.exports = { createPageHarness };
