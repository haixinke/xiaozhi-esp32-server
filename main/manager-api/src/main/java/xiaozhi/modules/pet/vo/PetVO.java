package xiaozhi.modules.pet.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.util.Date;
import java.util.List;

@Data
@Schema(description = "宠物视图对象")
public class PetVO {

    @Schema(description = "ID")
    private String id;

    @Schema(description = "归属用户ID")
    private Long userId;

    @Schema(description = "关联设备ID")
    private String deviceId;

    @Schema(description = "关联智能体ID")
    private String agentId;

    @Schema(description = "昵称")
    private String nickname;

    @Schema(description = "出生日期时间")
    private Date birthDate;

    @Schema(description = "八字")
    private String bazi;

    @Schema(description = "五行")
    private String wuxing;

    @Schema(description = "星座英文编码")
    private String zodiac;

    @Schema(description = "MBTI人格")
    private String mbti;

    @Schema(description = "性格描述")
    private String personality;

    @Schema(description = "今日心情")
    private String todayMood;

    @Schema(description = "孵化状态: EGG-孵化中, HATCHED-已破壳")
    private String hatchStatus;

    @Schema(description = "孵化开始时间")
    private Date hatchStartTime;

    @Schema(description = "预计破壳时间")
    private Date expectedHatchTime;

    @Schema(description = "实际破壳时间(分享卡片生日)")
    private Date hatchedAt;

    @Schema(description = "累计已加速孵化时长(分钟)")
    private Integer acceleratedMinutes;

    @Schema(description = "IP形象照片/头像URL")
    private String avatarUrl;

    @Schema(description = "收藏卡列表")
    private List<CollectionCardVO> collectionCards;

    @Schema(description = "场景图URL")
    private String sceneUrl;

    @Schema(description = "IP形象原型(锦鲤/玉兔等)")
    private String prototype;

    @Schema(description = "创建来源: FREE(免费领取)/NFC(NFC触碰领取)/DEVICE_BIRTH(设备出生)，历史 INVITE_CODE 行已迁移为 FREE")
    private String source;

    @Schema(description = "NFC蛋宝宝领取编号(全局唯一,仅NFC成功领取时分配; 免费/设备出生/历史记录为空)")
    private Integer eggNo;

    @Schema(description = "性别: MALE/FEMALE/OTHER")
    private String gender;

    @Schema(description = "血型")
    private String bloodType;

    @Schema(description = "性格简介(20字以内,卡片展示用)")
    private String personalityBrief;

    @Schema(description = "今日心情对应日期")
    private LocalDate todayMoodDate;

    @Schema(description = "今日心情一句话")
    private String todayMoodSentence;

    @Schema(description = "连续陪伴天数（用户级，按小纸条打开记录现算，中断从1重计，断档当天显示昨天的数）")
    private Integer companionDays;

    @Schema(description = "创建时间")
    private Date createDate;

    @Schema(description = "蛋图资源标识 egg-0..egg-6；配置缺失或无法解析时为空")
    private String eggAssetKey;

    @Schema(description = "相遇信息；无相遇记录的存量宠物为 null")
    private PetEncounterVO encounter;

    @Schema(description = "是否开放自然课合影：开关开启、本人未删除的 FREE/NFC 孵化中宠物且蛋图可用时为 true")
    private boolean naturalLessonEnabled;
}
