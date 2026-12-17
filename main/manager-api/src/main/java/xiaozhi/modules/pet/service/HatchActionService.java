package xiaozhi.modules.pet.service;

import xiaozhi.modules.pet.dto.HatchActionDTO;
import xiaozhi.modules.pet.vo.HatchActionVO;
import xiaozhi.modules.pet.vo.HatchActionResultVO;

import java.util.List;

public interface HatchActionService {

    /**
     * 记录一次孵化修炼动作。
     * 幂等：一次性动作每宠一次；每日动作每宠每天一次。命中幂等则不更新宠物、不插入明细。
     * 从领养起自然孵化 5 天。每日前两项日常任务各加速 7 小时，所有奖励累计最多 60 小时。
     * 达到上限后仍记录首次完成的动作，返回实际加速分钟数。
     */
    HatchActionResultVO recordHatchAction(Long userId, String petId, HatchActionDTO dto);

    /**
     * 查询某宠物的修炼动作记录(按创建时间倒序)。
     */
    List<HatchActionVO> listByPetId(Long userId, String petId);
}
