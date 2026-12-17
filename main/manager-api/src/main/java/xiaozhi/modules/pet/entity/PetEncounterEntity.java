package xiaozhi.modules.pet.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Date;

/**
 * 蛋宝宝相遇记录：保存免费领取或重逢时选择的蛋外观、礼物、性格与节拍。
 * 每只宠物最多一条，与建蛋同事务写入。
 */
@Data
@EqualsAndHashCode(callSuper = false)
@TableName("ai_pet_encounter")
@Schema(description = "蛋宝宝相遇记录")
public class PetEncounterEntity {

    @TableId(type = IdType.AUTO)
    @Schema(description = "ID")
    private Long id;

    @Schema(description = "归属用户ID")
    private Long userId;

    @Schema(description = "关联宠物ID(每只宠物唯一)")
    private String petId;

    @Schema(description = "选蛋编号 0-6")
    private Integer eggIndex;

    @Schema(description = "蛋图资源标识 egg-0..egg-6")
    private String eggAssetKey;

    @Schema(description = "第一份礼物: music/crayon/shell/blanket")
    private String giftType;

    @Schema(description = "相遇性格: 活泼/慢热/好奇/温柔")
    private String trait;

    @Schema(description = "受限节拍 JSON 数组")
    private String beats;

    @Schema(description = "相遇时间")
    private Date metAt;

    @Schema(description = "是否已签章")
    private Boolean collected;

    @Schema(description = "创建者")
    @TableField(fill = FieldFill.INSERT)
    private Long creator;

    @Schema(description = "创建时间")
    @TableField(fill = FieldFill.INSERT)
    private Date createDate;
}
