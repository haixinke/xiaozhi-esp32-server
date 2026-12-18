package xiaozhi.modules.pet.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 七种蛋图外观素材配置：egg-0 至 egg-6 映射到受控、可供模型读取的版本化 URL。
 * 配置缺失或对应键为空时解析结果为空，不进行臆测回退。
 */
@Data
@Component
@ConfigurationProperties(prefix = "pet")
public class PetEggAssetsProperties {

    /** 蛋图标识到素材 URL 的映射，键为 egg-0..egg-6 */
    private Map<String, String> eggAssets = new LinkedHashMap<>();
}
