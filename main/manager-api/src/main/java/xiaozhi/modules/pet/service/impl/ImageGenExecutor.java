package xiaozhi.modules.pet.service.impl;

import java.net.URI;
import java.util.List;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import com.aliyun.oss.model.CannedAccessControlList;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.volcengine.ark.runtime.exception.ArkHttpException;
import com.volcengine.ark.runtime.model.images.generation.GenerateImagesRequest;
import com.volcengine.ark.runtime.model.images.generation.ImagesResponse;
import com.volcengine.ark.runtime.model.images.generation.ResponseFormat;
import com.volcengine.ark.runtime.service.ArkService;

import lombok.extern.slf4j.Slf4j;
import xiaozhi.common.oss.OssService;
import xiaozhi.modules.pet.config.SeedreamProperties;
import xiaozhi.modules.pet.constant.ImageGenFailure;
import xiaozhi.modules.pet.constant.ImageGenScene;
import xiaozhi.modules.pet.constant.ImageGenTaskStatus;
import xiaozhi.modules.pet.dao.ImageGenTaskDao;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.entity.ImageGenTaskEntity;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.service.PhotoCaptionService;
import xiaozhi.modules.wechat.dao.WechatUserDao;
import xiaozhi.modules.wechat.entity.WechatUserEntity;
import xiaozhi.modules.wechat.service.MediaCheckException;
import xiaozhi.modules.wechat.service.WechatMediaCheckService;

/**
 * AI生图异步执行器。
 *
 * <p>由 {@link ImageGenTaskServiceImpl} 在照片审核通过后触发（RUNNING 态）：
 * Seedream 多图参考生成 → 结果图下载上传 OSS → 提交结果图内容审核（REVIEWING 态）。
 * 独立成 Bean 是为了让 {@code @Async} 经代理生效（自调用不会异步）。
 */
@Slf4j
@Component
public class ImageGenExecutor {

    /**
     * 自然课合影 prompt 模板：用户照片作真实场景，蛋宝宝蛋壳形象完整闭合融入场景，
     * 保持参考图案、颜色与比例，图内渲染自然课短句文案。
     */
    private static final String NATURAL_LESSON_PROMPT_TEMPLATE = """
            以第一张用户上传的照片作为真实场景；            将第二张图片中的蛋宝宝形象（完整的蛋壳）自然融入这个场景，蛋壳的图案、颜色、比例与闭合外形必须与参考图保持一致；            蛋壳必须完整闭合，不得出现裂纹、破壳、动物肢体或任何已破壳形象；            协调蛋壳与场景的透视、光影、遮挡关系，使其看起来真实地存在于这个场景中；            蛋壳的尺寸适中，与画面中的物体比例协调，不过大喧宾夺主，也不过小难以辨认；            画面中渲染中文文字「%s」，文字采用可爱的涂鸦风格：手写体字形，像随手画上去的涂鸦贴纸，            笔画略带歪扭俏皮感，不过文字不能歪扭过度，让人看不懂文字，颜色活泼明快，与整体画面氛围协调。""";

    /**
     * prompt 模板：用户照片作背景基底（真实人物保留），IP 形象一致性 + 尺寸/位置/光影与背景和谐，
     * 预置文案图内渲染。Spike 样张见 docs/image-gen/implementation-plan.md。
     */
    private static final String PROMPT_TEMPLATE = """
            以第一张用户上传的照片为画面基底，完整保留照片中的真实场景、人物与细节；\
            照片中若有人物，保留其面部与形象特征，不得虚化、替换或删除；\
            将第二张图片中的卡通宠物IP形象自然融入画面，IP的形象特征必须与参考图保持完全一致；\
            IP角色的尺寸要适中：与背景中的人物和物体比例协调，不过大喧宾夺主，也不过小难以辨认；\
            把IP角色放在画面中合理或有创意的位置（如桌面、肩头、掌心、前景一角等），让它与场景或人物产生自然有趣的互动；\
            IP角色的光照、色调、阴影与透视要与照片背景和谐统一，仿佛它真实存在于这个场景中；\
            画面中渲染中文文字「%s」，文字采用可爱的涂鸦风格：手写体字形，像随手画上去的涂鸦贴纸，\
            笔画略带歪扭俏皮感，不过文字不能歪扭过度，让人看不懂文字，颜色活泼明快，与卡通宠物IP的可爱气质呼应，与整体画面氛围协调。""";

    private final ImageGenTaskDao imageGenTaskDao;
    private final WechatUserDao wechatUserDao;
    private final PetDao petDao;
    private final PhotoCaptionService photoCaptionService;
    private final SeedreamProperties seedreamProperties;
    private final ObjectProvider<ArkService> arkServiceProvider;
    private final RestTemplate restTemplate;
    private final OssService ossService;
    private final WechatMediaCheckService mediaCheckService;
    private final ImageGenCallbackCache callbackCache;

    /** 跳过微信内容审核：仅限本地调试（审核回调打不到本地），生产必须为 false */
    @Value("${pet.image-gen.skip-media-check:false}")
    private boolean skipMediaCheck;

    public ImageGenExecutor(ImageGenTaskDao imageGenTaskDao,
            WechatUserDao wechatUserDao,
            PetDao petDao,
            PhotoCaptionService photoCaptionService,
            SeedreamProperties seedreamProperties,
            ObjectProvider<ArkService> arkServiceProvider,
            RestTemplate restTemplate,
            OssService ossService,
            WechatMediaCheckService mediaCheckService,
            ImageGenCallbackCache callbackCache) {
        this.imageGenTaskDao = imageGenTaskDao;
        this.wechatUserDao = wechatUserDao;
        this.petDao = petDao;
        this.photoCaptionService = photoCaptionService;
        this.seedreamProperties = seedreamProperties;
        this.arkServiceProvider = arkServiceProvider;
        this.restTemplate = restTemplate;
        this.ossService = ossService;
        this.mediaCheckService = mediaCheckService;
        this.callbackCache = callbackCache;
    }

    @Async("taskExecutor")
    public void generateAsync(Long taskId) {
        generate(taskId);
    }

    /**
     * 执行生成。任何失败都把任务推进 FAILED（fail_reason 用户可读），不抛异常。
     */
    void generate(Long taskId) {
        ImageGenTaskEntity task = imageGenTaskDao.selectById(taskId);
        if (task == null || !ImageGenTaskStatus.RUNNING.name().equals(task.getStatus())) {
            log.info("AI生图任务不在生成态，跳过 taskId={}", taskId);
            return;
        }

        ArkService arkService = arkServiceProvider.getIfAvailable();
        if (arkService == null || !seedreamProperties.isConfigured() || !ossService.isEnabled()) {
            failTask(taskId, "生成服务暂不可用，请稍后再试", ImageGenFailure.MODEL_ERROR);
            return;
        }

        String resultUrl;
        try {
            String caption = generateAndStoreCaption(task);
            if (caption == null) {
                // 任务状态已迁移（如超时清理置 FAILED），放弃本次生成
                return;
            }
            task.setCaption(caption);

            String generatedUrl = callSeedream(arkService, task);
            if (StringUtils.isBlank(generatedUrl)) {
                return;
            }
            byte[] imageBytes = downloadImage(generatedUrl);
            if (imageBytes == null || imageBytes.length == 0) {
                failTask(taskId, "生成失败，请重试", ImageGenFailure.MODEL_ERROR);
                return;
            }

            String ossKey = "ai-gen/" + task.getUserId() + "/" + task.getId() + ".png";
            ossService.upload(ossKey, imageBytes, CannedAccessControlList.PublicRead);
            resultUrl = ossService.buildPublicUrl(ossKey);

            if (skipMediaCheck) {
                // 本地调试旁路：跳过结果图审核，直接成功并计次
                int rows = imageGenTaskDao.update(null, new UpdateWrapper<ImageGenTaskEntity>()
                        .eq("id", taskId)
                        .eq("status", ImageGenTaskStatus.RUNNING.name())
                        .set("status", ImageGenTaskStatus.SUCCEEDED.name())
                        .set("counted", 1)
                        .set("result_url", resultUrl));
                if (rows > 0) {
                    log.warn("AI生图跳过结果审核直接成功（仅限本地调试）taskId={}", taskId);
                }
                return;
            }
        } catch (Exception e) {
            // 不记录供应商的异常消息、签名下载地址及上游请求参数。
            log.error("AI生图执行异常 taskId={}, type={}", taskId, e.getClass().getSimpleName());
            failTask(taskId, "生成失败，请重试", ImageGenFailure.MODEL_ERROR);
            return;
        }

        try {
            String openid = openidOf(task.getUserId());
            if (openid == null) {
                failTask(taskId, "生成失败，请重试", ImageGenFailure.CHECK_ERROR);
                return;
            }
            String resultTraceId = mediaCheckService.mediaCheckAsync(resultUrl, openid);

            // 条件更新：清理任务可能已将其置 FAILED，仅在仍 RUNNING 时推进
            int rows = imageGenTaskDao.update(null, new UpdateWrapper<ImageGenTaskEntity>()
                    .eq("id", taskId)
                    .eq("status", ImageGenTaskStatus.RUNNING.name())
                    .set("status", ImageGenTaskStatus.REVIEWING.name())
                    .set("result_url", resultUrl)
                    .set("result_trace_id", resultTraceId));
            if (rows == 0) {
                log.info("AI生图任务状态已迁移，跳过推进 taskId={}", taskId);
                return;
            }
            // 结果图审核回调可能先于 result_trace_id 落库到达：从缓存取回并补处理
            var early = callbackCache.poll(resultTraceId);
            if (early != null) {
                int applied = ImageGenTaskTransitions.applyResultCheck(imageGenTaskDao, taskId, early);
                if (applied > 0) {
                    log.info("AI生图结果图审核 taskId={}, result={}", taskId, early);
                }
            }
            log.info("AI生图生成完成待审核 taskId={}", taskId);
        } catch (Exception e) {
            failTask(taskId, "生成失败，请重试", MediaCheckException.classify(e));
        }
    }

    /**
     * 生成写真文案并落库。文案在此刻（而非建任务时）生成：LLM 调用秒级耗时，
     * 放进异步阶段不拖慢 createTask 接口；用户本就要轮询等图，无感知。
     * 条件更新兼作并发护栏：任务已迁出 RUNNING 时返回 null，调用方放弃生成。
     */
    private String generateAndStoreCaption(ImageGenTaskEntity task) {
        String caption;
        if (isNaturalLesson(task)) {
            // 自然课使用独立短句池，静态选取、不走 LLM，不受宠物当前状态影响
            caption = photoCaptionService.drawNaturalLessonCaption(task.getId() == null ? 0L : task.getId());
        } else {
            PetEntity pet = petDao.selectById(task.getPetId());
            caption = photoCaptionService.drawCaption(pet != null ? pet.getPrototype() : null);
        }
        int rows = imageGenTaskDao.update(null, new UpdateWrapper<ImageGenTaskEntity>()
                .eq("id", task.getId())
                .eq("status", ImageGenTaskStatus.RUNNING.name())
                .set("caption", caption));
        if (rows == 0) {
            log.info("AI生图任务状态已迁移，跳过文案落库 taskId={}", task.getId());
            return null;
        }
        return caption;
    }

    /** 按任务场景与模板版本分流：自然课使用独立提示词，旧任务空模板版本沿用普通写真模板。 */
    private String callSeedream(ArkService arkService, ImageGenTaskEntity task) {
        String template = isNaturalLesson(task) ? NATURAL_LESSON_PROMPT_TEMPLATE : PROMPT_TEMPLATE;
        String prompt = String.format(template, task.getCaption());
        GenerateImagesRequest request = GenerateImagesRequest.builder()
                .model(seedreamProperties.getModel())
                .prompt(prompt)
                // 多图参考：第一张用户照片（场景/氛围），第二张形象参考图
                // （普通写真为原型 IP 参考图；自然课为受理时快照的蛋图素材）
                .image(List.of(task.getPhotoUrl(), task.getIpImageUrl()))
                .responseFormat(ResponseFormat.Url)
                .size(seedreamProperties.getSize())
                .watermark(seedreamProperties.isWatermark())
                .build();
        ImagesResponse response;
        try {
            response = arkService.generateImages(request);
        } catch (ArkHttpException error) {
            failTask(task.getId(), "生成失败，请重试", modelFailure(error.code));
            return null;
        }
        if (response != null && response.getError() != null) {
            failTask(task.getId(), "生成失败，请重试", modelFailure(response.getError().getCode()));
            return null;
        }
        if (response == null || response.getData() == null || response.getData().isEmpty()
                || response.getData().getFirst() == null || StringUtils.isBlank(response.getData().getFirst().getUrl())) {
            failTask(task.getId(), "生成失败，请重试", ImageGenFailure.MODEL_ERROR);
            return null;
        }
        return response.getData().getFirst().getUrl();
    }

    /** 仅接受方舟文档列明的文字、图片安全拒绝码。未知错误和审核服务异常归入技术失败。 */
    private static ImageGenFailure modelFailure(String code) {
        // https://docs.volcengine.com/docs/ark/error-codes?lang=zh
        return switch (code) {
            case "SensitiveContentDetected", "SensitiveContentDetected.SevereViolation",
                    "SensitiveContentDetected.Violence", "InputTextSensitiveContentDetected",
                    "InputTextSensitiveContentDetected.PolicyViolation", "OutputTextSensitiveContentDetected",
                    "InputImageSensitiveContentDetected", "InputImageSensitiveContentDetected.PolicyViolation",
                    "InputImageSensitiveContentDetected.PrivacyInformation", "OutputImageSensitiveContentDetected",
                    "OutputImageSensitiveContentDetected.PolicyViolation", "OutputImageSensitiveContentDetected.DeepFake"
                    -> ImageGenFailure.MODEL_REJECTED;
            case null, default -> ImageGenFailure.MODEL_ERROR;
        };
    }

    private static boolean isNaturalLesson(ImageGenTaskEntity task) {
        return ImageGenScene.NATURAL_LESSON.getCode().equals(task.getScene());
    }

    private byte[] downloadImage(String imageUrl) {
        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(List.of(MediaType.IMAGE_JPEG, MediaType.IMAGE_PNG, MediaType.APPLICATION_OCTET_STREAM));
        ResponseEntity<byte[]> response = restTemplate.exchange(
                URI.create(imageUrl), HttpMethod.GET, new HttpEntity<>(headers), byte[].class);
        if (!response.getStatusCode().is2xxSuccessful()) {
            log.error("Seedream 图片下载失败 status={}", response.getStatusCode());
            return null;
        }
        return response.getBody();
    }

    private String openidOf(Long userId) {
        WechatUserEntity wechatUser = wechatUserDao.selectOne(
                new QueryWrapper<WechatUserEntity>().eq("user_id", userId).last("limit 1"));
        if (wechatUser == null || StringUtils.isBlank(wechatUser.getOpenid())) {
            log.warn("AI生图用户未绑定微信");
            return null;
        }
        return wechatUser.getOpenid();
    }

    /** 条件更新为 FAILED：仅在非终态时生效，避免覆盖并发回调的结果，并释放当日预占 */
    private void failTask(Long taskId, String failReason, ImageGenFailure failure) {
        int rows = imageGenTaskDao.update(null, new UpdateWrapper<ImageGenTaskEntity>()
                .eq("id", taskId)
                .in("status", ImageGenTaskStatus.PENDING.name(), ImageGenTaskStatus.RUNNING.name(),
                        ImageGenTaskStatus.REVIEWING.name())
                .set("status", ImageGenTaskStatus.FAILED.name())
                .set("fail_reason", failReason)
                .set("failure_code", failure.name())
                .set("counted", 0));
        if (rows > 0) {
            log.info("AI生图任务失败 taskId={}, failure={}", taskId, failure);
        }
    }
}
