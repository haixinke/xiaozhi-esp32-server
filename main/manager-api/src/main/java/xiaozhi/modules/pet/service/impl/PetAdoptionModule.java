package xiaozhi.modules.pet.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.modules.pet.dao.PdcEggNoSequenceDao;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.entity.PetEntity;

import java.util.Date;
import java.util.List;

/** 领养名额与渠道互斥：集中活跃宠物查询、替换和建蛋，不涉及展示或心情生成。 */
@Service
@RequiredArgsConstructor
public class PetAdoptionModule {
    /** 孵化基础时长 24 小时：领养即设 hatchStartTime/expectedHatchTime，动作只做加速 */
    private static final long HATCH_DURATION_MS = 24L * 60 * 60 * 1000;
    private final PetDao petDao;
    private final PdcEggNoSequenceDao eggNoSequenceDao;

    /** NFC 领养结果；替换标记属于本次领养事实，不需要调用者重新扫描宠物列表。 */
    public record NfcEgg(PetEntity pet, boolean replacedInvitePet) { }

    /**
     * 重逢核销替换：复用免费建蛋入口，先逻辑删除资格绑定的原免费宠物释放名额，
     * 再创建不同 petId 的新免费蛋（source=FREE、eggNo 为空、原型由调用方随机给出）。
     * 调用方须已持有用户行锁并完成当前读资格复验，且与其他领养共用同一事务。
     */
    @Transactional(rollbackFor = Exception.class)
    public PetEntity replaceForFreeReunion(Long userId, PetEntity originalPet, String prototype) {
        validate(userId, prototype);
        logicallyDelete(userId, originalPet);
        return insertEgg(userId, prototype, "FREE", null);
    }

    /** 加入领取事务，先判定同原型 NFC 名额，再替换可替换来源宠物并创建新蛋。 */
    @Transactional(rollbackFor = Exception.class)
    public NfcEgg claimNfcEgg(Long userId, String prototype) {
        validate(userId, prototype);
        lockUser(userId);
        // 在锁定本用户宠物行之前取号：全局序列行锁与 ai_pet 行锁的获取顺序必须与
        // 其它领取路径一致（用户锁→序列→ai_pet），否则两个并发事务交叉持锁会死锁。
        // 取号在事务内、先取后增：失败时递增值随事务回滚，编号不被占用。
        Integer eggNo = eggNoSequenceDao.nextForUpdate();
        eggNoSequenceDao.incrementNext();
        List<PetEntity> owned = activeForUpdate(userId);
        // 同原型名额由 NFC/DEVICE_BIRTH 等不可替换来源占用；FREE 与历史 INVITE_CODE
        // 同属可替换来源（数据迁移前 INVITE_CODE 仍可能出现，迁移完成后统一为 FREE）。
        if (owned.stream().anyMatch(pet -> !isReplaceable(pet) && prototype.equals(pet.getPrototype()))) {
            throw new RenException(ErrorCode.PET_ALREADY_EXISTS);
        }
        List<PetEntity> invites = owned.stream().filter(this::isReplaceable).toList();
        for (PetEntity invite : invites) {
            logicallyDelete(userId, invite);
        }
        // 删除与建蛋保持同事务；同原型可替换宠物必须先被替换，才能释放唯一键名额。
        return new NfcEgg(insertEgg(userId, prototype, "NFC", eggNo), !invites.isEmpty());
    }

    /** 保留已有纯数据库建蛋入口的同原型名额语义。 */
    @Transactional(rollbackFor = Exception.class)
    public PetEntity createNfcEgg(Long userId, String prototype) {
        validate(userId, prototype);
        lockUser(userId);
        if (activeForUpdate(userId).stream().anyMatch(pet -> prototype.equals(pet.getPrototype()))) {
            throw new RenException(ErrorCode.PET_ALREADY_EXISTS);
        }
        // 纯数据库建蛋入口不发号：编号只在正式 NFC 确认领取(claimNfcEgg)分配
        return insertEgg(userId, prototype, "NFC", null);
    }

    /** 免费领取限一只；与 NFC 共享同一用户级串行化和「任意未删除宠物占名额」语义。 */
    @Transactional(rollbackFor = Exception.class)
    public PetEntity createFreeEgg(Long userId, String prototype) {
        validate(userId, prototype);
        lockUser(userId);
        if (!activeForUpdate(userId).isEmpty()) {
            throw new RenException(ErrorCode.PET_ALREADY_EXISTS);
        }
        return insertEgg(userId, prototype, "FREE", null);
    }

    /** 查同原型 NFC 名额只读取事实；查询失败向外传播，不能降级成可领取。 */
    public PetEntity findOwnedNfcPet(Long userId, String prototype) {
        return petDao.selectOne(active(userId).eq("source", "NFC").eq("prototype", prototype));
    }

    /**
     * 可被 NFC 领取替换的来源：FREE（免费领取）与 INVITE_CODE（历史邀请码，迁移完成后由 FREE 统一承接）。
     * NFC 与 DEVICE_BIRTH 等其余来源视为占位名额，同原型时拦截新的 NFC 领取。
     */
    private boolean isReplaceable(PetEntity pet) {
        String source = pet.getSource();
        return "FREE".equals(source) || "INVITE_CODE".equals(source);
    }

    /** NFC 重放读取已有心情；保持普通详情查询的归属与已删除语义。 */
    public PetEntity getStoredById(Long userId, String petId) {
        PetEntity pet = petDao.selectById(petId);
        if (pet == null || pet.isDeleted()) {
            throw new RenException(ErrorCode.PET_NOT_FOUND);
        }
        if (!userId.equals(pet.getUserId())) {
            throw new RenException(ErrorCode.PET_NO_PERMISSION);
        }
        return pet;
    }

    /** 用户主动删除与渠道替换共享时间戳碰撞重试规则。 */
    @Transactional(rollbackFor = Exception.class)
    public void deleteByUserId(Long userId, String petId) {
        PetEntity pet = petDao.selectById(petId);
        if (pet == null || pet.isDeleted() || !userId.equals(pet.getUserId())) {
            throw new RenException(ErrorCode.PET_NOT_FOUND);
        }
        logicallyDelete(userId, pet);
    }

    private void logicallyDelete(Long userId, PetEntity pet) {
        // 仅标记宠物，关联记录保留；同毫秒重复删除撞唯一键时只重试一次。
        pet.setDeletedAt(System.currentTimeMillis());
        pet.setUpdater(userId);
        try {
            petDao.updateById(pet);
        } catch (DuplicateKeyException e) {
            pet.setDeletedAt(Math.max(System.currentTimeMillis(), pet.getDeletedAt() + 1));
            petDao.updateById(pet);
        }
    }

    /** 锁定用户行：各领养渠道共享同一用户级串行化。 */
    public void lockUser(Long userId) {
        // 同原型唯一键不足以约束跨原型的渠道互斥，按 sys_user.id 串行化领养写入。
        petDao.lockAdoptionUser(userId);
    }

    /** 当前读锁定账号下所有未删除宠物；调用前必须已取得用户行锁。 */
    public List<PetEntity> activeForUpdate(Long userId) {
        // 用户锁可能在事务已建立快照之后获得，必须当前读，才能看见等待期间提交的宠物。
        return petDao.selectList(active(userId).last("FOR UPDATE"));
    }

    private PetEntity insertEgg(Long userId, String prototype, String source, Integer eggNo) {
        Date now = new Date();
        PetEntity pet = new PetEntity();
        pet.setUserId(userId);
        pet.setPrototype(prototype);
        pet.setSource(source);
        pet.setEggNo(eggNo);
        pet.setHatchStatus("EGG");
        pet.setHatchStartTime(now);
        pet.setExpectedHatchTime(new Date(now.getTime() + HATCH_DURATION_MS));
        pet.setAcceleratedMinutes(0);
        pet.setCreator(userId);
        try {
            petDao.insert(pet);
        } catch (DuplicateKeyException e) {
            // 唯一索引继续兜底非本 module 写入或预检查后的竞态。
            throw new RenException(ErrorCode.PET_ALREADY_EXISTS, e);
        }
        return pet;
    }

    private QueryWrapper<PetEntity> active(Long userId) {
        return new QueryWrapper<PetEntity>().eq("user_id", userId).eq("deleted_at", 0);
    }

    private void validate(Long userId, String prototype) {
        if (userId == null) {
            throw new RenException(ErrorCode.USER_NOT_LOGIN);
        }
        if (!"锦鲤".equals(prototype) && !"玉兔".equals(prototype)) {
            throw new RenException(ErrorCode.PDC_NFC_INVALID_PROTOTYPE);
        }
    }
}
