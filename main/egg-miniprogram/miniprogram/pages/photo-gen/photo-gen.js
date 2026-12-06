const { withPhoneGate } = require('../../utils/phone-gate');
// AI写真页：拍照/选图 → 上传 → 异步生成（轮询任务状态）→ 结果展示/保存/分享。
// 后端链路为 照片审核(PENDING) → 生成(RUNNING) → 结果审核(REVIEWING) → SUCCEEDED/FAILED，
// 期间任何中间态都展示"生成中"与审核提示。
const { uploadGenPhoto, createImageGenTask, getImageGenTask, GALLERY_DIRTY_KEY } = require('../../utils/image-gen-api');
const { compressIfNeeded } = require('../../utils/image-compress');
const { saveRemoteImage } = require('../../utils/save-image');

const POLL_INTERVAL_MS = 2500;
// 生成 + 两轮审核的宽限时长（mediaCheckAsync 推送标称 30 分钟内，实际通常秒级）
const POLL_TIMEOUT_MS = 3 * 60 * 1000;
const MAX_FILE_SIZE = 5 * 1024 * 1024;

Page(withPhoneGate({
  data: {
    phase: 'pick', // pick 选图 | working 生成中 | result 结果 | failed 失败
    photoPreview: '',
    submitting: false,
    statusText: '',
    resultUrl: '',
    failReason: '',
    caption: '',
    saving: false
  },

  onLoad(options) {
    // 写真正主由写真集页透传（写真按宠物隔离），缺 petId 无法创建任务，直接回主页
    if (!options || !options.petId) {
      wx.reLaunch({ url: '/pages/home/home' });
      return;
    }
    this._petId = options.petId;
  },

  onUnload() {
    this._photoSelection = null;
    this._stopPolling();
  },

  onHide() {
    this._stopPolling();
  },

  onShow() {
    this._applyPhotoSelection();
    // 回到前台时若任务仍在进行，恢复轮询
    if (this.data.phase === 'working' && this._taskId) {
      this._startPolling();
    }
  },

  onChoosePhoto() {
    // 压缩处理中禁止重复选图，避免并发压缩相互覆盖
    if (this.data.submitting || this._compressing) return;
    const selection = {};
    this._photoSelection = selection;
    // 原生相机可能在页面恢复或手机号门禁复查完成前回调，先保留结果。
    const complete = (apply) => {
      if (this._photoSelection !== selection) return;
      selection.apply = apply;
      this._applyPhotoSelection();
    };
    const chosen = (file) => complete(() => { this._choosing = this._onPhotoChosen(file); });
    const failed = (error) => complete(() => this._onChooseFail(error));

    // 基础库 <2.10.0 无 chooseMedia，降级 chooseImage
    if (typeof wx.chooseMedia !== 'function') {
      wx.chooseImage({
        count: 1,
        sourceType: ['album', 'camera'],
        success: (res) => {
          const tempFilePath = res.tempFilePaths && res.tempFilePaths[0];
          // chooseImage 不返回文件大小，补 getFileInfo 与 chooseMedia 路径对齐
          if (!tempFilePath || typeof wx.getFileInfo !== 'function') {
            chosen({ tempFilePath });
            return;
          }
          wx.getFileInfo({
            filePath: tempFilePath,
            success: (info) => chosen({ tempFilePath, size: info.size }),
            fail: () => chosen({ tempFilePath })
          });
        },
        fail: failed
      });
      return;
    }
    wx.chooseMedia({
      count: 1,
      mediaType: ['image'],
      sourceType: ['album', 'camera'],
      success: (res) => {
        const file = res.tempFiles && res.tempFiles[0];
        chosen(file);
      },
      fail: failed
    });
  },

  _applyPhotoSelection() {
    const apply = this._photoSelection && this._photoSelection.apply;
    if (!apply) return;
    this._photoSelection = null;
    apply();
  },

  // 选图成功统一入口：超限先客户端压缩（两级，见 utils/image-compress），仍超才拦截；通过则写入预览
  async _onPhotoChosen(file) {
    if (!file || !file.tempFilePath) return;
    let chosen = file;
    if (file.size && file.size > MAX_FILE_SIZE) {
      this._compressing = true;
      wx.showLoading({ title: '图片处理中…', mask: true });
      let result;
      try {
        result = await compressIfNeeded({ tempFilePath: file.tempFilePath, size: file.size, page: this });
      } finally {
        this._compressing = false;
        wx.hideLoading();
      }
      // toast 必须在 hideLoading 之后：hideLoading 会连带关掉 showToast 的提示
      if (!result.ok) {
        wx.showToast({ title: '图片不能超过 5MB', icon: 'none' });
        return;
      }
      chosen = result;
    }
    this.setData({ photoPreview: chosen.tempFilePath });
  },

  // 选图失败兜底提示：用户主动取消不提示（errMsg 含 cancel）
  _onChooseFail(err) {
    console.warn('[photo-gen] choose image fail', err);
    if (err && err.errMsg && err.errMsg.indexOf('cancel') !== -1) return;
    wx.showToast({ title: '无法打开相册/相机，请检查权限', icon: 'none' });
  },

  async onStartGenerate() {
    const { photoPreview, submitting } = this.data;
    if (!photoPreview || submitting) return;
    this.setData({ submitting: true, statusText: '照片上传中…' });
    try {
      const photoUrl = await uploadGenPhoto(photoPreview);
      this.setData({ statusText: '照片审核中…' });
      const task = await createImageGenTask(photoUrl, this._petId);
      this._taskId = task.taskId;
      this._pollStartedAt = Date.now();
      this.setData({ phase: 'working', statusText: 'AI 生成中，大约需要半分钟…' });
      this._startPolling();
    } catch (error) {
      wx.showToast({ title: (error && error.userMessage) || '生成失败，请重试', icon: 'none' });
      this.setData({ phase: 'pick' });
    } finally {
      this.setData({ submitting: false });
    }
  },

  onRetry() {
    this._stopPolling();
    this._taskId = '';
    this.setData({ phase: 'pick', statusText: '', resultUrl: '', failReason: '', caption: '' });
  },

  // 回流写真集：栈内已有写真集页则返回（触发其 onShow 刷新），否则新打开
  onViewGallery() {
    const pages = getCurrentPages();
    const index = pages.findIndex((p) => p.route === 'pages/photo-gallery/photo-gallery');
    if (index !== -1) {
      wx.navigateBack({ delta: pages.length - 1 - index });
    } else {
      wx.navigateTo({ url: `/pages/photo-gallery/photo-gallery?petId=${this._petId}` });
    }
  },

  async onSaveImage() {
    const { resultUrl, saving } = this.data;
    if (!resultUrl || saving) return;
    this.setData({ saving: true });
    const message = await saveRemoteImage(resultUrl);
    this.setData({ saving: false });
    wx.showToast({ title: message, icon: 'none' });
  },

  // 分享小程序卡片：标题用抽中的预置文案（与图内渲染文字同一条）
  // 结果页无分享按钮（用户数据隔离，好友看不到写真，按钮误导已移除），
  // 但保留本 handler 供右上角胶囊菜单转发——卡片落 home 页，用于拉新
  onShareAppMessage() {
    return {
      title: this.data.caption || '我和蛋宝宝的 AI 写真',
      path: '/pages/home/home'
    };
  },

  _startPolling() {
    this._stopPolling();
    this._pollTimer = setInterval(() => this._pollOnce(), POLL_INTERVAL_MS);
  },

  _stopPolling() {
    if (this._pollTimer) {
      clearInterval(this._pollTimer);
      this._pollTimer = null;
    }
  },

  async _pollOnce() {
    if (!this._taskId) return;
    if (Date.now() - this._pollStartedAt > POLL_TIMEOUT_MS) {
      this._stopPolling();
      this.setData({ phase: 'failed', failReason: '生成超时，请稍后再试' });
      return;
    }
    try {
      const task = await getImageGenTask(this._taskId);
      if (task.status === 'SUCCEEDED') {
        this._stopPolling();
        // 置脏标记：写真集页 onShow 发现后刷新第一页，把新写真带进时间轴
        wx.setStorageSync(GALLERY_DIRTY_KEY, 1);
        this.setData({ phase: 'result', resultUrl: task.resultUrl || '', caption: task.caption || '' });
      } else if (task.status === 'FAILED') {
        this._stopPolling();
        this.setData({ phase: 'failed', failReason: task.failReason || '生成失败，请重试' });
      } else if (task.status === 'REVIEWING' && this.data.statusText !== '生成完成，审核中…') {
        this.setData({ statusText: '生成完成，审核中…' });
      }
    } catch (_error) {
      // 单次轮询失败（网络抖动）不打断，等待下一次
    }
  }
}));
