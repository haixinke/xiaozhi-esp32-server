package xiaozhi.modules.pet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** 重逢核销结果：永久证号与当前新宠物快照。 */
@Data
@Schema(description = "重逢核销结果")
public class PetReunionRedeemVO {

    @Schema(description = "天使饲养员证号，最少六位十进制字符串")
    private String cardNo;

    @Schema(description = "新宠物当前快照；已删除或被替换时重放返回不可用错误")
    private PetVO pet;
}
