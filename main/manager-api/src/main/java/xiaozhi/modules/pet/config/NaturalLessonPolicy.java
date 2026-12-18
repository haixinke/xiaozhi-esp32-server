package xiaozhi.modules.pet.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import xiaozhi.modules.pet.entity.PetEntity;

/**
 * 自然课合影能力判定：开关、宠物状态、来源与蛋图素材同时满足才开放。
 *
 * <p>开关 {@code pet.image-gen.natural-lesson-enabled} 默认关闭；关闭后不再新建自然课任务，
 * 已受理的任务仍可查询、审核与展示。宠物须为本人未删除、孵化中（EGG）且来源为 FREE 或 NFC，
 * 并能解析到受控蛋图素材；任一条件不满足即隐藏入口并拒绝新请求。
 */
@Component
public class NaturalLessonPolicy {

    private static final String HATCH_STATUS_EGG = "EGG";
    private static final String SOURCE_FREE = "FREE";
    private static final String SOURCE_NFC = "NFC";

    private final boolean enabled;

    public NaturalLessonPolicy(@Value("${pet.image-gen.natural-lesson-enabled:false}") boolean enabled) {
        this.enabled = enabled;
    }

    /** 功能开关是否开启（仅影响新任务入口，不影响已受理任务恢复）。 */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 宠物本身是否满足自然课合影条件（不看开关）：未删除、孵化中、来源 FREE/NFC 且蛋图素材可用。
     */
    public boolean isEligible(PetEntity pet, String eggAssetKey) {
        if (pet == null || pet.isDeleted()) {
            return false;
        }
        if (!HATCH_STATUS_EGG.equals(pet.getHatchStatus())) {
            return false;
        }
        String source = pet.getSource();
        if (!SOURCE_FREE.equals(source) && !SOURCE_NFC.equals(source)) {
            return false;
        }
        return StringUtils.hasText(eggAssetKey);
    }

    /** 对外能力：开关开启且宠物满足条件。 */
    public boolean canGenerate(PetEntity pet, String eggAssetKey) {
        return enabled && isEligible(pet, eggAssetKey);
    }
}
