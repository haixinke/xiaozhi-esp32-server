package xiaozhi.modules.pet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** 可参与重逢的资格凭证；客户端只展示，不作为单独授权凭证。 */
@Data
@Schema(description = "重逢资格")
public class PetReunionOfferVO {

    @Schema(description = "服务端可验证的稳定不透明标识")
    private String offerId;

    @Schema(description = "固定为 virtual")
    private String kind;

    @Schema(description = "原免费宠物ID")
    private String petId;

    @Schema(description = "可参与时证号为空")
    private String cardNo;
}
