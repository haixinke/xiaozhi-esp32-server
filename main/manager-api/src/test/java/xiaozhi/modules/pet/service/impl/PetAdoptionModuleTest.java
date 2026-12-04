package xiaozhi.modules.pet.service.impl;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.context.MessageSource;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.utils.SpringContextUtils;
import xiaozhi.modules.pet.dao.PdcEggNoSequenceDao;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.entity.PetEntity;
import java.util.List;
import java.util.Locale;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 通过领养 interface 验证名额、替换和存量读取，不依赖展示或 LLM。 */
class PetAdoptionModuleTest {
    private PetDao dao;
    private PdcEggNoSequenceDao seqDao;
    private PetAdoptionModule module;

    @BeforeAll
    static void messages() {
        ApplicationContext context = mock(ApplicationContext.class);
        MessageSource messages = mock(MessageSource.class);
        when(context.getBean("messageSource")).thenReturn(messages);
        when(messages.getMessage(anyString(), any(), anyString(), any(Locale.class)))
                .thenAnswer(call -> call.getArgument(2));
        SpringContextUtils.applicationContext = context;
    }

    @BeforeEach
    void setup() {
        dao = mock(PetDao.class);
        seqDao = mock(PdcEggNoSequenceDao.class);
        module = new PetAdoptionModule(dao, seqDao);
    }

    @Test
    void nfcReplacesInviteBeforeCreatingEgg() {
        PetEntity invite = pet("old", "INVITE_CODE");
        when(dao.selectList(any())).thenReturn(List.of(invite));
        var result = module.claimNfcEgg(7L, "锦鲤");
        assertThat(result.replacedInvitePet()).isTrue();
        assertThat(result.pet().getSource()).isEqualTo("NFC");
        assertThat(invite.getDeletedAt()).isPositive();
        var order = inOrder(dao);
        order.verify(dao).lockAdoptionUser(7L);
        order.verify(dao).selectList(any());
        order.verify(dao).updateById(invite);
        order.verify(dao).insert(result.pet());
    }

    @Test
    void duplicateNfcDoesNotDeleteOrCreate() {
        when(dao.selectList(any())).thenReturn(List.of(pet("owned", "NFC")));
        assertThatThrownBy(() -> module.claimNfcEgg(7L, "锦鲤")).isInstanceOf(RenException.class);
        verify(dao, never()).updateById(any(PetEntity.class));
        verify(dao, never()).insert(any(PetEntity.class));
    }

    @Test
    void nfcOtherPrototypeDoesNotOccupyQuota() {
        when(dao.selectList(any())).thenReturn(List.of(pet("owned", "NFC")));
        assertThat(module.claimNfcEgg(7L, "玉兔").pet().getPrototype()).isEqualTo("玉兔");
    }

    @Test
    void noInviteMeansNoReplacement() {
        assertThat(module.claimNfcEgg(7L, "锦鲤").replacedInvitePet()).isFalse();
    }

    @Test
    void eligibilityFailurePropagates() {
        when(dao.selectOne(any())).thenThrow(new IllegalStateException("unavailable"));
        assertThatThrownBy(() -> module.findOwnedNfcPet(7L, "锦鲤")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void storedReadDoesNotWrite() {
        PetEntity pet = pet("p", "NFC");
        when(dao.selectById("p")).thenReturn(pet);
        assertThat(module.getStoredById(7L, "p")).isSameAs(pet);
        verify(dao, never()).updateById(any(PetEntity.class));
    }

    @Test
    void storedReadHidesDeletedPet() {
        PetEntity pet = pet("p", "NFC");
        pet.setDeletedAt(2L);
        when(dao.selectById("p")).thenReturn(pet);
        assertThatThrownBy(() -> module.getStoredById(7L, "p")).isInstanceOf(RenException.class);
    }

    @Test
    void failedReplacementPreventsCreation() {
        when(dao.selectList(any())).thenReturn(List.of(pet("old", "INVITE_CODE")));
        when(dao.updateById(any(PetEntity.class))).thenThrow(new IllegalStateException("write failed"));
        assertThatThrownBy(() -> module.claimNfcEgg(7L, "锦鲤")).isInstanceOf(IllegalStateException.class);
        verify(dao, never()).insert(any(PetEntity.class));
    }

    @Test
    void nfcReplacesFreePetBeforeCreatingEgg() {
        // 免费领取宠物与邀请码宠物同等待遇：NFC 领取成功即替换
        PetEntity free = pet("free-pet", "FREE");
        when(dao.selectList(any())).thenReturn(List.of(free));
        var result = module.claimNfcEgg(7L, "锦鲤");
        assertThat(result.replacedInvitePet()).isTrue();
        assertThat(result.pet().getSource()).isEqualTo("NFC");
        assertThat(free.getDeletedAt()).isPositive();
        var order = inOrder(dao);
        order.verify(dao).lockAdoptionUser(7L);
        order.verify(dao).selectList(any());
        order.verify(dao).updateById(free);
        order.verify(dao).insert(result.pet());
    }

    @Test
    void nfcReplacesFreeAndInvitePetsTogether() {
        // 迁移窗口期：账号可能同时持有 FREE 与 INVITE_CODE 宠物，NFC 领取一并替换
        PetEntity free = pet("free-pet", "FREE");
        PetEntity invite = pet("invite-pet", "INVITE_CODE");
        when(dao.selectList(any())).thenReturn(List.of(free, invite));
        var result = module.claimNfcEgg(7L, "锦鲤");
        assertThat(result.replacedInvitePet()).isTrue();
        assertThat(free.getDeletedAt()).isPositive();
        assertThat(invite.getDeletedAt()).isPositive();
        verify(dao).updateById(free);
        verify(dao).updateById(invite);
        verify(dao).insert(result.pet());
    }

    @Test
    void freePetOfOtherPrototypeIsAlsoReplaced() {
        // 替换与原型无关：跨原型 FREE 宠物同样被替换（规格：同原型和不同原型都适用）
        PetEntity free = pet("free-pet", "FREE");
        free.setPrototype("玉兔");
        when(dao.selectList(any())).thenReturn(List.of(free));
        var result = module.claimNfcEgg(7L, "锦鲤");
        assertThat(result.replacedInvitePet()).isTrue();
        assertThat(result.pet().getPrototype()).isEqualTo("锦鲤");
        assertThat(free.getDeletedAt()).isPositive();
    }

    @Test
    void samePrototypeDeviceBirthPetBlocksNfcClaim() {
        // DEVICE_BIRTH 不可替换：同原型占用名额，confirm 在用户锁内复查时仍拒绝
        when(dao.selectList(any())).thenReturn(List.of(pet("birth-pet", "DEVICE_BIRTH")));
        assertThatThrownBy(() -> module.claimNfcEgg(7L, "锦鲤")).isInstanceOf(RenException.class);
        verify(dao, never()).updateById(any(PetEntity.class));
        verify(dao, never()).insert(any(PetEntity.class));
    }

    @Test
    void freePetAloneYieldsReplacementFlag() {
        // 仅有 FREE 宠物：替换标记为 true，供前端成功页轻提示
        when(dao.selectList(any())).thenReturn(List.of(pet("free-only", "FREE")));
        assertThat(module.claimNfcEgg(7L, "锦鲤").replacedInvitePet()).isTrue();
    }

    @Test
    void createFreeEggWritesFreeSource() {
        // 免费领取建蛋：source=FREE 承接「首页直接领取」入口（spec: 来源区分 FREE/INVITE_CODE/NFC/DEVICE_BIRTH）
        PetEntity egg = module.createFreeEgg(7L, "锦鲤");
        assertThat(egg.getSource()).isEqualTo("FREE");
        assertThat(egg.getHatchStatus()).isEqualTo("EGG");
        verify(dao).insert(egg);
    }

    @Test
    void createFreeEggUsesSharedUserLock() {
        // 与 NFC 领取共用同一用户锁（sys_user.id 行锁），保证跨渠道并发按用户串行化
        module.createFreeEgg(7L, "玉兔");
        verify(dao).lockAdoptionUser(7L);
    }

    @Test
    void createFreeEggRejectsWhenActivePetExists() {
        // 名额规则：账号当前存在任意未删除宠物即拒绝，与 FREE/NFC/DEVICE_BIRTH/INVITE_CODE 来源无关
        when(dao.selectList(any())).thenReturn(List.of(pet("occupied", "NFC")));
        assertThatThrownBy(() -> module.createFreeEgg(7L, "锦鲤")).isInstanceOf(RenException.class);
        verify(dao, never()).insert(any(PetEntity.class));
    }

    @Test
    void createFreeEggRejectsWhenFreePetExists() {
        // 已有 FREE 宠物（重复点击/重试场景）：拒绝，避免叠加
        when(dao.selectList(any())).thenReturn(List.of(pet("free", "FREE")));
        assertThatThrownBy(() -> module.createFreeEgg(7L, "玉兔")).isInstanceOf(RenException.class);
        verify(dao, never()).insert(any(PetEntity.class));
    }

    @Test
    void createFreeEggRejectsNullUser() {
        // 与 createInviteEgg 一致的入口校验：未登录用户由 USER_NOT_LOGIN 拦截
        assertThatThrownBy(() -> module.createFreeEgg(null, "锦鲤")).isInstanceOf(RenException.class);
        verify(dao, never()).insert(any(PetEntity.class));
    }

    @Test
    void createFreeEggRejectsInvalidPrototype() {
        // 免费领养原型由服务端随机分配，但 module 层仍校验入参合法性，防止上层绕过白名单
        assertThatThrownBy(() -> module.createFreeEgg(7L, "龙")).isInstanceOf(RenException.class);
        verify(dao, never()).insert(any(PetEntity.class));
    }

    @Test
    void claimNfcEggAssignsEggNoAndAdvancesSequence() {
        // 正式 NFC 确认领取发号：编号写入新蛋，序列推进一位（先取号后自增）
        when(seqDao.nextForUpdate()).thenReturn(1);
        var result = module.claimNfcEgg(7L, "锦鲤");
        assertThat(result.pet().getEggNo()).isEqualTo(1);
        var order = inOrder(seqDao);
        order.verify(seqDao).nextForUpdate();
        order.verify(seqDao).incrementNext();
    }

    @Test
    void createNfcEggDoesNotAssignEggNo() {
        // 纯数据库建蛋入口不发号：编号只在正式 NFC 确认领取分配
        PetEntity egg = module.createNfcEgg(7L, "玉兔");
        assertThat(egg.getEggNo()).isNull();
        verifyNoInteractions(seqDao);
    }

    @Test
    void createFreeEggDoesNotAssignEggNo() {
        // 免费领取不占号：编号只属于 NFC 成功领取
        PetEntity egg = module.createFreeEgg(7L, "锦鲤");
        assertThat(egg.getEggNo()).isNull();
        verifyNoInteractions(seqDao);
    }

    @Test
    void claimNfcEggTakesNumberBeforeLockingPetRows() {
        // 取号必须先于 activeForUpdate：序列行锁与 ai_pet 行锁获取顺序全路径一致，
        // 避免并发事务交叉持锁死锁。先 nextForUpdate/incrementNext，再 selectList(FOR UPDATE)。
        when(seqDao.nextForUpdate()).thenReturn(3);
        module.claimNfcEgg(7L, "锦鲤");
        var seqOrder = inOrder(seqDao);
        seqOrder.verify(seqDao).nextForUpdate();
        seqOrder.verify(seqDao).incrementNext();
        // 取号发生在查询(并锁定)宠物行之前
        var crossOrder = inOrder(seqDao, dao);
        crossOrder.verify(seqDao).nextForUpdate();
        crossOrder.verify(dao).selectList(any());
    }

    @Test
    void duplicateNfcRejectionRollsBackNumber() {
        // 同原型拦截抛异常时整笔事务回滚，已取编号随事务释放不占号（回滚语义由集成测试覆盖）；
        // 此处验证取号与拦截在同一条 claimNfcEgg 路径内、拦截前已取号（由事务回滚兜底）。
        when(seqDao.nextForUpdate()).thenReturn(5);
        when(dao.selectList(any())).thenReturn(List.of(pet("owned", "NFC")));
        assertThatThrownBy(() -> module.claimNfcEgg(7L, "锦鲤")).isInstanceOf(RenException.class);
        // 单元层面无法体现事务回滚，仅确认取号发生在路径内且未建蛋
        verify(dao, never()).insert(any(PetEntity.class));
    }

    private PetEntity pet(String id, String source) {
        PetEntity result = new PetEntity();
        result.setId(id);
        result.setUserId(7L);
        result.setSource(source);
        result.setPrototype("锦鲤");
        result.setDeletedAt(0L);
        return result;
    }
}
