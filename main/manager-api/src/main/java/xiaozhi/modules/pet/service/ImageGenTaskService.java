package xiaozhi.modules.pet.service;

import java.time.Duration;

import xiaozhi.modules.pet.vo.ImageGenGalleryVO;
import xiaozhi.modules.pet.vo.ImageGenTaskVO;
import xiaozhi.modules.wechat.service.MediaCheckResult;

/**
 * AI生图任务服务。
 *
 * <p>编排"用户照片 + IP参考图 + 预置文案 → Seedream 合成图"的异步任务：
 * 创建（含照片审核提交）、查询、微信内容审核回调推进、超时清理。
 * 状态机见 {@link xiaozhi.modules.pet.constant.ImageGenTaskStatus}。
 */
public interface ImageGenTaskService {

    /** 当前账号的临时写真评测权限和微信审核均已开启。 */
    boolean evaluationActive(Long userId);

    /** 是否跳过了微信内容审核（本地调试）。 */
    boolean isSkipMediaCheck();

    /**
     * 创建生图任务：校验登录/场景/宠物归属/照片URL/幂等/配额，按账号串行落库 PENDING 预占，
     * 事务外提交照片内容审核并绑定 trace_id。
     *
     * @param userId    当前用户ID
     * @param petId     目标宠物ID（必须属于该用户且未删除，否则 PET_NOT_FOUND）
     * @param photoUrl  用户照片 OSS URL（必须是当前账号 ai-gen 上传目录下的上传文件）
     * @param scene     场景编码，空按普通写真 portrait 处理；未知或未开放场景抛 10234
     * @param requestId 幂等请求标识（UUID，可空）；同账号重复提交且内容一致时返回原任务
     * @return 任务视图（含 taskId/status/scene）
     */
    ImageGenTaskVO createTask(Long userId, String petId, String photoUrl, String scene, String requestId);

    /**
     * 查询任务（仅限本人任务，且对应宠物仍可见；宠物已删除按任务不存在处理）。
     */
    ImageGenTaskVO getTask(Long userId, Long taskId);

    /**
     * 分页查询指定宠物的写真集：只含 SUCCEEDED 任务，按天分组倒序（最新日期在顶），
     * 分页单位是"天"（一页 N 天，每天内嵌当日全部写真，按生成时间倒序）。
     * 无写真的日期不产生节点。写真正主是宠物（多宠物隔离），宠物必须属于该用户且未删除。
     *
     * @param userId 当前用户ID
     * @param petId  目标宠物ID（越权/不存在/已删除抛 PET_NOT_FOUND）
     * @param page   页码（从1开始，小于1收敛为1）
     * @param limit  每页天数（1~50，超出收敛）
     * @return 按天分组的写真集视图
     */
    ImageGenGalleryVO gallery(Long userId, String petId, int page, int limit);

    /**
     * 处理微信 mediaCheckAsync 审核结果推送。
     *
     * <p>按 traceId 路由：命中 photo_trace_id 走照片审核结论（通过→RUNNING 并触发生成），
     * 命中 result_trace_id 走结果图审核结论（通过→SUCCEEDED 且计入配额）。
     * 回调先于 trace_id 落库到达时暂存，绑定后补处理；幂等：重复推送或状态已迁移时跳过。
     *
     * @param traceId 微信审核 trace_id
     * @param result  审核结论或技术异常
     */
    void handleMediaCheckResult(String traceId, MediaCheckResult result);

    /**
     * 清理超时未到终态的任务（PENDING/RUNNING/REVIEWING 且创建时间早于 cutoff），置 FAILED 并释放预占。
     *
     * @param maxAge 任务最大存活时长（如 24h）
     * @return 被清理的任务数
     */
    int cleanupStaleTasks(Duration maxAge);
}
