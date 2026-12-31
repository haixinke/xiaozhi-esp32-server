package xiaozhi.modules.pet.service.impl;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.MessageSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;

import xiaozhi.common.config.AliyunOssProperties;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.utils.SpringContextUtils;
import xiaozhi.modules.pet.config.ImageGenEvalPolicy;
import xiaozhi.modules.pet.config.NaturalLessonPolicy;
import xiaozhi.modules.pet.config.PetEggAssetResolver;
import xiaozhi.modules.pet.config.PetEggAssetsProperties;
import xiaozhi.modules.pet.constant.ImageGenScene;
import xiaozhi.modules.pet.constant.ImageGenTaskStatus;
import xiaozhi.modules.pet.dao.ImageGenTaskDao;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.entity.ImageGenTaskEntity;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.service.PetEncounterService;
import xiaozhi.modules.pet.vo.ImageGenTaskVO;
import xiaozhi.modules.wechat.dao.WechatUserDao;
import xiaozhi.modules.wechat.entity.WechatUserEntity;
import xiaozhi.modules.wechat.service.MediaCheckResult;
import xiaozhi.modules.wechat.service.WechatMediaCheckService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ImageGenTaskService 任务编排测试")
class ImageGenTaskServiceImplTest {

    private static final Long USER_ID = 1001L;
    private static final String PET_ID = "pet-1";
    private static final String PHOTO_URL = "https://oss.eggbabe.com/ai-gen/1001/0123456789abcdef0123456789abcdef.jpg";
    private static final String REQUEST_ID = "123e4567-e89b-12d3-a456-426614174000";

    @Mock
    private ImageGenTaskDao taskDao;
    @Mock
    private PetDao petDao;
    @Mock
    private WechatUserDao wechatUserDao;
    @Mock
    private WechatMediaCheckService mediaCheckService;
    @Mock
    private AliyunOssProperties ossProperties;
    @Mock
    private ImageGenExecutor imageGenExecutor;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Mock
    private PetEncounterService petEncounterService;

    private PetEggAssetResolver petEggAssetResolver;
    private ImageGenCallbackCache callbackCache;
    private ImageGenTaskServiceImpl service;

    private static PetEggAssetResolver eggResolver(boolean allAssets) {
        PetEggAssetsProperties properties = new PetEggAssetsProperties();
        Map<String, String> assets = new LinkedHashMap<>();
        for (int i = 0; i <= 6; i++) {
            assets.put("egg-" + i, "https://oss.eggbabe.com/egg-assets/v1/egg-" + i + ".png");
        }
        if (!allAssets) {
            assets.remove("egg-3");
        }
        properties.setEggAssets(assets);
        return new PetEggAssetResolver(properties);
    }

    private void enableNaturalLesson(PetEntity pet, String eggAssetKey) {
        ReflectionTestUtils.setField(service, "naturalLessonPolicy", new NaturalLessonPolicy(true));
        lenient().when(petEncounterService.resolveEggAssetKey(pet)).thenReturn(eggAssetKey);
    }

    @BeforeAll
    static void initMessageSource() {
        // RenException(int) 构造会经 MessageUtils 做 i18n 查找，需注入 mock 上下文
        ApplicationContext applicationContext = mock(ApplicationContext.class);
        MessageSource messageSource = mock(MessageSource.class);
        lenient().when(applicationContext.getBean("messageSource")).thenReturn(messageSource);
        lenient().when(messageSource.getMessage(anyString(), any(), anyString(), any(Locale.class)))
                .thenAnswer(invocation -> invocation.getArgument(2));
        SpringContextUtils.applicationContext = applicationContext;
    }

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        callbackCache = new ImageGenCallbackCache();
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-17T04:00:00Z"), ZoneId.of("Asia/Shanghai"));
        petEggAssetResolver = eggResolver(true);
        service = new ImageGenTaskServiceImpl(petDao, wechatUserDao, mediaCheckService, ossProperties,
                imageGenExecutor, callbackCache, new ImageGenEvalPolicy(false, "", 6000, ""),
                new NaturalLessonPolicy(false),
                petEncounterService, petEggAssetResolver, transactionManager, fixedClock);
        ReflectionTestUtils.setField(service, "baseDao", taskDao);
        ReflectionTestUtils.setField(service, "dailyLimit", 3);
        lenient().when(ossProperties.getPublicUrl()).thenReturn("https://oss.eggbabe.com");
        lenient().when(petDao.lockAdoptionUser(any())).thenReturn(USER_ID);
    }

    // ---------- 照片地址校验 ----------

    @ParameterizedTest
    @DisplayName("createTask - 越权照片/结果图回填/外部地址/非法扩展名/穿越/query 均拒绝 10226")
    @ValueSource(strings = {
            "https://evil.example.com/ai-gen/1001/0123456789abcdef0123456789abcdef.jpg",
            "https://oss.eggbabe.com/ai-gen/1002/0123456789abcdef0123456789abcdef.jpg",
            "https://oss.eggbabe.com/ai-gen/1001/1234567890123456789.png",
            "https://oss.eggbabe.com/ai-gen/1001/0123456789abcdef0123456789abcdef.gif",
            "https://oss.eggbabe.com/ai-gen/1001/0123456789abcdef0123456789abcdef.jpg?x=1",
            "https://oss.eggbabe.com/ai-gen/1001/../../1002/0123456789abcdef0123456789abcdef.jpg",
            "https://oss.eggbabe.com/ai-gen/1001/0123456789abcdef0123456789abcdef",
            "http://oss.eggbabe.com/ai-gen/1001/0123456789abcdef0123456789abcdef.jpg",
            "https://oss.eggbabe.com/doodle/1001/0123456789abcdef0123456789abcdef.jpg"
    })
    void createTask_invalidPhotoUrl_rejected(String photoUrl) {

        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, photoUrl, null, null))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_PHOTO_URL_INVALID);
        verify(taskDao, never()).insert(any(ImageGenTaskEntity.class));
    }

    // ---------- 场景与状态 ----------

    @Test
    @DisplayName("createTask - 开关关闭/未知场景返回 10234；natural_lesson 缺少 requestId 按参数校验失败")
    void createTask_sceneUnavailable_rejected() {
        when(petDao.selectOne(any())).thenReturn(pet());

        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, "natural_lesson", null))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.PARAM_VALIDATE_FAILED);
        // 开关默认关闭：带合法 requestId 也拒绝
        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, "natural_lesson", REQUEST_ID))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, "unknown", null))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
        verify(taskDao, never()).insert(any(ImageGenTaskEntity.class));
        verify(mediaCheckService, never()).mediaCheckAsync(anyString(), anyString());
    }

    @Test
    @DisplayName("createTask - 自然课：非 UUID 请求标识按参数校验失败且不占额度")
    void createTask_naturalLessonInvalidRequestId_rejected() {
        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, "natural_lesson", "not-uuid"))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.PARAM_VALIDATE_FAILED);
        verify(taskDao, never()).selectCount(any());
        verify(taskDao, never()).insert(any(ImageGenTaskEntity.class));
    }

    @Test
    @DisplayName("createTask - 自然课：已破壳/来源 DEVICE_BIRTH/蛋图缺失分别拒绝 10234，不调用外部服务")
    void createTask_naturalLessonEligibility_rejected() {
        PetEntity hatched = eggPet();
        hatched.setHatchStatus("HATCHED");
        when(petDao.selectOne(any())).thenReturn(hatched);
        enableNaturalLesson(hatched, "egg-2");
        assertSceneUnavailable(REQUEST_ID);

        PetEntity device = eggPet();
        device.setSource("DEVICE_BIRTH");
        when(petDao.selectOne(any())).thenReturn(device);
        enableNaturalLesson(device, "egg-2");
        assertSceneUnavailable(REQUEST_ID);

        PetEntity noAsset = eggPet();
        when(petDao.selectOne(any())).thenReturn(noAsset);
        lenient().when(petEncounterService.resolveEggAssetKey(noAsset)).thenReturn(null);
        ReflectionTestUtils.setField(service, "naturalLessonPolicy", new NaturalLessonPolicy(true));
        assertSceneUnavailable(REQUEST_ID);
        verify(taskDao, never()).selectCount(any());
        verify(taskDao, never()).insert(any(ImageGenTaskEntity.class));
        verify(mediaCheckService, never()).mediaCheckAsync(anyString(), anyString());
    }

    private void assertSceneUnavailable(String requestId) {
        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, "natural_lesson", requestId))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
    }

    @Test
    @DisplayName("createTask - 自然课：FREE 孵化中宠物落库 scene/template_version/蛋图快照，普通写真保持原快照")
    void createTask_naturalLessonSnapshotsSceneAndEggImage() {
        PetEntity egg = eggPet();
        when(petDao.selectOne(any())).thenReturn(egg);
        enableNaturalLesson(egg, "egg-5");
        when(taskDao.selectCount(any())).thenReturn(0L, 0L);
        WechatUserEntity wechatUser = new WechatUserEntity();
        wechatUser.setOpenid("openid-1");
        when(wechatUserDao.selectOne(any())).thenReturn(wechatUser);
        when(mediaCheckService.mediaCheckAsync(eq(PHOTO_URL), eq("openid-1"))).thenReturn("trace-nl-1");

        ImageGenTaskVO vo = service.createTask(USER_ID, PET_ID, PHOTO_URL, "natural_lesson", REQUEST_ID);

        ArgumentCaptor<ImageGenTaskEntity> insertCaptor = ArgumentCaptor.forClass(ImageGenTaskEntity.class);
        verify(taskDao).insert(insertCaptor.capture());
        ImageGenTaskEntity saved = insertCaptor.getValue();
        assertThat(saved.getScene()).isEqualTo("natural_lesson");
        assertThat(saved.getTemplateVersion()).isEqualTo(ImageGenScene.NATURAL_LESSON.getTemplateVersion());
        assertThat(saved.getRequestId()).isEqualTo(REQUEST_ID);
        assertThat(saved.getIpImageUrl()).isEqualTo("https://oss.eggbabe.com/egg-assets/v1/egg-5.png");
        assertThat(saved.getStatus()).isEqualTo(ImageGenTaskStatus.PENDING.name());
        assertThat(vo.getScene()).isEqualTo("natural_lesson");
    }

    @Test
    @DisplayName("createTask - 自然课幂等重放：即使开关关闭或宠物已破壳也返回原任务")
    void createTask_naturalLessonReplay_returnsExistingEvenAfterSwitchOffOrHatch() {
        PetEntity hatched = eggPet();
        hatched.setHatchStatus("HATCHED");
        when(petDao.selectOne(any())).thenReturn(hatched);
        ImageGenTaskEntity existing = task(77L, ImageGenTaskStatus.SUCCEEDED.name());
        existing.setScene("natural_lesson");
        existing.setRequestId(REQUEST_ID);
        existing.setPhotoUrl(PHOTO_URL);
        when(taskDao.selectOne(any())).thenReturn(existing);

        ImageGenTaskVO vo = service.createTask(USER_ID, PET_ID, PHOTO_URL, "natural_lesson", REQUEST_ID);

        assertThat(vo.getTaskId()).isEqualTo("77");
        assertThat(vo.getScene()).isEqualTo("natural_lesson");
        verify(taskDao, never()).insert(any(ImageGenTaskEntity.class));
        verify(taskDao, never()).selectCount(any());
    }

    @Test
    @DisplayName("createTask - 自然课 NFC 来源孵化中宠物可用")
    void createTask_naturalLessonNfcEggAccepted() {
        PetEntity nfc = eggPet();
        nfc.setSource("NFC");
        when(petDao.selectOne(any())).thenReturn(nfc);
        enableNaturalLesson(nfc, "egg-1");
        when(taskDao.selectCount(any())).thenReturn(0L, 0L);
        WechatUserEntity wechatUser = new WechatUserEntity();
        wechatUser.setOpenid("openid-1");
        when(wechatUserDao.selectOne(any())).thenReturn(wechatUser);
        when(mediaCheckService.mediaCheckAsync(anyString(), anyString())).thenReturn("trace-nfc");

        ImageGenTaskVO vo = service.createTask(USER_ID, PET_ID, PHOTO_URL, "natural_lesson", REQUEST_ID);

        assertThat(vo.getScene()).isEqualTo("natural_lesson");
        assertThat(vo.getStatus()).isEqualTo(ImageGenTaskStatus.PENDING.name());
    }

    @Test
    @DisplayName("createTask - 未破壳宠物发起普通写真返回 10234")
    void createTask_petNotHatched_rejected() {
        PetEntity pet = pet();
        pet.setHatchStatus("EGG");
        when(petDao.selectOne(any())).thenReturn(pet);

        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
    }

    @Test
    @DisplayName("createTask - 请求标识非 UUID 格式按参数校验失败")
    void createTask_invalidRequestId_rejected() {

        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, null, "not-a-uuid"))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.PARAM_VALIDATE_FAILED);
    }

    // ---------- 幂等 ----------

    @Test
    @DisplayName("createTask - 同账号同 requestId 内容一致返回原任务，即使配额已满")
    void createTask_idempotentReplay_returnsExisting() {
        when(petDao.selectOne(any())).thenReturn(pet());
        ImageGenTaskEntity existing = task(77L, ImageGenTaskStatus.SUCCEEDED.name());
        existing.setScene("portrait");
        existing.setRequestId(REQUEST_ID);
        existing.setPhotoUrl(PHOTO_URL);
        when(taskDao.selectOne(any())).thenReturn(existing);

        ImageGenTaskVO vo = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, REQUEST_ID);

        assertThat(vo.getTaskId()).isEqualTo("77");
        assertThat(vo.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(vo.getScene()).isEqualTo("portrait");
        verify(taskDao, never()).insert(any(ImageGenTaskEntity.class));
        verify(taskDao, never()).selectCount(any());
    }

    @Test
    @DisplayName("createTask - 同 requestId 但宠物或照片不同返回 10235 冲突")
    void createTask_idempotentConflict_rejected() {
        when(petDao.selectOne(any())).thenReturn(pet());
        ImageGenTaskEntity existing = task(77L, ImageGenTaskStatus.PENDING.name());
        existing.setScene("portrait");
        existing.setRequestId(REQUEST_ID);
        existing.setPhotoUrl("https://oss.eggbabe.com/ai-gen/1001/ffffffffffffffffffffffffffffffff.jpg");
        when(taskDao.selectOne(any())).thenReturn(existing);

        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, null, REQUEST_ID))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_REQUEST_CONFLICT);
        verify(taskDao, never()).insert(any(ImageGenTaskEntity.class));
    }

    // ---------- 配额 ----------

    @Test
    @DisplayName("createTask - 今日成功次数用完返回 10224 和额度耗尽消息")
    void createTask_quotaExhaustedBySuccess_rejected() {
        when(petDao.selectOne(any())).thenReturn(pet());
        when(taskDao.selectCount(any())).thenReturn(3L, 0L);

        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null))
                .isInstanceOfSatisfying(RenException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.IMAGE_GEN_QUOTA_EXCEEDED);
                    assertThat(e.getMsg()).isEqualTo("今日生成次数已用完，明天再来吧");
                });
        verify(taskDao, never()).insert(any(ImageGenTaskEntity.class));
    }

    @Test
    @DisplayName("createTask - 处理中任务占满时返回 10224 和稍后再试消息")
    void createTask_quotaOccupiedByProcessing_rejected() {
        when(petDao.selectOne(any())).thenReturn(pet());
        when(taskDao.selectCount(any())).thenReturn(1L, 2L);

        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null))
                .isInstanceOfSatisfying(RenException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.IMAGE_GEN_QUOTA_EXCEEDED);
                    assertThat(e.getMsg()).isEqualTo("有照片正在生成或审核中，请稍后再试");
                });
    }

    // ---------- 创建成功与审核提交 ----------

    @Test
    @DisplayName("createTask - 先落库 PENDING 预占，取得 trace_id 后绑定，默认场景 portrait")
    void createTask_persistsPendingThenBindsTrace() {
        when(petDao.selectOne(any())).thenReturn(pet());
        when(taskDao.selectCount(any())).thenReturn(0L, 0L);
        WechatUserEntity wechatUser = new WechatUserEntity();
        wechatUser.setOpenid("openid-1");
        when(wechatUserDao.selectOne(any())).thenReturn(wechatUser);
        when(mediaCheckService.mediaCheckAsync(eq(PHOTO_URL), eq("openid-1"))).thenReturn("trace-photo-1");

        ImageGenTaskVO vo = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null);

        ArgumentCaptor<ImageGenTaskEntity> insertCaptor = ArgumentCaptor.forClass(ImageGenTaskEntity.class);
        verify(taskDao).insert(insertCaptor.capture());
        ImageGenTaskEntity saved = insertCaptor.getValue();
        assertThat(saved.getStatus()).isEqualTo(ImageGenTaskStatus.PENDING.name());
        assertThat(saved.getScene()).isEqualTo("portrait");
        assertThat(saved.getRequestId()).isNull();
        assertThat(saved.getIpImageUrl()).isEqualTo("https://oss.eggbabe.com/default-ip/fish/fish-icon.png");
        assertThat(saved.getCaption()).isEmpty();
        assertThat(saved.getCounted()).isZero();

        ArgumentCaptor<UpdateWrapper> bindCaptor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(taskDao).update(isNull(), bindCaptor.capture());
        assertThat(bindCaptor.getValue().getParamNameValuePairs()).containsValue("trace-photo-1");
        assertThat(vo.getStatus()).isEqualTo(ImageGenTaskStatus.PENDING.name());
        assertThat(vo.getScene()).isEqualTo("portrait");
    }

    @Test
    @DisplayName("createTask - 跳过审核开关开启时落库 RUNNING 并触发生成，不提交微信审核")
    void createTask_skipMediaCheck_directRunning() {
        ReflectionTestUtils.setField(service, "skipMediaCheck", true);
        when(petDao.selectOne(any())).thenReturn(pet());
        when(taskDao.selectCount(any())).thenReturn(0L, 0L);

        ImageGenTaskVO vo = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null);

        ArgumentCaptor<ImageGenTaskEntity> captor = ArgumentCaptor.forClass(ImageGenTaskEntity.class);
        verify(taskDao).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ImageGenTaskStatus.RUNNING.name());
        verify(mediaCheckService, never()).mediaCheckAsync(anyString(), anyString());
        verify(imageGenExecutor).generateAsync(any());
        assertThat(vo.getStatus()).isEqualTo(ImageGenTaskStatus.RUNNING.name());
    }

    @Test
    @DisplayName("createTask - 首审提交失败置 FAILED 释放预占并返回 10227；重放可查到失败任务")
    void createTask_photoCheckSubmitFails_marksFailed() {
        when(petDao.selectOne(any())).thenReturn(pet());
        when(taskDao.selectCount(any())).thenReturn(0L, 0L);
        WechatUserEntity wechatUser = new WechatUserEntity();
        wechatUser.setOpenid("openid-1");
        when(wechatUserDao.selectOne(any())).thenReturn(wechatUser);
        RenException submitFailure = new RenException(ErrorCode.IMAGE_GEN_CHECK_SUBMIT_FAILED);
        when(mediaCheckService.mediaCheckAsync(anyString(), anyString())).thenThrow(submitFailure);
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);

        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_CHECK_SUBMIT_FAILED);

        ArgumentCaptor<UpdateWrapper> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(taskDao).update(isNull(), captor.capture());
        assertThat(captor.getValue().getParamNameValuePairs())
                .containsValue(ImageGenTaskStatus.FAILED.name())
                .containsValue(ImageGenTaskTransitions.CHECK_SUBMIT_FAIL_REASON);
    }

    @Test
    @DisplayName("createTask - 回调早于 trace_id 落库时绑定后补处理并返回最新状态")
    void createTask_earlyCallback_replayedAfterBind() {
        when(petDao.selectOne(any())).thenReturn(pet());
        when(taskDao.selectCount(any())).thenReturn(0L, 0L);
        WechatUserEntity wechatUser = new WechatUserEntity();
        wechatUser.setOpenid("openid-1");
        when(wechatUserDao.selectOne(any())).thenReturn(wechatUser);
        when(mediaCheckService.mediaCheckAsync(anyString(), anyString())).thenAnswer(inv -> {
            callbackCache.remember("trace-early", MediaCheckResult.PASS);
            return "trace-early";
        });
        ImageGenTaskEntity running = task(88L, ImageGenTaskStatus.RUNNING.name());
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);
        when(taskDao.selectById(any())).thenReturn(running);

        ImageGenTaskVO vo = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null);

        assertThat(vo.getStatus()).isEqualTo(ImageGenTaskStatus.RUNNING.name());
        verify(imageGenExecutor).generateAsync(any());
    }

    // ---------- 回调路由 ----------

    @Test
    @DisplayName("handleMediaCheckResult - 照片审核通过推进 RUNNING 并触发生成")
    void handleMediaCheckResult_photoPass_triggersGenerate() {
        ImageGenTaskEntity task = task(1L, ImageGenTaskStatus.PENDING.name());
        when(taskDao.selectOne(any())).thenReturn(task);
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);

        service.handleMediaCheckResult("trace-photo-1", MediaCheckResult.PASS);

        ArgumentCaptor<UpdateWrapper> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(taskDao).update(isNull(), captor.capture());
        assertThat(captor.getValue().getParamNameValuePairs()).containsValue(ImageGenTaskStatus.RUNNING.name());
        verify(imageGenExecutor).generateAsync(1L);
    }

    @Test
    @DisplayName("handleMediaCheckResult - 照片审核驳回置 FAILED 且不触发生成")
    void handleMediaCheckResult_photoReject_failsTask() {
        ImageGenTaskEntity task = task(1L, ImageGenTaskStatus.PENDING.name());
        when(taskDao.selectOne(any())).thenReturn(task);
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);

        service.handleMediaCheckResult("trace-photo-1", MediaCheckResult.RISKY);

        ArgumentCaptor<UpdateWrapper> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(taskDao).update(isNull(), captor.capture());
        assertThat(captor.getValue().getParamNameValuePairs())
                .containsValue(ImageGenTaskStatus.FAILED.name())
                .containsValue(ImageGenTaskTransitions.PHOTO_REJECT_REASON);
        verify(imageGenExecutor, never()).generateAsync(any());
    }

    @Test
    @DisplayName("handleMediaCheckResult - 重复推送条件更新影响 0 行时幂等跳过，只生成一次")
    void handleMediaCheckResult_duplicatePush_skipped() {
        ImageGenTaskEntity task = task(1L, ImageGenTaskStatus.PENDING.name());
        when(taskDao.selectOne(any())).thenReturn(task);
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(0);

        service.handleMediaCheckResult("trace-photo-1", MediaCheckResult.PASS);

        verify(imageGenExecutor, never()).generateAsync(any());
    }

    @Test
    @DisplayName("handleMediaCheckResult - 迟到回调状态已终态时条件更新 0 行不改变终态")
    void handleMediaCheckResult_lateResult_rejectedAfterFailed() {
        ImageGenTaskEntity task = task(2L, ImageGenTaskStatus.FAILED.name());
        when(taskDao.selectOne(any())).thenReturn(null, task);
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(0);

        service.handleMediaCheckResult("trace-result-1", MediaCheckResult.PASS);

        ArgumentCaptor<UpdateWrapper> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(taskDao).update(isNull(), captor.capture());
        assertThat(captor.getValue().getSqlSegment()).contains("status =");
    }

    @Test
    @DisplayName("handleMediaCheckResult - 结果图审核通过置 SUCCEEDED 并计入配额")
    void handleMediaCheckResult_resultPass_succeedsAndCounted() {
        ImageGenTaskEntity task = task(2L, ImageGenTaskStatus.REVIEWING.name());
        when(taskDao.selectOne(any())).thenReturn(null, task);
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);

        service.handleMediaCheckResult("trace-result-1", MediaCheckResult.PASS);

        ArgumentCaptor<UpdateWrapper> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(taskDao).update(isNull(), captor.capture());
        assertThat(captor.getValue().getParamNameValuePairs())
                .containsValue(ImageGenTaskStatus.SUCCEEDED.name())
                .containsValue(1);
    }

    @Test
    @DisplayName("handleMediaCheckResult - 结果图审核驳回置 FAILED 且不计配额")
    void handleMediaCheckResult_resultReject_notCounted() {
        ImageGenTaskEntity task = task(2L, ImageGenTaskStatus.REVIEWING.name());
        when(taskDao.selectOne(any())).thenReturn(null, task);
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);

        service.handleMediaCheckResult("trace-result-1", MediaCheckResult.RISKY);

        ArgumentCaptor<UpdateWrapper> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(taskDao).update(isNull(), captor.capture());
        assertThat(captor.getValue().getParamNameValuePairs())
                .containsValue(ImageGenTaskStatus.FAILED.name())
                .containsValue(ImageGenTaskTransitions.RESULT_REJECT_REASON)
                .containsValue(0)
                .doesNotContainValue(ImageGenTaskStatus.SUCCEEDED.name());
    }

    @Test
    @DisplayName("handleMediaCheckResult - 跨阶段乱序回调：结果结论先到时照片态条件更新不生效")
    void handleMediaCheckResult_outOfOrder_notApplied() {
        ImageGenTaskEntity task = task(2L, ImageGenTaskStatus.PENDING.name());
        when(taskDao.selectOne(any())).thenReturn(null, task);
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(0);

        service.handleMediaCheckResult("trace-result-1", MediaCheckResult.PASS);

        ArgumentCaptor<UpdateWrapper> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(taskDao).update(isNull(), captor.capture());
        verify(imageGenExecutor, never()).generateAsync(any());
    }

    @Test
    @DisplayName("handleMediaCheckResult - 未匹配 trace 先暂存，重复回调不会覆盖已暂存结论")
    void handleMediaCheckResult_unmatched_remembered() {
        when(taskDao.selectOne(any())).thenReturn(null, null, null, null);

        service.handleMediaCheckResult("trace-early", MediaCheckResult.PASS);
        service.handleMediaCheckResult("trace-early", MediaCheckResult.RISKY);

        assertThat(callbackCache.poll("trace-early")).isEqualTo(MediaCheckResult.PASS);
        verify(taskDao, never()).update(any(), any());
    }

    // ---------- 查询与 VO 脱敏 ----------

    @Test
    @DisplayName("getTask - REVIEWING 不下发结果图与文案，FAILED 才返回 failReason，SUCCEEDED 才下发")
    void getTask_masksByStatus() {
        ImageGenTaskEntity task = task(3L, ImageGenTaskStatus.REVIEWING.name());
        task.setResultUrl("https://oss.eggbabe.com/ai-gen/1001/3.png");
        task.setCaption("秘密文案");
        task.setFailReason("x");
        when(petDao.selectOne(any())).thenReturn(pet());
        when(taskDao.selectOne(any())).thenReturn(task);

        ImageGenTaskVO reviewing = service.getTask(USER_ID, 3L);
        assertThat(reviewing.getResultUrl()).isNull();
        assertThat(reviewing.getCaption()).isNull();
        assertThat(reviewing.getFailReason()).isNull();

        task.setStatus(ImageGenTaskStatus.SUCCEEDED.name());
        ImageGenTaskVO succeeded = service.getTask(USER_ID, 3L);
        assertThat(succeeded.getResultUrl()).isEqualTo("https://oss.eggbabe.com/ai-gen/1001/3.png");
        assertThat(succeeded.getCaption()).isEqualTo("秘密文案");
        assertThat(succeeded.getFailReason()).isNull();

        task.setStatus(ImageGenTaskStatus.FAILED.name());
        task.setFailReason("生成失败，请重试");
        ImageGenTaskVO failed = service.getTask(USER_ID, 3L);
        assertThat(failed.getResultUrl()).isNull();
        assertThat(failed.getFailReason()).isEqualTo("生成失败，请重试");
    }

    @Test
    @DisplayName("getTask - 宠物已删除或不再可见按任务不存在处理")
    void getTask_deletedPet_notFound() {
        ImageGenTaskEntity task = task(4L, ImageGenTaskStatus.SUCCEEDED.name());
        when(taskDao.selectOne(any())).thenReturn(task);
        when(petDao.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.getTask(USER_ID, 4L))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_TASK_NOT_FOUND);
    }

    // ---------- 清理 ----------

    @Test
    @DisplayName("cleanupStaleTasks - 仅将非终态任务置 FAILED 且 counted=0，终态不可逆")
    void cleanupStaleTasks_failsOnlyNonTerminal() {
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(2);

        int rows = service.cleanupStaleTasks(java.time.Duration.ofHours(24));

        assertThat(rows).isEqualTo(2);
        ArgumentCaptor<UpdateWrapper> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(taskDao).update(isNull(), captor.capture());
        assertThat(captor.getValue().getSqlSegment()).contains("status IN");
        assertThat(captor.getValue().getParamNameValuePairs())
                .containsValue(ImageGenTaskStatus.FAILED.name())
                .containsValue("任务超时未完成")
                .containsValue(0);
    }

    @Test
    @DisplayName("createTask - 按 petId+userId+未删除解析宠物，越权/不存在/已删除统一抛 PET_NOT_FOUND")
    void createTask_petQueryFiltersDeletedPets() {
        when(petDao.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.PET_NOT_FOUND);

        ArgumentCaptor<QueryWrapper<PetEntity>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(petDao).selectOne(captor.capture());
        assertThat(captor.getValue().getSqlSegment())
                .contains("id =")
                .contains("user_id =")
                .contains("deleted_at =");
    }

    @Test
    @DisplayName("createTask - petId 为空时拒绝（必填，不做全量兜底）")
    void createTask_blankPetId_rejected() {
        assertThatThrownBy(() -> service.createTask(USER_ID, " ", PHOTO_URL, null, null))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.PET_NOT_FOUND);
    }

    private static PetEntity eggPet() {
        PetEntity pet = new PetEntity();
        pet.setId("pet-1");
        pet.setUserId(USER_ID);
        pet.setPrototype("锦鲤");
        pet.setSource("FREE");
        pet.setHatchStatus("EGG");
        return pet;
    }

    private static PetEntity pet() {
        PetEntity pet = new PetEntity();
        pet.setId("pet-1");
        pet.setUserId(USER_ID);
        pet.setPrototype("锦鲤");
        pet.setHatchStatus("HATCHED");
        return pet;
    }

    private static ImageGenTaskEntity task(Long id, String status) {
        ImageGenTaskEntity task = new ImageGenTaskEntity();
        task.setId(id);
        task.setUserId(USER_ID);
        task.setPetId("pet-1");
        task.setStatus(status);
        task.setScene("portrait");
        return task;
    }

    @Test
    void evaluationQuotaStillUsesRealPhotoReviewAndExposesFailureOnlyToEvaluator() {
        ReflectionTestUtils.setField(service, "evalPolicy",
                new ImageGenEvalPolicy(true, "1001", 6000, "2026-12-18T00:00:00Z"));
        assertThat(service.evaluationActive(USER_ID)).isTrue();
        assertThat(service.evaluationActive(1002L)).isFalse();
        when(petDao.selectOne(any())).thenReturn(pet());
        when(taskDao.selectCount(any())).thenReturn(3L, 0L);
        WechatUserEntity user = new WechatUserEntity();
        user.setOpenid("test-user");
        when(wechatUserDao.selectOne(any())).thenReturn(user);
        when(mediaCheckService.mediaCheckAsync(PHOTO_URL, "test-user")).thenReturn("test-trace");
        assertThat(service.createTask(USER_ID, PET_ID, PHOTO_URL, null, REQUEST_ID).getStatus()).isEqualTo("PENDING");
        verify(mediaCheckService).mediaCheckAsync(PHOTO_URL, "test-user");

        ImageGenTaskEntity failed = task(71L, "FAILED");
        failed.setUserId(USER_ID);
        failed.setFailureCode("MODEL_REJECTED");
        when(taskDao.selectOne(any())).thenReturn(failed);
        assertThat(service.getTask(USER_ID, 71L).getFailureCode()).isEqualTo("MODEL_REJECTED");
        failed.setUserId(1002L);
        assertThat(service.getTask(1002L, 71L).getFailureCode()).isNull();
        ReflectionTestUtils.setField(service, "skipMediaCheck", true);
        assertThat(service.evaluationActive(USER_ID)).isFalse();
    }
}
