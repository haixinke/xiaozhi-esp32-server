package xiaozhi.modules.pet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;
import java.util.List;

/**
 * 宠物相遇回读视图：只回给宠物所属用户，不含内部字段。
 */
@Data
@Schema(description = "宠物相遇信息")
public class PetEncounterVO {

    @Schema(description = "选蛋编号 0-6")
    private Integer eggIndex;

    @Schema(description = "第一份礼物: music/crayon/shell/blanket")
    private String gift;

    @Schema(description = "相遇性格: 活泼/慢热/好奇/温柔")
    private String trait;

    @Schema(description = "暗号节拍(毫秒偏移数组)")
    private List<Integer> beats;

    @Schema(description = "相遇时间")
    private Date metAt;

    @Schema(description = "是否已签章")
    private Boolean collected;

    @Schema(description = "认领时首次起名昵称，缺少起名动作时为空字符串")
    private String nickname;

    @Schema(description = "该次重逢对应的天使饲养员编号，普通领取为空")
    private String cardNo;
}
