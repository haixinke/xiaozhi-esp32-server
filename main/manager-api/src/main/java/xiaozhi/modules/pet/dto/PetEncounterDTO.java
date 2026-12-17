package xiaozhi.modules.pet.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 免费领取/重逢时提交的相遇信息（仅白名单字段，客户端提交前裁剪）。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
@Schema(description = "相遇信息请求")
public class PetEncounterDTO {

    @Schema(description = "第一份礼物: music/crayon/shell/blanket", requiredMode = Schema.RequiredMode.REQUIRED)
    private String gift;

    @Schema(description = "相遇性格: 活泼/慢热/好奇/温柔", requiredMode = Schema.RequiredMode.REQUIRED)
    private String trait;

    @Schema(description = "暗号节拍(毫秒偏移数组)，可省略，最多 8 拍、末值不超过 6000")
    private List<Object> beats;
}
