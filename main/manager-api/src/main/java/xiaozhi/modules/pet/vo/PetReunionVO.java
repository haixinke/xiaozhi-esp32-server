package xiaozhi.modules.pet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** 重逢资格与证号查询结果。 */
@Data
@Schema(description = "重逢资格与饲养员证查询结果")
public class PetReunionVO {

    @Schema(description = "可参与时的资格信息；不可参与或已核销时为空")
    private PetReunionOfferVO offer;

    @Schema(description = "已核销后的永久证号；未核销时为空")
    private String cardNo;

    @Schema(description = "已核销的新宠物ID，仅新宠物仍可见时返回")
    private String newPetId;
}
