package xiaozhi.modules.pet.service;

import xiaozhi.modules.pet.dto.PetEncounterDTO;
import xiaozhi.modules.pet.entity.PetEncounterEntity;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.vo.PetVO;

import java.util.List;

/**
 * 宠物相遇记录：参数校验、同事务落库与列表/详情批量回读。
 */
public interface PetEncounterService {

    /**
     * 校验选蛋编号与相遇参数。两者同时省略返回 null（旧版免费领取）；
     * 只传其一或任一字段不合法抛 {@code PET_ENCOUNTER_INVALID}。
     */
    PetEncounterRequest validate(Integer eggIndex, PetEncounterDTO encounter);

    /** 与建蛋同事务写入相遇记录，签章完成标记 collected=true，metAt 使用服务端时间。 */
    PetEncounterEntity save(Long userId, String petId, PetEncounterRequest request);

    /**
     * 为宠物及其 VO 批量补充 eggAssetKey 与可空 encounter。
     * 调用方保证 pets 与 vos 顺序一致且均属于 userId。
     */
    void enrich(Long userId, List<PetEntity> pets, List<PetVO> vos);

    /**
     * 解析单只宠物当前蛋图资源标识（有相遇记录按选蛋编号，无记录按原型默认图）；
     * 配置缺失或无法解析时返回 null。
     */
    String resolveEggAssetKey(PetEntity pet);

    /**
     * 解析单只宠物当前蛋图素材 URL（受控、可供模型读取）；缺失时返回 null。
     */
    String resolveEggAssetUrl(PetEntity pet);
}
