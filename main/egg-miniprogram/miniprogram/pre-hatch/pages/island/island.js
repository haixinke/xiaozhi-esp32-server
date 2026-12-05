// 快乐仙岛 · 擦云选蛋
// 交互分三层：手指涂抹擦开云层（canvas destination-out）→ 轻点露出的蛋听一句回应 →
// 长按蛋直到进度满才算选中，随后进入认领书。选中结果不落库、不持久化（Q2/Q3 纯仪式）。
const content = require('../../config/onboarding');
const TAP_DURATION_MS = 240;

Page({
  data: {
    assets: content.assets,
    eggs: content.eggs,
    stars: content.stars,
    holdingEgg: -1,
    respondingEgg: -1,
    holdProgress: 0,
    shakeStage: 1,
    phrase: '',
    soundOn: true,
    lightStyle: '',
    artStyle: '',
    cueOpacity: 1,
    leaving: false,
    topInset: 44,
    systemNoticeText: '',
    systemNoticeVisible: false
  },

  onLoad() {
    this.pageActive = true;
    this.timers = new Set();
    const window = wx.getWindowInfo ? wx.getWindowInfo() : { windowWidth: 375, windowHeight: 812, pixelRatio: 1, statusBarHeight: 20 };
    this.window = window;
    // 画板按 1152×2048 原比例等比缩放并居中，蛋的坐标全部以该画板为基准
    const scale = Math.max(window.windowWidth / 1152, window.windowHeight / 2048);
    this.art = { width: 1152 * scale, height: 2048 * scale };
    this.art.left = (window.windowWidth - this.art.width) / 2;
    this.art.top = (window.windowHeight - this.art.height) / 2;
    this.setData({
      topInset: window.statusBarHeight || 20,
      artStyle: `width:${this.art.width}px;height:${this.art.height}px;left:${this.art.left}px;top:${this.art.top}px;`
    });
  },

  onReady() {
    this.ready = true;
    this.initCloudCanvas();
  },

  onShow() {
    this.pageActive = true;
    // 从后台切回时 canvas 可能已被回收，按需重建
    if (this.ready && !this.cloudContext) this.initCloudCanvas();
  },

  // 统一延时器管理，onHide/onUnload 时全部清理，避免页面离开后仍 setData
  later(callback, delay) {
    const timer = setTimeout(() => {
      this.timers.delete(timer);
      if (this.pageActive !== false) callback();
    }, delay);
    this.timers.add(timer);
    return timer;
  },

  clearTimer(timer) {
    if (timer != null) {
      clearTimeout(timer);
      this.timers.delete(timer);
    }
  },

  showSystemNotice(text) {
    this.setData({ systemNoticeText: text || '加载失败，请重试', systemNoticeVisible: true });
    this.clearTimer(this.noticeTimer);
    this.noticeTimer = this.later(() => this.setData({ systemNoticeVisible: false }), 2400);
  },

  // 把云图绘制到 canvas 上；擦除正是把这张图按笔画挖空
  initCloudCanvas() {
    if (!wx.createSelectorQuery) return;
    wx.createSelectorQuery().in(this).select('#cloudCanvas').fields({ node: true, size: true }).exec(result => {
      if (!this.pageActive || !result[0] || !result[0].node) return;
      const canvas = result[0].node;
      const dpr = this.window.pixelRatio || 1;
      canvas.width = this.window.windowWidth * dpr;
      canvas.height = this.window.windowHeight * dpr;
      this.cloudCanvas = canvas;
      this.cloudContext = canvas.getContext('2d');
      this.cloudContext.scale(dpr, dpr);
      const image = canvas.createImage();
      image.onload = () => {
        if (this.pageActive && this.cloudCanvas === canvas) {
          this.cloudContext.drawImage(image, this.art.left, this.art.top, this.art.width, this.art.height);
        }
      };
      image.onerror = error => {
        console.warn('[快乐仙岛] 云图加载失败', content.assets.clouds, error);
        if (this.pageActive) this.showSystemNotice('云朵加载失败，请重试');
        this.cloudContext = null;
      };
      image.src = content.assets.clouds;
    });
  },

  point(event) {
    const touch = (event.touches && event.touches[0]) || (event.changedTouches && event.changedTouches[0]);
    return touch ? { x: touch.x == null ? touch.clientX : touch.x, y: touch.y == null ? touch.clientY : touch.y, id: touch.identifier } : null;
  },

  // 命中判定：触点是否落在某只蛋的椭圆区域内（椭圆半径按画板比例换算）
  eggAt(point) {
    if (!point || !this.art) return -1;
    return content.eggs.findIndex(egg => {
      const dx = (point.x - this.art.left - egg.x * this.art.width) / (this.art.width * .0875);
      const dy = (point.y - this.art.top - (egg.y + .003) * this.art.height) / (this.art.height * .057);
      return dx * dx + dy * dy <= 1;
    });
  },

  // 读取该点云层的 alpha：被擦开（alpha 低）才允许与蛋交互，避免隔着云点蛋
  cloudIsClear(point) {
    if (!this.cloudContext) return false;
    const dpr = this.window.pixelRatio || 1;
    try {
      return this.cloudContext.getImageData(Math.floor(point.x * dpr), Math.floor(point.y * dpr), 1, 1).data[3] < 72;
    } catch (_) {
      return false;
    }
  },

  // 以径向渐变画圆擦除，边缘柔化，模拟手指拨开云层
  eraseAt(point) {
    const context = this.cloudContext;
    if (!context) return;
    context.save();
    context.globalCompositeOperation = 'destination-out';
    const gradient = context.createRadialGradient(point.x, point.y, 5, point.x, point.y, 40);
    gradient.addColorStop(0, 'rgba(0,0,0,1)');
    gradient.addColorStop(.62, 'rgba(0,0,0,.9)');
    gradient.addColorStop(1, 'rgba(0,0,0,0)');
    context.fillStyle = gradient;
    context.beginPath();
    context.arc(point.x, point.y, 40, 0, Math.PI * 2);
    context.fill();
    context.restore();
  },

  onSceneTouchStart(event) {
    if (event.touches.length !== 1) { this.onSceneTouchCancel(); return; }
    if (this.eggComplete) return;
    if (!this.cloudContext) { this.initCloudCanvas(); return; }
    const point = this.point(event);
    const index = this.eggAt(point);
    if (index >= 0 && this.cloudIsClear(point)) this.beginEggHold(index, event);
    else {
      this.stroke = point;
      this.eraseAt(point);
    }
  },

  onSceneTouchMove(event) {
    if (event.touches.length !== 1) { this.onSceneTouchCancel(); return; }
    const point = this.point(event);
    // 长按中手指滑出该蛋即取消，避免误选
    if (this.hold && (point.id !== this.hold.id || this.eggAt(point) !== this.hold.index)) this.cancelEggHold();
    if (this.stroke && point.id === this.stroke.id) {
      // 相邻触点间按 6px 插值擦除，保证快速滑动也连贯
      const dx = point.x - this.stroke.x;
      const dy = point.y - this.stroke.y;
      const distance = Math.hypot(dx, dy);
      const steps = Math.max(1, Math.ceil(distance / 6));
      for (let i = 1; i <= steps; i++) {
        this.eraseAt({ x: this.stroke.x + dx * i / steps, y: this.stroke.y + dy * i / steps });
      }
      this.erasedDistance = (this.erasedDistance || 0) + distance;
      if (this.erasedDistance > 90 && this.data.cueOpacity !== .9) this.setData({ cueOpacity: .9 });
      this.stroke = point;
    }
  },

  beginEggHold(index, event) {
    if (this.hold || this.eggComplete || event.touches.length !== 1) return;
    this.clearTimer(this.responseTimer);
    this.hold = { index, id: this.point(event).id, start: Date.now() };
    this.setData({ holdingEgg: index, respondingEgg: -1, holdProgress: 0, phrase: '' });
    this.eggTick();
  },

  // 长按进度循环：按进度推进抖动阶段与光晕，进度满则选中该蛋
  eggTick() {
    if (!this.hold) return;
    const elapsed = Date.now() - this.hold.start;
    const progress = Math.min(1, elapsed / content.durations.egg);
    const egg = content.eggs[this.hold.index];
    const glow = Math.max(0, Math.min(1, (progress - .72) / .28));
    const scale = .1 + glow * glow * Math.hypot(this.window.windowWidth, this.window.windowHeight) / 12;
    this.setData({
      holdProgress: progress,
      shakeStage: progress < .28 ? 1 : progress < .58 ? 2 : progress < .82 ? 3 : 4,
      lightStyle: `left:${this.art.left + egg.x * this.art.width}px;top:${this.art.top + egg.y * this.art.height}px;opacity:${glow};transform:translate(-50%,-50%) scale(${scale});background:radial-gradient(circle,#FAFAF8 0 24%,${egg.light} 45%,${egg.glow} 64%,transparent 79%);`
    });
    if (progress === 1) {
      if (this.hold.audioStarted) this.audio.stop();
      this.hold = null;
      this.eggComplete = true;
      this.later(() => {
        this.eggComplete = false;
        this.setData({ leaving: true });
        // 用 redirectTo 而不是 navigateTo：选完即离开本页，避免返回后重复选蛋重复建蛋
        this.later(() => wx.redirectTo({ url: '/pre-hatch/pages/certificate/certificate' }), content.durations.fade);
      }, content.durations.light);
      return;
    }
    if (elapsed >= TAP_DURATION_MS && !this.hold.audioStarted) {
      this.hold.audioStarted = this.playEggAudio(this.hold.index, true);
    }
    this.eggTimer = this.later(() => this.eggTick(), Math.min(40, content.durations.egg - elapsed));
  },

  cancelEggHold() {
    this.clearTimer(this.eggTimer);
    if (this.hold?.audioStarted) this.audio.stop();
    this.hold = null;
    if (!this.eggComplete) this.setData({ holdingEgg: -1, holdProgress: 0, lightStyle: '' });
  },

  onSceneTouchEnd() {
    this.stroke = null;
    if (!this.hold) return;
    const { index, start } = this.hold;
    this.cancelEggHold();
    // 短按（<240ms）视为轻点：播放对应音效并说一句回应
    if (Date.now() - start < TAP_DURATION_MS) this.respond(index);
  },

  onSceneTouchCancel() {
    this.stroke = null;
    this.cancelEggHold();
  },

  respond(index) {
    this.clearTimer(this.phraseTimer);
    this.clearTimer(this.responseTimer);
    this.setData({ respondingEgg: index, phrase: content.eggs[index].phrase });
    this.playEggAudio(index, false);
    this.responseTimer = this.later(() => this.setData({ respondingEgg: -1 }), 780);
    this.phraseTimer = this.later(() => { if (!this.hold) this.setData({ phrase: '' }); }, 3600);
  },

  playEggAudio(index, loop) {
    if (!this.data.soundOn || !wx.createInnerAudioContext) return false;
    if (!this.audio) this.audio = wx.createInnerAudioContext();
    this.audio.stop();
    this.audio.loop = loop;
    this.audio.src = content.eggs[index].sound;
    this.audio.play();
    return true;
  },

  onToggleSound() {
    const soundOn = !this.data.soundOn;
    this.setData({ soundOn });
    if (!soundOn && this.audio) {
      this.audio.stop();
      if (this.hold) this.hold.audioStarted = false;
    }
  },

  onBack() {
    wx.navigateBack({ fail: () => wx.switchTab({ url: '/pages/home/home' }) });
  },

  cleanup() {
    this.pageActive = false;
    this.hold = null;
    this.stroke = null;
    this.eggComplete = false;
    if (this.timers) {
      this.timers.forEach(timer => clearTimeout(timer));
      this.timers.clear();
    }
    if (this.audio) { this.audio.destroy(); this.audio = null; }
    this.setData({
      leaving: false,
      holdingEgg: -1,
      respondingEgg: -1,
      holdProgress: 0,
      lightStyle: '',
      phrase: '',
      systemNoticeVisible: false
    });
  },

  onHide() { this.cleanup(); },

  onUnload() {
    this.cleanup();
    this.cloudCanvas = null;
    this.cloudContext = null;
  }
});
