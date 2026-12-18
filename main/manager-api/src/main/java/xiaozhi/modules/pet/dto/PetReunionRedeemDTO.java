package xiaozhi.modules.pet.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 重逢核销请求。仅接受服务端签发的资格标识、选蛋编号与白名单相遇字段，
 * 不接受客户端指定替换目标、来源或原型。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
@Schema(description = "重逢核销请求")
public class PetReunionRedeemDTO {

    @Schema(description = "服务端签发的资格标识", requiredMode = Schema.RequiredMode.REQUIRED)
    private String offerId;

    @Schema(description = "选蛋编号 0-6，0 为有效选择", requiredMode = Schema.RequiredMode.REQUIRED)
    private Integer index;

    @Schema(description = "相遇信息（仅白名单 gift/trait/beats）", requiredMode = Schema.RequiredMode.REQUIRED)
    private PetEncounterDTO encounter;
}
