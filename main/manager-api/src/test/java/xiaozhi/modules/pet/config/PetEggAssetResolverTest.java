package xiaozhi.modules.pet.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("PetEggAssetResolver 蛋图资源解析")
class PetEggAssetResolverTest {

    private static PetEggAssetsProperties fullProperties() {
        PetEggAssetsProperties properties = new PetEggAssetsProperties();
        Map<String, String> assets = new LinkedHashMap<>();
        for (int i = 0; i <= 6; i++) {
            assets.put("egg-" + i, "https://oss.eggbabe.com/egg-assets/v1/egg-" + i + ".png");
        }
        properties.setEggAssets(assets);
        return properties;
    }

    @Test
    @DisplayName("七种外观按 egg-0..egg-6 映射到版本化 OSS URL")
    void allSevenEggAssetsMapped() {
        PetEggAssetResolver resolver = new PetEggAssetResolver(fullProperties());
        for (int i = 0; i <= 6; i++) {
            assertThat(resolver.urlForKey("egg-" + i))
                    .isEqualTo("https://oss.eggbabe.com/egg-assets/v1/egg-" + i + ".png");
            assertThat(resolver.assetKeyForIndex(i)).isEqualTo("egg-" + i);
            assertThat(resolver.hasAsset("egg-" + i)).isTrue();
        }
        // 0 为有效选择
        assertThat(resolver.isValidEggIndex(0)).isTrue();
        assertThat(resolver.isValidEggIndex(6)).isTrue();
        assertThat(resolver.isValidEggIndex(-1)).isFalse();
        assertThat(resolver.isValidEggIndex(7)).isFalse();
        assertThat(resolver.isValidEggIndex(null)).isFalse();
    }

    @Test
    @DisplayName("配置缺失时资源标识为空，不确定性回退")
    void missingConfigReturnsEmpty() {
        PetEggAssetResolver emptyResolver = new PetEggAssetResolver(new PetEggAssetsProperties());
        assertThat(emptyResolver.urlForKey("egg-0")).isNull();
        assertThat(emptyResolver.assetKeyForIndex(0)).isNull();
        assertThat(emptyResolver.assetKeyForPrototype("锦鲤")).isNull();
        assertThat(emptyResolver.resolveKey("锦鲤", null)).isNull();

        PetEggAssetsProperties partial = new PetEggAssetsProperties();
        partial.setEggAssets(Map.of("egg-0", "  ", "egg-1", "https://oss.eggbabe.com/egg-assets/v1/egg-1.png"));
        PetEggAssetResolver resolver = new PetEggAssetResolver(partial);
        assertThat(resolver.urlForKey("egg-0")).isNull();
        assertThat(resolver.assetKeyForIndex(0)).isNull();
        assertThat(resolver.urlForKey("egg-1")).isEqualTo("https://oss.eggbabe.com/egg-assets/v1/egg-1.png");
    }

    @Test
    @DisplayName("无相遇记录的存量蛋按原型默认图解析：锦鲤 egg-0，玉兔 egg-1")
    void legacyPetUsesPrototypeDefault() {
        PetEggAssetResolver resolver = new PetEggAssetResolver(fullProperties());
        assertThat(resolver.resolveKey("锦鲤", null)).isEqualTo("egg-0");
        assertThat(resolver.resolveKey("玉兔", null)).isEqualTo("egg-1");
        assertThat(resolver.resolveKey("龙", null)).isNull();
    }

    @Test
    @DisplayName("有相遇记录时按记录中的选定编号解析，不用原型默认图覆盖")
    void encounterOverridesPrototypeDefault() {
        PetEggAssetResolver resolver = new PetEggAssetResolver(fullProperties());
        xiaozhi.modules.pet.vo.PetEncounterVO encounter = new xiaozhi.modules.pet.vo.PetEncounterVO();
        encounter.setEggIndex(6);
        assertThat(resolver.resolveKey("锦鲤", encounter)).isEqualTo("egg-6");
        encounter.setEggIndex(0);
        assertThat(resolver.resolveKey("玉兔", encounter)).isEqualTo("egg-0");
    }
}
