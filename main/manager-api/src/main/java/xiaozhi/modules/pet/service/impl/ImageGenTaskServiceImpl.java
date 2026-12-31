package xiaozhi.modules.pet.service.impl;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;

import lombok.extern.slf4j.Slf4j;
import xiaozhi.common.config.AliyunOssProperties;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.service.impl.BaseServiceImpl;
import xiaozhi.common.upload.UploadScene;
import xiaozhi.common.utils.DateUtils;
import xiaozhi.modules.pet.config.ImageGenEvalPolicy;
import xiaozhi.modules.pet.config.NaturalLessonPolicy;
import xiaozhi.modules.pet.config.PetEggAssetResolver;
import xiaozhi.modules.pet.constant.ImageGenFailure;
import xiaozhi.modules.pet.constant.ImageGenScene;
import xiaozhi.modules.pet.constant.ImageGenTaskStatus;
import xiaozhi.modules.pet.dao.ImageGenTaskDao;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.entity.ImageGenTaskEntity;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.service.ImageGenTaskService;
import xiaozhi.modules.pet.service.PetEncounterService;
import xiaozhi.modules.pet.vo.ImageGenGalleryVO;
import xiaozhi.modules.pet.vo.ImageGenTaskVO;
import xiaozhi.modules.wechat.dao.WechatUserDao;
import xiaozhi.modules.wechat.entity.WechatUserEntity;
import xiaozhi.modules.wechat.service.MediaCheckException;
import xiaozhi.modules.wechat.service.MediaCheckResult;
import xiaozhi.modules.wechat.service.WechatMediaCheckService;

/**
 * AI生图任务服务实现。
 *
 * <p>配额与幂等口径：每日配额按账号与 Asia/Shanghai 创建日计算，跨场景、跨宠物共享；
 * 成功且 counted=1 的任务与三个处理中状态（PENDING/RUNNING/REVIEWING）各占一个名额，
 * 失败不占用，跨日完成仍归创建日。创建时用短事务按账号串行化，锁内不调用微信、OSS 或模型。
 */
@Slf4j
@Service
public class ImageGenTaskServiceImpl extends BaseServiceImpl<ImageGenTaskDao, ImageGenTaskEntity>
        implements ImageGenTaskService {

    private static final String PROTOTYPE_KOI = "锦鲤";
    private static final String PROTOTYPE_RABBIT = "玉兔";

    /** IP 参考图（按原型固定单图，与头像池是两套用途，见 CONTEXT.md「IP 参考图」） */
    private static final Map<String, String> IP_REFERENCE_IMAGE = Map.of(
            PROTOTYPE_KOI, "https://oss.eggbabe.com/default-ip/fish/fish-icon.png",
            PROTOTYPE_RABBIT, "https://oss.eggbabe.com/default-ip/rabbit/rabbit-icon.png");

    private static final String DEFAULT_OSS_PUBLIC_URL = "https://oss.eggbabe.com";

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 写真集每页天数上限，防止一次拉取过多日期节点 */
    private static final int GALLERY_MAX_LIMIT = 50;

    /** 幂等请求标识：UUID 格式（大小写十六进制与连字符） */
    private static final Pattern REQUEST_ID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    /** 上传文件标识：32 位十六进制（fastSimpleUUID），结果图回填为纯数字 taskId，天然不匹配 */
    private static final String UPLOAD_FILE_ID = "[0-9a-f]{32}";

    /** 允许的照片扩展名 */
    private static final String UPLOAD_EXTENSIONS = "(?:png|jpg|webp)";

    private static final String QUOTA_EXHAUSTED_MESSAGE = "今日生成次数已用完，明天再来吧";
    private static final String QUOTA_PROCESSING_MESSAGE = "有照片正在生成或审核中，请稍后再试";

    private final PetDao petDao;
    private final WechatUserDao wechatUserDao;
    private final WechatMediaCheckService mediaCheckService;
    private final AliyunOssProperties ossProperties;
    private final ImageGenExecutor imageGenExecutor;
    private final ImageGenCallbackCache callbackCache;
    private final ImageGenEvalPolicy evalPolicy;
    private final NaturalLessonPolicy naturalLessonPolicy;
    private final PetEncounterService petEncounterService;
    private final PetEggAssetResolver eggAssetResolver;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    /** 每日配额上限（成功与处理中任务合计），默认 3 */
    @Value("${pet.image-gen.daily-limit:3}")
    private int dailyLimit;

    /** 跳过微信内容审核：仅限本地调试（审核回调打不到本地），生产必须为 false */
    @Value("${pet.image-gen.skip-media-check:false}")
    private boolean skipMediaCheck;

    public ImageGenTaskServiceImpl(PetDao petDao,
            WechatUserDao wechatUserDao,
            WechatMediaCheckService mediaCheckService,
            AliyunOssProperties ossProperties,
            ImageGenExecutor imageGenExecutor,
            ImageGenCallbackCache callbackCache,
            ImageGenEvalPolicy evalPolicy,
            NaturalLessonPolicy naturalLessonPolicy,
            PetEncounterService petEncounterService,
            PetEggAssetResolver eggAssetResolver,
            PlatformTransactionManager transactionManager,
            @Qualifier("dailyNoteClock") Clock clock) {
        this.petDao = petDao;
        this.wechatUserDao = wechatUserDao;
        this.mediaCheckService = mediaCheckService;
        this.ossProperties = ossProperties;
        this.imageGenExecutor = imageGenExecutor;
        this.callbackCache = callbackCache;
        this.evalPolicy = evalPolicy;
        this.naturalLessonPolicy = naturalLessonPolicy;
        this.petEncounterService = petEncounterService;
        this.eggAssetResolver = eggAssetResolver;
        this.clock = clock.withZone(ZONE);
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        // 账号行锁后需读取最新已提交状态复查幂等与额度，避免可重复读快照滞后
        this.transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public boolean evaluationActive(Long userId) {
        return userId != null && evalPolicy.active(userId, clock.instant(), skipMediaCheck);
    }

    @Override
    public boolean isSkipMediaCheck() {
        return skipMediaCheck;
    }

    @Override
    public ImageGenTaskVO createTask(Long userId, String petId, String photoUrl, String sceneCode, String requestId) {
        if (userId == null) {
            throw new RenException(ErrorCode.USER_NOT_LOGIN);
        }
        ImageGenScene scene = resolveScene(sceneCode);
        String normalizedPhotoUrl = validatePhotoUrl(userId, photoUrl);
        String normalizedRequestId = normalizeRequestId(requestId);
        // 自然课必须携带 UUID 请求标识：缺失与格式非法都按参数校验失败处理
        if (scene == ImageGenScene.NATURAL_LESSON && normalizedRequestId == null) {
            throw new RenException(ErrorCode.PARAM_VALIDATE_FAILED, "自然课合影缺少请求标识");
        }

        // 短事务：账号锁串行化幂等与额度复查，事务内不调用微信、OSS 或模型
        CreateResult result = transactionTemplate.execute(status -> createTaskInTransaction(
                userId, petId, scene, normalizedPhotoUrl, normalizedRequestId));
        if (result == null) {
            throw new IllegalStateException("AI生图任务创建事务未返回结果");
        }
        if (!result.created()) {
            return toVO(result.task());
        }

        ImageGenTaskEntity task = result.task();
        if (skipMediaCheck) {
            // 本地调试旁路：跳过照片审核直接进生成（openid 与 trace_id 均不需要）
            log.warn("AI生图跳过内容审核（仅限本地调试）taskId={}", task.getId());
            imageGenExecutor.generateAsync(task.getId());
            return toVO(task);
        }

        // 审核提交在账号锁外：先落库 PENDING 预占，拿到 trace_id 后立即绑定，失败置 FAILED 释放预占
        String traceId;
        try {
            traceId = mediaCheckService.mediaCheckAsync(normalizedPhotoUrl, openidOf(userId));
        } catch (RuntimeException e) {
            ImageGenTaskTransitions.failPending(baseDao, task.getId(),
                    ImageGenTaskTransitions.CHECK_SUBMIT_FAIL_REASON, MediaCheckException.classify(e));
            log.warn("AI生图照片审核提交失败，任务置失败释放预占 taskId={}", task.getId());
            if (e instanceof RenException re && re.getCode() == ErrorCode.IMAGE_GEN_CHECK_SUBMIT_FAILED) {
                throw e;
            }
            throw new RenException(ErrorCode.IMAGE_GEN_CHECK_SUBMIT_FAILED);
        }

        bindPhotoTraceId(task, traceId);
        // 回调早于 trace_id 落库时已在缓存暂存，绑定后立即补处理并通过最新状态返回
        MediaCheckResult early = callbackCache.poll(traceId);
        if (early != null) {
            handlePhotoCheckResult(task.getId(), early);
            ImageGenTaskEntity latest = baseDao.selectById(task.getId());
            if (latest != null) {
                return toVO(latest);
            }
        }
        task.setPhotoTraceId(traceId);
        log.info("AI生图任务创建成功 taskId={}, scene={}", task.getId(), scene.getCode());
        return toVO(task);
    }

    /**
     * 事务内：按账号串行化。先校验账号归属与宠物可见性，再查幂等；
     * 一致返回原任务（即使已满额、开关关闭或宠物刚破壳），否则复查场景与额度并插入 PENDING 预占。
     */
    private CreateResult createTaskInTransaction(Long userId, String petId, ImageGenScene scene,
            String photoUrl, String requestId) {
        // 锁账号行（sys_user.id），与领养共享同一账号级串行化
        petDao.lockAdoptionUser(userId);

        // 写真正主是宠物：必须显式指定且归属当前用户、未删除；他人与已删除统一 PET_NOT_FOUND
        PetEntity pet = requireOwnedPet(userId, petId);

        if (requestId != null) {
            ImageGenTaskEntity existing = baseDao.selectOne(new QueryWrapper<ImageGenTaskEntity>()
                    .eq("user_id", userId)
                    .eq("request_id", requestId)
                    .last("limit 1"));
            if (existing != null) {
                if (!sameRequest(existing, pet.getId(), scene, photoUrl)) {
                    throw new RenException(ErrorCode.IMAGE_GEN_REQUEST_CONFLICT);
                }
                return new CreateResult(existing, false);
            }
        }

        String naturalLessonEggAssetKey = requireSceneAvailable(scene, pet);

        QuotaUsage usage = quotaUsage(userId);
        int limit = evalPolicy.limit(userId, scene, clock.instant(), skipMediaCheck, dailyLimit);
        if (usage.occupied() >= limit) {
            // 区分"处理中占满"与"今日成功次数已用完"，错误码保持 10224
            String message = usage.counted() >= limit ? QUOTA_EXHAUSTED_MESSAGE : QUOTA_PROCESSING_MESSAGE;
            RenException exception = new RenException(ErrorCode.IMAGE_GEN_QUOTA_EXCEEDED);
            exception.setMsg(message);
            throw exception;
        }

        ImageGenTaskEntity task = new ImageGenTaskEntity();
        task.setUserId(userId);
        task.setPetId(pet.getId());
        task.setScene(scene.getCode());
        task.setRequestId(requestId);
        task.setTemplateVersion(scene.getTemplateVersion());
        task.setPhotoUrl(photoUrl);
        // 自然课快照受理时已选蛋图（来自相遇记录/原型默认与受控素材映射），普通写真沿用原型 IP 参考图
        task.setIpImageUrl(scene == ImageGenScene.NATURAL_LESSON
                ? requireNaturalLessonImageUrl(naturalLessonEggAssetKey)
                : resolveIpImageUrl(pet.getPrototype()));
        // 文案占位：由 ImageGenExecutor 在生成阶段经 LLM 动态产出并落库（此处仅满足 NOT NULL 约束）
        task.setCaption("");
        task.setCounted(0);
        // 跳过审核旁路直接进入生成态；正常链路先落 PENDING，审核提交后绑定 trace_id
        task.setStatus(skipMediaCheck ? ImageGenTaskStatus.RUNNING.name() : ImageGenTaskStatus.PENDING.name());
        // 创建时间显式取业务时钟：与配额日界使用同一 Asia/Shanghai 时钟，避免 JVM 与库时区偏差把任务归错日
        task.setCreateDate(Date.from(clock.instant()));
        try {
            baseDao.insert(task);
        } catch (DuplicateKeyException e) {
            // 唯一索引兜底非本路径写入或锁策略变更后的并发：同请求标识按冲突/重放处理
            if (requestId == null) {
                throw e;
            }
            ImageGenTaskEntity race = baseDao.selectOne(new QueryWrapper<ImageGenTaskEntity>()
                    .eq("user_id", userId)
                    .eq("request_id", requestId)
                    .last("limit 1"));
            if (race != null && sameRequest(race, pet.getId(), scene, photoUrl)) {
                return new CreateResult(race, false);
            }
            throw new RenException(ErrorCode.IMAGE_GEN_REQUEST_CONFLICT);
        }
        return new CreateResult(task, true);
    }

    /** 幂等比对：宠物、场景（旧任务空场景按缺省写真）与照片地址一致才视为同一次请求。 */
    private static boolean sameRequest(ImageGenTaskEntity existing, String petId, ImageGenScene scene,
            String photoUrl) {
        String existingScene = StringUtils.isBlank(existing.getScene())
                ? ImageGenScene.DEFAULT_CODE : existing.getScene();
        return Objects.equals(existing.getPetId(), petId)
                && existingScene.equals(scene.getCode())
                && Objects.equals(existing.getPhotoUrl(), photoUrl);
    }

    private void bindPhotoTraceId(ImageGenTaskEntity task, String traceId) {
        task.setPhotoTraceId(traceId);
        baseDao.update(null, new UpdateWrapper<ImageGenTaskEntity>()
                .eq("id", task.getId())
                .set("photo_trace_id", traceId));
    }

    private ImageGenScene resolveScene(String sceneCode) {
        ImageGenScene scene = ImageGenScene.fromCode(sceneCode);
        if (scene == null) {
            throw new RenException(ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
        }
        return scene;
    }

    /**
     * 场景可用性判定（按当前宠物最新状态）：普通写真要求已破壳宠物；
     * 自然课要求开关开启、本人未删除的 FREE/NFC 孵化中宠物且蛋图素材可用，否则 10234。
     *
     * @return 自然课场景返回解析出的蛋图资源标识，供后续快照复用；其他场景返回 null
     */
    private String requireSceneAvailable(ImageGenScene scene, PetEntity pet) {
        if (scene == ImageGenScene.PORTRAIT) {
            if (!"HATCHED".equals(pet.getHatchStatus())) {
                throw new RenException(ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
            }
            return null;
        }
        if (scene == ImageGenScene.NATURAL_LESSON) {
            if (!naturalLessonPolicy.isEnabled()) {
                throw new RenException(ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
            }
            String eggAssetKey = petEncounterService.resolveEggAssetKey(pet);
            if (!naturalLessonPolicy.isEligible(pet, eggAssetKey)) {
                throw new RenException(ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
            }
            return eggAssetKey;
        }
        throw new RenException(ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
    }

    /** 按已校验的蛋图资源标识解析受控蛋图素材 URL（受理时快照），缺失按场景不可用拒绝。 */
    private String requireNaturalLessonImageUrl(String eggAssetKey) {
        String url = eggAssetResolver.urlForKey(eggAssetKey);
        if (StringUtils.isBlank(url)) {
            throw new RenException(ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
        }
        return url;
    }

    private String normalizeRequestId(String requestId) {
        if (StringUtils.isBlank(requestId)) {
            return null;
        }
        String trimmed = requestId.trim();
        if (!REQUEST_ID_PATTERN.matcher(trimmed).matches()) {
            throw new RenException(ErrorCode.PARAM_VALIDATE_FAILED, "请求标识格式不正确");
        }
        return trimmed;
    }

    /**
     * 严格校验用户照片地址：必须来自配置的 OSS 公网域名，且位于当前账号的 ai-gen 上传目录、
     * 文件名为 32 位十六进制上传标识、扩展名 png/jpg/webp。拒绝跨用户照片、结果图回填、
     * 任意外部地址、路径穿越与 query。
     *
     * @return 规范化（去首尾空白）后的照片地址
     */
    private String validatePhotoUrl(Long userId, String photoUrl) {
        if (StringUtils.isBlank(photoUrl)) {
            throw new RenException(ErrorCode.IMAGE_GEN_PHOTO_URL_INVALID);
        }
        String trimmed = photoUrl.trim();
        String base = ossProperties.getPublicUrl();
        if (StringUtils.isBlank(base)) {
            base = DEFAULT_OSS_PUBLIC_URL;
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String pattern = "^" + Pattern.quote(base) + "/" + Pattern.quote(UploadScene.AI_GEN.getPathPrefix())
                + "/" + Pattern.quote(String.valueOf(userId)) + "/" + UPLOAD_FILE_ID + "\\." + UPLOAD_EXTENSIONS + "$";
        if (!Pattern.compile(pattern).matcher(trimmed).matches()) {
            throw new RenException(ErrorCode.IMAGE_GEN_PHOTO_URL_INVALID);
        }
        return trimmed;
    }

    @Override
    public ImageGenTaskVO getTask(Long userId, Long taskId) {
        if (userId == null) {
            throw new RenException(ErrorCode.USER_NOT_LOGIN);
        }
        ImageGenTaskEntity task = baseDao.selectOne(
                new QueryWrapper<ImageGenTaskEntity>()
                        .eq("id", taskId)
                        .eq("user_id", userId)
                        .last("limit 1"));
        if (task == null) {
            throw new RenException(ErrorCode.IMAGE_GEN_TASK_NOT_FOUND);
        }
        // 对应宠物已删除或不再可见时按任务不存在处理，不泄露结果
        PetEntity pet = findVisiblePet(userId, task.getPetId());
        if (pet == null) {
            throw new RenException(ErrorCode.IMAGE_GEN_TASK_NOT_FOUND);
        }
        return toVO(task);
    }

    @Override
    public ImageGenGalleryVO gallery(Long userId, String petId, int page, int limit) {
        if (userId == null) {
            throw new RenException(ErrorCode.USER_NOT_LOGIN);
        }
        // 写真集按宠物隔离：先校验宠物归属，越权/已删除宠物的写真不可见
        requireOwnedPet(userId, petId);
        int safePage = Math.max(page, 1);
        int safeLimit = Math.min(Math.max(limit, 1), GALLERY_MAX_LIMIT);

        // 总天数（只数有写真的天）：COUNT(DISTINCT DATE(create_date))
        // DATE() 用数据库会话时区（JDBC 配置 Asia/Shanghai），与配额日界一致
        List<Map<String, Object>> countRows = baseDao.selectMaps(new QueryWrapper<ImageGenTaskEntity>()
                .select("COUNT(DISTINCT DATE(create_date)) AS cnt")
                .eq("user_id", userId)
                .eq("pet_id", petId)
                .eq("status", ImageGenTaskStatus.SUCCEEDED.name()));
        long total = countRows.isEmpty() ? 0 : ((Number) countRows.get(0).get("cnt")).longValue();

        ImageGenGalleryVO vo = new ImageGenGalleryVO();
        vo.setTotal(total);
        vo.setPage(safePage);
        vo.setLimit(safeLimit);
        vo.setList(List.of());
        if (total == 0) {
            return vo;
        }

        // 本页日期：DISTINCT DATE(create_date) 倒序分页
        List<Map<String, Object>> dayRows = baseDao.selectMaps(new QueryWrapper<ImageGenTaskEntity>()
                .select("DISTINCT DATE(create_date) AS day")
                .eq("user_id", userId)
                .eq("pet_id", petId)
                .eq("status", ImageGenTaskStatus.SUCCEEDED.name())
                .orderByDesc("day")
                .last("LIMIT " + (safePage - 1) * safeLimit + "," + safeLimit));
        List<LocalDate> days = dayRows.stream()
                .map(row -> LocalDate.parse(String.valueOf(row.get("day"))))
                .toList();
        if (days.isEmpty()) {
            return vo;
        }

        // 范围拉取本页所有写真再按天分组：本页最早~最晚日期之间的成功任务必然都属于本页日期，
        // 否则该日期会进入 DISTINCT 集合、与分页窗口矛盾。
        // 范围条件与分组同用 DATE()（数据库会话时区），避免 JVM 与 DB 日界错位把边界照片归错天
        List<Map<String, Object>> photoRows = baseDao.selectMaps(new QueryWrapper<ImageGenTaskEntity>()
                .select("id", "result_url", "create_date", "DATE(create_date) AS day")
                .eq("user_id", userId)
                .eq("pet_id", petId)
                .eq("status", ImageGenTaskStatus.SUCCEEDED.name())
                .apply("DATE(create_date) >= {0}", days.get(days.size() - 1).toString())
                .apply("DATE(create_date) <= {0}", days.get(0).toString())
                .orderByDesc("create_date"));

        Map<String, List<ImageGenGalleryVO.PhotoVO>> byDay = new LinkedHashMap<>();
        for (Map<String, Object> row : photoRows) {
            ImageGenGalleryVO.PhotoVO photo = new ImageGenGalleryVO.PhotoVO();
            photo.setTaskId(String.valueOf(row.get("id")));
            photo.setResultUrl((String) row.get("result_url"));
            // selectMaps 下 datetime 列由 MyBatis 类型处理器映射为 LocalDateTime，而非 java.util.Date
            photo.setCreateTime(((LocalDateTime) row.get("create_date"))
                    .format(DateTimeFormatter.ofPattern(DateUtils.DATE_TIME_PATTERN)));
            byDay.computeIfAbsent(String.valueOf(row.get("day")), k -> new ArrayList<>()).add(photo);
        }

        vo.setList(days.stream().map(day -> {
            ImageGenGalleryVO.DayVO dayVO = new ImageGenGalleryVO.DayVO();
            dayVO.setDate(day.toString());
            dayVO.setPhotos(byDay.getOrDefault(day.toString(), List.of()));
            return dayVO;
        }).toList());
        return vo;
    }

    @Override
    public void handleMediaCheckResult(String traceId, MediaCheckResult result) {
        if (StringUtils.isBlank(traceId)) {
            return;
        }
        // 先按照片审核 trace 路由
        ImageGenTaskEntity byPhoto = baseDao.selectOne(
                new QueryWrapper<ImageGenTaskEntity>().eq("photo_trace_id", traceId).last("limit 1"));
        if (byPhoto != null) {
            handlePhotoCheckResult(byPhoto.getId(), result);
            return;
        }
        // 再按结果图审核 trace 路由
        ImageGenTaskEntity byResult = baseDao.selectOne(
                new QueryWrapper<ImageGenTaskEntity>().eq("result_trace_id", traceId).last("limit 1"));
        if (byResult != null) {
            handleResultCheckResult(byResult.getId(), result);
            return;
        }
        // 回调先于 trace_id 落库（或查询与绑定并发交错）：先暂存，再复查一次；
        // 若绑定已完成则取回暂存结果立即处理，否则由绑定方在 poll 时补处理。
        callbackCache.remember(traceId, result);
        ImageGenTaskEntity retryPhoto = baseDao.selectOne(
                new QueryWrapper<ImageGenTaskEntity>().eq("photo_trace_id", traceId).last("limit 1"));
        MediaCheckResult stored = retryPhoto != null ? callbackCache.poll(traceId) : null;
        if (retryPhoto != null && stored != null) {
            handlePhotoCheckResult(retryPhoto.getId(), stored);
            return;
        }
        ImageGenTaskEntity retryResult = baseDao.selectOne(
                new QueryWrapper<ImageGenTaskEntity>().eq("result_trace_id", traceId).last("limit 1"));
        MediaCheckResult storedResult = retryResult != null ? callbackCache.poll(traceId) : null;
        if (retryResult != null && storedResult != null) {
            handleResultCheckResult(retryResult.getId(), storedResult);
            return;
        }
        log.warn("mediaCheck回调暂未匹配到任务，已暂存待绑定");
    }

    /**
     * 照片审核结论：通过→RUNNING 并触发生成；其余→FAILED（不计配额）。
     * 条件更新保证幂等：微信重推或状态已迁移时受影响行数为 0，直接跳过。
     */
    private void handlePhotoCheckResult(Long taskId, MediaCheckResult result) {
        int rows = ImageGenTaskTransitions.applyPhotoCheck(baseDao, taskId, result);
        if (rows == 0) {
            log.info("照片审核回调幂等跳过 taskId={}, result={}", taskId, result);
            return;
        }
        if (result == MediaCheckResult.PASS) {
            imageGenExecutor.generateAsync(taskId);
        } else {
            log.info("AI生图照片审核结束 result={} taskId={}", result, taskId);
        }
    }

    /**
     * 结果图审核结论：通过→SUCCEEDED 且计入配额；其余→FAILED。
     */
    private void handleResultCheckResult(Long taskId, MediaCheckResult result) {
        int rows = ImageGenTaskTransitions.applyResultCheck(baseDao, taskId, result);
        if (rows == 0) {
            log.info("结果图审核回调幂等跳过 taskId={}", taskId);
            return;
        }
        log.info("AI生图结果图审核结束 result={} taskId={}", result, taskId);
    }

    @Override
    public int cleanupStaleTasks(Duration maxAge) {
        Date cutoff = Date.from(Instant.now().minus(maxAge));
        // 数据库层单条批量更新，符合定时任务大数据处理铁律；
        // 未终态任务置 FAILED 且 counted=0，释放当日预占
        int rows = baseDao.update(null, new UpdateWrapper<ImageGenTaskEntity>()
                .in("status", ImageGenTaskStatus.PENDING.name(), ImageGenTaskStatus.RUNNING.name(),
                        ImageGenTaskStatus.REVIEWING.name())
                .lt("create_date", cutoff)
                .set("status", ImageGenTaskStatus.FAILED.name())
                .set("fail_reason", "任务超时未完成")
                .set("failure_code", ImageGenFailure.TIMEOUT.name())
                .set("counted", 0));
        if (rows > 0) {
            log.info("AI生图超时任务清理完成 count={}", rows);
        }
        return rows;
    }

    /**
     * 解析并校验宠物归属：petId 必填，且必须是该用户名下未删除的宠物。
     * 越权/不存在/已删除统一抛 PET_NOT_FOUND，不区分原因以避免泄露他人宠物存在性。
     */
    private PetEntity requireOwnedPet(Long userId, String petId) {
        PetEntity pet = findVisiblePet(userId, petId);
        if (pet == null) {
            throw new RenException(ErrorCode.PET_NOT_FOUND);
        }
        return pet;
    }

    private PetEntity findVisiblePet(Long userId, String petId) {
        if (StringUtils.isBlank(petId)) {
            return null;
        }
        return petDao.selectOne(new QueryWrapper<PetEntity>()
                .eq("id", petId)
                .eq("user_id", userId)
                .eq("deleted_at", 0)
                .last("limit 1"));
    }

    /** 当日配额占用：成功且 counted=1 的任务与三个处理中状态的任务各占一个名额。 */
    private QuotaUsage quotaUsage(Long userId) {
        LocalDate today = LocalDate.now(clock);
        Date dayStart = Date.from(today.atStartOfDay(ZONE).toInstant());
        Date nextDayStart = Date.from(today.plusDays(1).atStartOfDay(ZONE).toInstant());
        long counted = baseDao.selectCount(new QueryWrapper<ImageGenTaskEntity>()
                .eq("user_id", userId)
                .eq("counted", 1)
                .ge("create_date", dayStart)
                .lt("create_date", nextDayStart));
        long processing = baseDao.selectCount(new QueryWrapper<ImageGenTaskEntity>()
                .eq("user_id", userId)
                .in("status", ImageGenTaskStatus.PENDING.name(), ImageGenTaskStatus.RUNNING.name(),
                        ImageGenTaskStatus.REVIEWING.name())
                .ge("create_date", dayStart)
                .lt("create_date", nextDayStart));
        return new QuotaUsage(counted, processing);
    }

    private String openidOf(Long userId) {
        WechatUserEntity wechatUser = wechatUserDao.selectOne(
                new QueryWrapper<WechatUserEntity>().eq("user_id", userId).last("limit 1"));
        if (wechatUser == null || StringUtils.isBlank(wechatUser.getOpenid())) {
            throw new RenException("当前账号不是微信登录账号");
        }
        return wechatUser.getOpenid();
    }

    private static String resolveIpImageUrl(String prototype) {
        return IP_REFERENCE_IMAGE.getOrDefault(prototype, IP_REFERENCE_IMAGE.get(PROTOTYPE_DEFAULT));
    }

    /** 未知原型兜底用玉兔（与收藏卡参考图未知原型不用图的策略不同：本功能必须有参考图） */
    private static final String PROTOTYPE_DEFAULT = PROTOTYPE_RABBIT;

    private ImageGenTaskVO toVO(ImageGenTaskEntity task) {
        ImageGenTaskVO vo = new ImageGenTaskVO();
        vo.setTaskId(String.valueOf(task.getId()));
        vo.setScene(StringUtils.isBlank(task.getScene()) ? ImageGenScene.DEFAULT_CODE : task.getScene());
        vo.setStatus(task.getStatus());
        // 结果图 URL 与文案仅在审核通过（SUCCEEDED）后下发：前者避免泄露未过审图片，
        // 后者避免 LLM 动态文案未经图审就以分享标题纯文本透出，且遮住建任务时的占位空串
        if (ImageGenTaskStatus.SUCCEEDED.name().equals(task.getStatus())) {
            vo.setResultUrl(task.getResultUrl());
            vo.setCaption(task.getCaption());
        }
        if (ImageGenTaskStatus.FAILED.name().equals(task.getStatus())) {
            vo.setFailReason(task.getFailReason());
            if (ImageGenScene.DEFAULT_CODE.equals(vo.getScene())
                    && (skipMediaCheck || evaluationActive(task.getUserId()))) {
                vo.setFailureCode(task.getFailureCode());
            }
        }
        return vo;
    }

    /** 单次创建事务结果：created=false 表示命中幂等重放 */
    private record CreateResult(ImageGenTaskEntity task, boolean created) {
    }

    /** 当日配额占用拆分，用于区分处理中占满与成功次数耗尽 */
    private record QuotaUsage(long counted, long processing) {
        long occupied() {
            return counted + processing;
        }
    }
}
