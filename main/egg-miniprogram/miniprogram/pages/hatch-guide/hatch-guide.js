const petStore = require('../../utils/pet-store');
const petApi = require('../../utils/pet-api');

Page({
  data: { pet: null, tasks: [] },

  async onShow() {
    let pet = petStore.getPet();
    if (!pet) {
      wx.switchTab({ url: '/pages/home/home' });
      return;
    }
    // 从后端拉修炼动作列表，缓存到 pet._hatchActions 供 getHatchActionState 派生
    if (pet.hatchStatus !== 'HATCHED') {
      try {
        const actions = await petApi.listHatchActions(pet.id);
        const latest = petStore.getPetById(pet.id) || petStore.getPet();
        if (latest && String(latest.id) === String(pet.id)) {
          petStore.savePet({ ...latest, _hatchActions: Array.isArray(actions) ? actions : [] });
        }
      } catch (_error) {
        // 拉取失败则沿用旧缓存或 tasks 默认值，不阻塞渲染
      }
    }
    pet = petStore.getPet();
    if (!pet) {
      this.setData({ pet: null, tasks: [] });
      wx.switchTab({ url: '/pages/home/home' });
      return;
    }
    const state = petStore.getHatchActionState(pet);
    this.setData({
      pet,
      tasks: [
        { key: 'nickname', title: '给蛋宝宝起昵称', desc: '让它知道自己是谁', done: state.nicknameDone, route: '/pages/nickname/nickname' },
        { key: 'cuddle', title: '贴贴蛋宝宝', desc: '回首页长按蛋壳 3 秒', done: state.cuddleDone, route: 'home', hint: '长按蛋壳 3 秒完成贴贴' },
        { key: 'wish', title: '今日许愿', desc: '告诉它你期待怎样的陪伴', done: state.wishDone, route: '/pages/wish/wish' },
        { key: 'lesson', title: '蛋前教育', desc: '今天想教它一件什么事', done: state.lessonDone, route: '/pages/lesson/lesson' },
        { key: 'doodle', title: '彩蛋涂鸦', desc: '回首页点「画画」画下记号', done: state.doodleDone, route: 'home', hint: '在首页点「画画」开始涂鸦' }
      ]
    });
  },

  onTask(e) {
    const route = e.currentTarget.dataset.route;
    if (route === 'home') {
      wx.switchTab({ url: '/pages/home/home' });
      const hint = e.currentTarget.dataset.hint;
      if (hint) setTimeout(() => wx.showToast({ title: hint, icon: 'none' }), 300);
      return;
    }
    wx.navigateTo({ url: route });
  }
});
