package xiaozhi.modules.pet.service;

import xiaozhi.modules.pet.dto.PetReunionRedeemDTO;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.entity.PetReunionEntity;
import xiaozhi.modules.pet.vo.PetReunionRedeemVO;
import xiaozhi.modules.pet.vo.PetReunionVO;

/** 免费宠物重逢资格、资格标识复验、核销与证号读取（领养模块承担加锁、名额与建蛋）。 */
public interface PetReunionService {

    /**
     * 只读查询账号的重逢资格与已核销证号。不刷新心情、不调用 LLM、不写库。
     *
     * @param userId 登录账号ID
     * @return 可参与时带 offer；已核销时带 cardNo 和可见的 newPetId；否则均为空
     */
    PetReunionVO getReunion(Long userId);

    /**
     * 核销重逢资格并返回永久证号与新宠物当前快照。
     * 单事务内加锁、复验资格、替换原免费宠物、写相遇与核销记录；任何失败整笔回滚。
     * 同账号同资格同规范化指纹重放返回同一证号及新宠物当前快照。
     *
     * @param userId 登录账号ID
     * @param dto    重生核销请求
     * @return 证号与新宠物快照
     */
    PetReunionRedeemVO redeem(Long userId, PetReunionRedeemDTO dto);

    /**
     * 复验 offerId 签名及其与当前账号、配置截止时间的绑定关系。
     * 校验失败抛 {@code REUNION_OFFER_INVALID}；不单独作为授权凭证，核销时必须重新校验资格。
     *
     * @param userId  登录账号ID
     * @param offerId 客户端提交的资格标识
     * @return 已复验的资格绑定信息
     */
    ReunionOffer verifyOfferId(Long userId, String offerId);

    /** 读取账号的核销记录；未核销返回 null。 */
    PetReunionEntity findRedeemed(Long userId);

    /**
     * 按当前配置与账号活跃宠物判定原宠物是否具备重逢资格。
     * 开关关闭、截止时间非法、无宠、多宠、非 FREE 或未破壳、创建时间不早于截止时间时返回 null。
     * 供只读查询与后续核销事务在锁后复验复用。
     */
    PetEntity findEligibleOriginalPet(Long userId);

    /** 由核销记录自增主键生成最少六位、不截断、不回收的证号字符串。 */
    String keeperNoFor(Long reunionId);

    /** 复验通过的资格绑定：账号、原宠物和活动截止时间。 */
    record ReunionOffer(Long userId, String petId, java.time.Instant cutoff, String offerId) {
    }
}
