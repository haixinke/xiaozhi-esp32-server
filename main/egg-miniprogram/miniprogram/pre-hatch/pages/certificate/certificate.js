// 快乐仙岛 · 认领书
// 流程终点：长按印章两秒视为"契约生效"，此时才真正 POST /pet/adopt 建蛋。
// 创建成功才进入完成态（可存图/分享/回家）；失败不盖章，停留本页可重试。
const petApi = require('../../../utils/pet-api');
const petStore = require('../../../utils/pet-store');
const content = require('../../config/onboarding');

// 把 PetVO.createDate（后端 Date，可能是毫秒数或字符串）格式化为"2026年12月3日"
function formatDate(value) {
  if (!value) return '';
  const normalized = typeof value === 'string' ? value.trim().replace(' ', 'T') : value;
  const date = new Date(normalized);
  if (!Number.isFinite(date.getTime())) return '';
  return `${date.getFullYear()}年${date.getMonth() + 1}月${date.getDate()}日`;
}

function today() {
  const date = new Date();
  return `${date.getFullYear()}年${date.getMonth() + 1}月${date.getDate()}日`;
}

Page({
  data: {
    topInset: 44,
    date: '',
    sealPressing: false,
    completed: false,
    saving: false,
    systemNoticeText: '',
    systemNoticeVisible: false
  },

  onLoad() {
    this.pageActive = true;
    const window = wx.getWindowInfo ? wx.getWindowInfo() : { statusBarHeight: 20 };
    this.setData({ topInset: window.statusBarHeight || 20, date: today() });
  },

  showSystemNotice(text) {
    this.setData({ systemNoticeText: text || '操作失败，请重试', systemNoticeVisible: true });
    if (this.noticeTimer) clearTimeout(this.noticeTimer);
    this.noticeTimer = setTimeout(() => {
      if (this.pageActive) this.setData({ systemNoticeVisible: false });
    }, 2400);
  },

  point(event) {
    const touch = (event.touches && event.touches[0]) || (event.changedTouches && event.changedTouches[0]);
    return touch ? { x: touch.x == null ? touch.clientX : touch.x, y: touch.y == null ? touch.clientY : touch.y, id: touch.identifier } : null;
  },

  onSealStart(event) {
    if (event.touches.length !== 1) { this.onSealCancel(); return; }
    if (this.data.completed || this.data.sealPressing) return;
    const sealTouch = this.point(event);
    this.sealTouch = sealTouch;
    this.sealRect = null;
    this.setData({ sealPressing: true });
    wx.createSelectorQuery().in(this).select('#sealZone').boundingClientRect(rect => {
      if (this.sealTouch === sealTouch) this.sealRect = rect;
    }).exec();
    // 长按满 durations.seal（2s）才提交；中途移出印章区域会被 onSealMove 取消
    this.sealTimer = setTimeout(() => {
      if (!this.pageActive) return;
      this.sealTouch = null;
      this.adopt();
    }, content.durations.seal);
  },

  onSealMove(event) {
    if (event.touches.length !== 1) { this.onSealCancel(); return; }
    const point = this.point(event);
    const rect = this.sealRect;
    if (this.sealTouch && (point.id !== this.sealTouch.id || (!rect && Math.hypot(point.x - this.sealTouch.x, point.y - this.sealTouch.y) > 12))) this.onSealCancel();
    if (rect && (point.x < rect.left || point.x > rect.right || point.y < rect.top || point.y > rect.bottom)) this.onSealCancel();
  },

  onSealCancel() {
    if (this.sealTimer) clearTimeout(this.sealTimer);
    this.sealTimer = null;
    this.sealTouch = null;
    this.sealRect = null;
    this.setData({ sealPressing: false });
  },

  // 盖章即创建蛋：成功才进入完成态，并以服务端 createDate 校正证书日期
  async adopt() {
    try {
      const petVO = await petApi.adoptFree();
      petStore.savePetFromVO(petVO);
      this.setData({
        sealPressing: false,
        completed: true,
        date: formatDate(petVO && petVO.createDate) || this.data.date
      });
      this.exportCertificate().catch(() => {});
    } catch (error) {
      // 失败不冒充成功：回到未盖章状态，允许重试；10206 说明已有蛋，直接引导回家
      const code = error && error.code;
      this.setData({ sealPressing: false });
      if (code === 10206) {
        this.showSystemNotice('你已经领养过蛋宝宝了');
        setTimeout(() => { if (this.pageActive) this.onGoHome(); }, 1200);
      } else {
        this.showSystemNotice((error && error.userMessage) || '认领失败，请重试');
      }
    }
  },

  // 离屏 canvas 手工绘制证书 PNG，用于保存到相册与分享封面
  exportCertificate() {
    if (this.certificatePath) return Promise.resolve(this.certificatePath);
    if (this.exportPromise) return this.exportPromise;
    this.exportPromise = new Promise((resolve, reject) => {
      wx.createSelectorQuery().in(this).select('#certificateCanvas').fields({ node: true }).exec(result => {
        if (!result[0] || !result[0].node) { reject(new Error('canvas unavailable')); return; }
        const canvas = result[0].node;
        canvas.width = 750;
        canvas.height = 1040;
        const ctx = canvas.getContext('2d');
        const gradient = ctx.createLinearGradient(0, 0, 750, 1040);
        gradient.addColorStop(0, '#fff4d9');
        gradient.addColorStop(1, '#f5e4c0');
        ctx.fillStyle = gradient;
        ctx.fillRect(0, 0, 750, 1040);
        ctx.strokeStyle = '#dfc69a';
        ctx.lineWidth = 2;
        ctx.strokeRect(24, 24, 702, 992);
        ctx.strokeRect(40, 40, 670, 960);
        ctx.fillStyle = '#654c35';
        ctx.textAlign = 'center';
        ctx.font = '600 44px sans-serif';
        ctx.fillText('蛋宝宝认领书', 375, 175);
        // 认领时尚无昵称，证书只保留认领日期与种类两行（Q34）
        const rows = [['认领日期', this.data.date], ['宠物种类', '蛋宝宝']];
        rows.forEach((row, index) => {
          const y = 320 + index * 100;
          ctx.font = '28px sans-serif';
          ctx.textAlign = 'left';
          ctx.fillStyle = '#846b50';
          ctx.fillText(row[0], 90, y);
          ctx.textAlign = 'right';
          ctx.font = '600 28px sans-serif';
          ctx.fillStyle = '#654c35';
          ctx.fillText(row[1], 660, y);
          ctx.strokeStyle = '#b49378';
          ctx.beginPath();
          ctx.moveTo(265, y + 16);
          ctx.lineTo(660, y + 16);
          ctx.stroke();
        });
        // 红色火漆印章 + 手绘爪印
        ctx.fillStyle = '#8d292f';
        ctx.beginPath();
        ctx.arc(375, 650, 88, 0, Math.PI * 2);
        ctx.fill();
        ctx.strokeStyle = '#621a24';
        ctx.lineWidth = 3;
        ctx.beginPath();
        ctx.arc(375, 650, 70, 0, Math.PI * 2);
        ctx.stroke();
        ctx.fillStyle = '#c77969';
        [[375, 667, 29], [339, 626, 13], [369, 610, 14], [400, 614, 14], [422, 639, 12]].forEach(paw => {
          ctx.beginPath();
          ctx.arc(paw[0], paw[1], paw[2], 0, Math.PI * 2);
          ctx.fill();
        });
        ctx.fillStyle = '#846b50';
        ctx.font = '23px sans-serif';
        ctx.textAlign = 'center';
        ctx.fillText('此认领书是你与蛋宝宝的第一份契约', 375, 865);
        ctx.fillText('我们都会记得这个时刻', 375, 905);
        wx.canvasToTempFilePath({
          canvas,
          fileType: 'png',
          success: result => { this.certificatePath = result.tempFilePath; resolve(result.tempFilePath); },
          fail: reject
        }, this);
      });
    }).finally(() => { this.exportPromise = null; });
    return this.exportPromise;
  },

  // 保存到相册前按需唤起微信隐私授权（只有存图会触碰隐私接口，Q19）
  ensurePrivacy() {
    return new Promise(resolve => {
      if (!wx.getPrivacySetting || !wx.requirePrivacyAuthorize) { resolve(true); return; }
      wx.getPrivacySetting({
        success: (res) => {
          if (!res.needAuthorization) { resolve(true); return; }
          wx.requirePrivacyAuthorize({ success: () => resolve(true), fail: () => resolve(false) });
        },
        fail: () => resolve(true)
      });
    });
  },

  async onSaveImage() {
    if (!this.data.completed || this.data.saving) return;
    const granted = await this.ensurePrivacy();
    if (!granted) { this.showSystemNotice('需要授权后才能保存图片'); return; }
    this.setData({ saving: true });
    try {
      const filePath = await this.exportCertificate();
      await new Promise((resolve, reject) => wx.saveImageToPhotosAlbum({ filePath, success: resolve, fail: reject }));
      wx.showToast({ title: '已保存到相册', icon: 'none' });
    } catch (error) {
      const denied = error && error.errMsg && error.errMsg.includes('auth');
      this.showSystemNotice(denied ? '请在设置中允许保存到相册' : '图片保存失败，请重试');
    } finally {
      if (this.pageActive) this.setData({ saving: false });
    }
  },

  onShareAppMessage() {
    // 分享给好友：走欢迎页，好友点开后能正常从「进入快乐仙岛」开始自己的认领
    const share = {
      title: '蛋宝宝，一段只属于你的陪伴',
      path: '/pages/welcome/welcome'
    };
    // 有导出图时用作分享封面；未导出则用微信默认截图，避免传空字符串
    if (this.certificatePath) share.imageUrl = this.certificatePath;
    return share;
  },

  onGoHome() {
    wx.switchTab({ url: '/pages/home/home' });
  },

  // 未完成时离开仪式直接回首页：避免 navigateBack 退到欢迎页后又被"进入快乐仙岛"带回本流程
  onBack() {
    if (this.data.completed) return;
    wx.switchTab({ url: '/pages/home/home' });
  },

  // 回到前台时恢复活跃标记，否则后台切回后盖章定时器会被 pageActive 判定拦截
  onShow() {
    this.pageActive = true;
  },

  onHide() {
    this.pageActive = false;
    this.onSealCancel();
    if (this.noticeTimer) clearTimeout(this.noticeTimer);
  },

  onUnload() {
    this.pageActive = false;
    this.onSealCancel();
    if (this.noticeTimer) clearTimeout(this.noticeTimer);
    this.certificateCanvas = null;
  }
});