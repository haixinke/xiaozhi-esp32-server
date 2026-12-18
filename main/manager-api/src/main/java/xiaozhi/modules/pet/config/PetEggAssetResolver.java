package xiaozhi.modules.pet.config;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.vo.PetEncounterVO;

import java.util.Map;

/**
 * 宠物蛋图资源解析：统一处理七种外观、NFC 蛋与无相遇记录存量蛋的蛋图标识。
 *
 * <p>解析规则：
 * <ul>
 *     <li>有相遇记录（免费领取/重逢）：按相遇记录的 eggIndex 解析 egg-N；不反推历史选择。</li>
 *     <li>无相遇记录（NFC 实体蛋、设备出生或存量旧蛋）：按原型默认蛋图，锦鲤 -> egg-0，玉兔 -> egg-1。</li>
 *     <li>配置缺失或对应素材为空时返回 null，调用方据此关闭依赖蛋图的能力（如自然课合影）。</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class PetEggAssetResolver {

    public static final int MIN_EGG_INDEX = 0;
    public static final int MAX_EGG_INDEX = 6;
    public static final String KOI_PROTOTYPE = "锦鲤";
    public static final String RABBIT_PROTOTYPE = "玉兔";
    public static final String KOI_DEFAULT_KEY = "egg-0";
    public static final String RABBIT_DEFAULT_KEY = "egg-1";

    private final PetEggAssetsProperties properties;

    /** 选蛋编号是否在 0..6 范围内（0 为有效选择）。 */
    public boolean isValidEggIndex(Integer eggIndex) {
        return eggIndex != null && eggIndex >= MIN_EGG_INDEX && eggIndex <= MAX_EGG_INDEX;
    }

    /** 选蛋编号到资源标识的固定映射，不检查配置是否存在。 */
    public String keyForIndex(int eggIndex) {
        return "egg-" + eggIndex;
    }

    /** 按资源标识读取配置 URL；缺失或空白返回 null。 */
    public String urlForKey(String eggAssetKey) {
        if (!StringUtils.hasText(eggAssetKey)) {
            return null;
        }
        Map<String, String> assets = properties.getEggAssets();
        if (assets == null) {
            return null;
        }
        String url = assets.get(eggAssetKey);
        return StringUtils.hasText(url) ? url.trim() : null;
    }

    /** 资源是否可用（配置中存在非空 URL）。 */
    public boolean hasAsset(String eggAssetKey) {
        return urlForKey(eggAssetKey) != null;
    }

    /** 按选蛋编号解析可用资源标识；编号非法或配置缺失返回 null。 */
    public String assetKeyForIndex(Integer eggIndex) {
        if (!isValidEggIndex(eggIndex)) {
            return null;
        }
        String key = keyForIndex(eggIndex);
        return hasAsset(key) ? key : null;
    }

    /** 无相遇记录时的原型默认蛋图：锦鲤 -> egg-0，玉兔 -> egg-1；配置缺失返回 null。 */
    public String assetKeyForPrototype(String prototype) {
        if (KOI_PROTOTYPE.equals(prototype)) {
            return hasAsset(KOI_DEFAULT_KEY) ? KOI_DEFAULT_KEY : null;
        }
        if (RABBIT_PROTOTYPE.equals(prototype)) {
            return hasAsset(RABBIT_DEFAULT_KEY) ? RABBIT_DEFAULT_KEY : null;
        }
        return null;
    }

    /**
     * 解析宠物蛋图资源标识：有相遇记录时只按相遇记录选蛋编号，不用原型默认图代替；
     * 无相遇记录时按原型默认蛋图解析。
     */
    public String resolveKey(String prototype, PetEncounterVO encounter) {
        if (encounter != null) {
            return assetKeyForIndex(encounter.getEggIndex());
        }
        return assetKeyForPrototype(prototype);
    }

    /** 解析宠物蛋图资源标识的便捷重载。 */
    public String resolveKey(PetEntity pet, PetEncounterVO encounter) {
        return resolveKey(pet == null ? null : pet.getPrototype(), encounter);
    }
}
