const petStore = require('../../utils/pet-store');
const auth = require('../../utils/auth');
const game = require('../../utils/lesson-game');
const { withPhoneGate } = require('../../utils/phone-gate');

function accountId() {
  const session = auth.getSession();
  return session && session.userId !== undefined ? String(session.userId) : null;
}

// 页脚说明：奖励模式提示每日小课奖励；纯玩模式不承诺任何奖励。
const FOOTER_REWARD = '每天首次通关可领小课奖励 · 随时可以再玩';
const FOOTER_PLAY = '随时可以再玩一局';
// 纯玩模式的胜利文案：无奖励消息可用，只给纯胜利反馈，且不与结果标题重复。
const PLAY_WIN_MESSAGE = '随时可以再来一局，试试能不能更快。';

Page(withPhoneGate({
  data: {
    cells: [], rows: [], basket: [], status: 'ready', remaining: 12, found: 0,
    elapsedText: '00:00', bestText: '--:--', rewardState: '', rewardMessage: '',
    playOnly: false, footerText: FOOTER_REWARD
  },
  onLoad(options) {
    // 页面参数 scene=play 表示纯玩模式（破壳后活动入口进入）；
    // 无参数为孵化期奖励模式，行为保持不变。
    const playOnly = !!(options && options.scene === 'play');
    // setData 同步更新 this.data，后续逻辑统一读取 data.playOnly，避免双份状态。
    this.setData({ playOnly, footerText: playOnly ? FOOTER_PLAY : FOOTER_REWARD });
    this._accountId = accountId();
    const pet = petStore.getPet();
    this._petId = pet ? String(pet.id) : null;
    this._bestKey = this._accountId ? `eggbaby_lesson_best_${encodeURIComponent(this._accountId)}` : null;
    this._best = null;
    if (this._bestKey) {
      try {
        const value = wx.getStorageSync(this._bestKey);
        if (typeof value === 'number' && Number.isFinite(value) && value >= 0) this._best = value;
      } catch (_error) { /* 本地纪录不可用时仍可游玩。 */ }
    }
    this.setData({ bestText: this._best === null ? '--:--' : game.formatTime(this._best) });
    this.onReplay();
  },
  onShow() {
    this._visible = true;
    if (accountId() !== this._accountId) {
      this.setData({ bestText: '--:--', rewardMessage: '账号已变化，请返回后重新进入' });
      return;
    }
    if (this._game && this._game.status === 'playing') this.startClock();
  },
  onHide() {
    this._visible = false;
    this.pauseClock();
  },
  onUnload() {
    this._disposed = true;
    this._visible = false;
    this.pauseClock();
  },
  startClock() {
    if (this._timer || this._segmentStart !== null || !this._visible) return;
    this._segmentStart = Date.now();
    this._timer = setInterval(() => {
      this.setData({ elapsedText: game.formatTime(this._elapsed + Date.now() - this._segmentStart) });
    }, 250);
  },
  pauseClock() {
    if (this._segmentStart !== null && this._segmentStart !== undefined) {
      this._elapsed += Date.now() - this._segmentStart;
      this._segmentStart = null;
    }
    if (this._timer) clearInterval(this._timer);
    this._timer = null;
    if (!this._disposed && this._game) this.setData({ elapsedText: game.formatTime(this._elapsed) });
  },
  renderGame() {
    const state = this._game;
    const cells = state.cells.map((cell) => ({
      index: cell.index, dug: cell.dug, nearby: cell.nearby,
      numberText: String(cell.nearby),
      showEgg: cell.egg && (cell.dug || state.status === 'lost'),
      revealed: cell.egg && !cell.dug && state.status === 'lost',
      label: cell.dug ? (cell.egg ? '找到彩蛋' : `周围有${cell.nearby}颗蛋`) :
        (cell.egg && state.status === 'lost' ? '未找到的彩蛋' : '未挖掘草地')
    }));
    this.setData({
      cells,
      rows: Array.from({ length: 5 }, (_, index) => ({ index, cells: cells.slice(index * 5, index * 5 + 5) })), 
      basket: Array.from({ length: game.EGG_COUNT }, (_, index) => ({ index, filled: index < state.found })),
      status: state.status, found: state.found, remaining: state.remaining
    });
  },
  onReplay() {
    if (this.data.rewardState === 'loading' || this._disposed) return;
    this.pauseClock();
    this._elapsed = 0;
    this._segmentStart = null;
    this._game = game.createGame();
    this.setData({ elapsedText: '00:00', rewardState: '', rewardMessage: '' });
    this.renderGame();
  },
  onDig(event) {
    if (!this._visible || accountId() !== this._accountId) return;
    const next = game.dig(this._game, Number(event.currentTarget.dataset.index));
    if (next === this._game) return;
    this._game = next;
    this.startClock();
    this.renderGame();
    if (next.status === 'won' || next.status === 'lost') this.pauseClock();
    if (next.status === 'won') {
      if (this._best === null || this._elapsed < this._best) {
        this._best = this._elapsed;
        this.setData({ bestText: game.formatTime(this._best) });
        if (this._bestKey) {
          try { wx.setStorageSync(this._bestKey, this._best); } catch (_error) { /* 不影响奖励领取。 */ }
        }
      }
      // 纪录在两种模式下共用同一账号级 key，破壳前后连续保留。
      if (this.data.playOnly) {
        // 纯玩模式：只记录最快时间，不触碰孵化奖励与星星结算。
        this.setData({ rewardMessage: PLAY_WIN_MESSAGE });
        return;
      }
      this.onClaimReward();
    }
  },
  async onClaimReward() {
    // 纯玩模式入口防御：不调用孵化动作奖励接口。
    if (this.data.playOnly) return;
    if (!this._game || this._game.status !== 'won' ||
        ['loading', 'done'].includes(this.data.rewardState)) return;
    const pet = petStore.getPet();
    if (!this._accountId || accountId() !== this._accountId || !this._petId || !pet || String(pet.id) !== this._petId) {
      this.setData({ rewardState: 'error', rewardMessage: '请回到进入小游戏时的账号和蛋宝宝，再重试领取' });
      return;
    }
    this.setData({ rewardState: 'loading', rewardMessage: '正在领取今天的小课奖励…' });
    try {
      // completeLesson 同步捕获当前宠物；校验和调用之间不插入异步操作。
      const result = await petStore.completeLesson('草地寻蛋');
      if (this._disposed || accountId() !== this._accountId) return;
      this.setData({
        rewardState: result.ok ? 'done' : 'error',
        rewardMessage: result.ok ? (result.alreadyDone ? '今天的奖励已领取，继续享受寻蛋吧' : '通关成功，已获得今天的孵化加速奖励') :
          (result.message || '奖励领取失败，请重试')
      });
    } catch (_error) {
      if (!this._disposed && accountId() === this._accountId) {
        this.setData({ rewardState: 'error', rewardMessage: '奖励领取失败，请重试，无需重新通关' });
      }
    }
  }
}));
