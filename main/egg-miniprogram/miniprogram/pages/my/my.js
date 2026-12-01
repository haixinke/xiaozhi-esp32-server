const { withPhoneGate } = require('../../utils/phone-gate');
const petStore = require('../../utils/pet-store');
const request = require('../../utils/request');

const SHARE_TITLE = '一起来养蛋宝宝吧';
// ticket 03: 邀请码下线后分享统一为普通首页路径（无 inviteCode 参数）
const SHARE_HOME_PATH = '/pages/home/home?v=1&source=home_share';

Page(withPhoneGate({
  data: { userName: '蛋友', avatarUrl: '', eggCount: 0 },

  onShow() {
    // 自定义悬浮 tabBar：标记当前 tab；在「我的」页不渲染任何圆形按钮
    if (typeof this.getTabBar === 'function') {
      const tabBar = this.getTabBar();
      if (tabBar) tabBar.setData({ selected: 1, hidden: true });
    }
    this.loadUserProfile();
    this.loadPetStatus();
  },

  loadUserProfile() {
    request.get('/wechat/profile')
      .then((profile) => {
        petStore.syncUserProfile(profile);
        this.applyUserData();
      })
      .catch(() => this.applyUserData());
  },

  applyUserData() {
    const user = petStore.getUser() || {};
    this.setData({ userName: user.nickname || '蛋友', avatarUrl: user.avatarUrl || '' });
  },

  loadPetStatus() {
    const pet = petStore.getPet();
    this.setData({ eggCount: pet ? 1 : 0 });
  },

  onTapUserCard() { wx.navigateTo({ url: '/pages/profile/profile' }); },
  onNavAlbum() { wx.navigateTo({ url: '/pages/album/album' }); },
  onNavSettings() { wx.navigateTo({ url: '/pages/settings/settings' }); },
  onNavChatSettings() { wx.navigateTo({ url: '/pages/chat-settings/chat-settings' }); },
  onNavAccount() { wx.navigateTo({ url: '/pages/account/account' }); },
  onNavHelp() { wx.navigateTo({ url: '/pages/help/help' }); },

  onShareAppMessage() {
    return {
      title: SHARE_TITLE,
      path: SHARE_HOME_PATH
    };
  },

  onShareTimeline() {
    return { title: SHARE_TITLE };
  }
}));
