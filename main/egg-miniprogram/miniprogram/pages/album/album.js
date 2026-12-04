const { withPhoneGate } = require('../../utils/phone-gate');
const petStore = require('../../utils/pet-store');

// "我的卡册"聚合用户名下全部宠物的收藏卡（不按当前宠物），
// 按获得时间正序混排（最早获得在前，与主页宠物领养顺序一致）；
// 进入时拉一次 /pet/list 刷新缓存，失败回退本地缓存
Page(withPhoneGate({
  data: { cards: [] },

  async onShow() {
    this._render();
    try {
      const snapshot = await petStore.refreshPets();
      if (!snapshot) return;
      this._render();
    } catch (_error) {
      // 刷新失败：保持缓存渲染，不阻塞页面
    }
  },

  // 拍平全部宠物的 collectionCards：createDate 正序（最早获得在前），同刻按 sortOrder 升序
  _render() {
    const cards = [];
    petStore.getAllPets().forEach((pet) => {
      // 仅破壳首卡(source=HATCH)展示所属蛋宝宝的 NFC 领取编号；无编号宠物为 ''，条目不渲染编号
      const eggNoLabel = petStore.eggNoLabel ? petStore.eggNoLabel(pet) : '';
      (pet.collectionCards || []).forEach((card, index) => {
        cards.push({
          ...card,
          petId: pet.id,
          petType: pet.prototype || '玉兔',
          name: pet.name || pet.prototype || '蛋宝宝',
          eggNoLabel: card.source === 'HATCH' ? eggNoLabel : '',
          // index 指向该宠物自己的 collectionCards，单卡页按 petId+index 定位
          index
        });
      });
    });
    cards.sort((a, b) => {
      const dateDiff = String(a.createDate || '').localeCompare(String(b.createDate || ''));
      return dateDiff !== 0 ? dateDiff : (a.sortOrder || 0) - (b.sortOrder || 0);
    });
    // 相邻两张都是破壳卡（如两个宠物各自的破壳首卡）时，后一张带 gapBefore 标记，
    // WXSS 据此加 margin-top，避免两张破壳卡视觉上挤在一起
    const marked = cards.map((card, i) => ({
      ...card,
      gapBefore: i > 0 && card.source === 'HATCH' && cards[i - 1].source === 'HATCH'
    }));
    this.setData({ cards: marked });
  },

  onOpen(e) {
    const { index, petId } = e.currentTarget.dataset;
    const query = `petId=${petId || ''}&index=${index || 0}`;
    wx.navigateTo({ url: `/pages/collection-card/collection-card?${query}` });
  }
}));
