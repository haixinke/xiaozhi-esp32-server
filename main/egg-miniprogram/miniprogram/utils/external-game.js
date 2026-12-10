/*
 * 外部游戏打开辅助：小纸条与百宝箱两个入口共用的 EXTERNAL 分流逻辑。
 * 目标地址仅来自服务端运营配置（后端已校验 HTTPS），小程序凭证不随链接传递；
 * 地址经 encodeURIComponent 编码后由 webview 页完整还原，查询参数与锚点原样保留。
 * 打开链接时追加当前宠物的形象参数（?pet=rabbit / ?pet=fish），供 H5 侧按宠物渲染形象；
 * 该参数为可选展示信息，取不到当前宠物原型时不追加，不影响游戏本身可玩。
 * 页面自身的弹层/状态处理（如小纸条保持弹层打开）留在各页面，不进入本模块。
 */

const petStore = require('./pet-store');

const OPEN_FAIL_TOAST = '暂时打不开，请稍后再试';

// 宠物原型 → 外部游戏约定的形象参数值。中文为小程序内的原型取值，
// 英文别名兜底（与 utils/pet-icons.js 的宽容度一致），避免个别链路返回 code 时静默丢参数。
const PET_PARAM_BY_PROTOTYPE = {
  玉兔: 'rabbit',
  RABBIT: 'rabbit',
  锦鲤: 'fish',
  KOI: 'fish'
};

/**
 * 取当前宠物的外部游戏形象参数值。
 * @returns {string} rabbit / fish；无宠物或原型未知时为空串
 */
function currentPetParam() {
  const snapshot = petStore.getPetSnapshot();
  const prototype = snapshot && snapshot.pet && snapshot.pet.prototype;
  return (typeof prototype === 'string' && PET_PARAM_BY_PROTOTYPE[prototype]) || '';
}

/**
 * 把 pet 参数并入目标地址：无查询串时用 ?，已有查询串时用 &；参数插在锚点之前。
 * 已存在的 pet 键（含无值形式 ?pet）视为运营配置的旧值，替换为当前宠物，避免形象与首页不一致。
 * @param {string} url 已 trim 的目标地址
 * @param {string} value pet 参数值
 * @returns {string} 拼接后的地址；value 为空时原样返回
 */
function withPetParam(url, value) {
  if (!value) return url;
  const hashIndex = url.indexOf('#');
  const hash = hashIndex >= 0 ? url.slice(hashIndex) : '';
  const beforeHash = hashIndex >= 0 ? url.slice(0, hashIndex) : url;
  const queryIndex = beforeHash.indexOf('?');
  const base = queryIndex >= 0 ? beforeHash.slice(0, queryIndex) : beforeHash;
  const query = queryIndex >= 0 ? beforeHash.slice(queryIndex + 1) : '';
  // 只按严格的 pet 键名识别（somepet= 不算命中），空段（如 &&）顺手丢弃
  const params = query ? query.split('&').filter((param) => param && param !== 'pet' && !param.startsWith('pet=')) : [];
  params.push(`pet=${value}`);
  return `${base}?${params.join('&')}${hash}`;
}

/**
 * 在小程序 webview 页打开外部游戏。
 * @param {Object} game 游戏配置（需含 jumpUrl）
 * @returns {boolean} 是否已发起导航；链接缺失或纯空白时提示并返回 false
 */
function openExternalGame(game) {
  // 纯空白与缺失同义：配置脏数据不应导航到空白页
  const jumpUrl = game && typeof game.jumpUrl === 'string' ? game.jumpUrl.trim() : '';
  if (!jumpUrl) {
    wx.showToast({ title: OPEN_FAIL_TOAST, icon: 'none' });
    return false;
  }
  const targetUrl = withPetParam(jumpUrl, currentPetParam());
  wx.navigateTo({
    url: `/pages/webview/webview?url=${encodeURIComponent(targetUrl)}`,
    fail: () => wx.showToast({ title: OPEN_FAIL_TOAST, icon: 'none' })
  });
  return true;
}

module.exports = { openExternalGame, OPEN_FAIL_TOAST };
