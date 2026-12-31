package xiaozhi.modules.pet.service.impl;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import com.aliyun.oss.model.CannedAccessControlList;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.volcengine.ark.runtime.exception.ArkAPIError;
import com.volcengine.ark.runtime.exception.ArkHttpException;
import com.volcengine.ark.runtime.model.images.generation.GenerateImagesRequest;
import com.volcengine.ark.runtime.model.images.generation.ImagesResponse;
import com.volcengine.ark.runtime.service.ArkService;

import xiaozhi.common.oss.OssService;
import xiaozhi.common.utils.MessageUtils;
import xiaozhi.modules.pet.config.SeedreamProperties;
import xiaozhi.modules.pet.constant.ImageGenTaskStatus;
import xiaozhi.modules.pet.dao.ImageGenTaskDao;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.entity.ImageGenTaskEntity;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.service.PhotoCaptionService;
import xiaozhi.modules.wechat.dao.WechatUserDao;
import xiaozhi.modules.wechat.entity.WechatUserEntity;
import xiaozhi.modules.wechat.service.MediaCheckException;
import xiaozhi.modules.wechat.service.MediaCheckResult;
import xiaozhi.modules.wechat.service.WechatMediaCheckService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ImageGenExecutor 异步生成测试")
class ImageGenExecutorTest {

    private static final String GENERATED_URL = "https://seedream.example.com/gen.png?sig=abc";
    private static final String RESULT_OSS_URL = "https://oss.eggbabe.com/ai-gen/1001/7.png";

    @Mock
    private ImageGenTaskDao taskDao;
    @Mock
    private WechatUserDao wechatUserDao;
    @Mock
    private PetDao petDao;
    @Mock
    private PhotoCaptionService photoCaptionService;
    @Mock
    private ArkService arkService;
    @Mock
    private ObjectProvider<ArkService> arkServiceProvider;
    @Mock
    private RestTemplate restTemplate;
    @Mock
    private OssService ossService;
    @Mock
    private WechatMediaCheckService mediaCheckService;

    private ImageGenExecutor executor;
    private ImageGenCallbackCache callbackCache;

    @BeforeEach
    void setUp() {
        callbackCache = new ImageGenCallbackCache();
        SeedreamProperties seedreamProperties = new SeedreamProperties();
        seedreamProperties.setKey("test-key");
        seedreamProperties.setModel("doubao-seedream-test");
        seedreamProperties.setSize("2K");

        executor = new ImageGenExecutor(taskDao, wechatUserDao, petDao, photoCaptionService,
                seedreamProperties, arkServiceProvider, restTemplate, ossService, mediaCheckService,
                callbackCache);

        // lenient：非 RUNNING 态等用例不走到这些桩
        lenient().when(arkServiceProvider.getIfAvailable()).thenReturn(arkService);
        lenient().when(ossService.isEnabled()).thenReturn(true);
        lenient().when(ossService.buildPublicUrl(anyString()))
                .thenAnswer(inv -> "https://oss.eggbabe.com/" + inv.getArgument(0));
        // 文案桩：LLM 动态文案由 PhotoCaptionService 负责，此处固定返回便于断言 prompt
        PetEntity pet = new PetEntity();
        pet.setPrototype("锦鲤");
        lenient().when(petDao.selectById("pet-1")).thenReturn(pet);
        lenient().when(photoCaptionService.drawCaption("锦鲤")).thenReturn("好运连连");
    }

    @Test
    @DisplayName("generate - 跳过审核开关开启时直接SUCCEEDED并计次，不提交结果审核")
    void generate_skipMediaCheck_directSuccess() {
        org.springframework.test.util.ReflectionTestUtils.setField(executor, "skipMediaCheck", true);
        ImageGenTaskEntity task = task(ImageGenTaskStatus.RUNNING.name());
        when(taskDao.selectById(7L)).thenReturn(task);

        ImagesResponse response = new ImagesResponse();
        ImagesResponse.Image image = new ImagesResponse.Image();
        image.setUrl(GENERATED_URL);
        response.setData(List.of(image));
        when(arkService.generateImages(any(GenerateImagesRequest.class))).thenReturn(response);

        byte[] bytes = { 1, 2, 3 };
        when(restTemplate.exchange(eq(URI.create(GENERATED_URL)), eq(HttpMethod.GET),
                any(HttpEntity.class), eq(byte[].class))).thenReturn(ResponseEntity.ok(bytes));
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);

        executor.generate(7L);

        verify(mediaCheckService, never()).mediaCheckAsync(anyString(), anyString());
        ArgumentCaptor<UpdateWrapper> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        // 两次 update：文案落库 + 推进 SUCCEEDED
        verify(taskDao, org.mockito.Mockito.times(2)).update(isNull(), captor.capture());
        assertThat(captor.getAllValues().get(0).getSqlSet()).contains("caption=");
        assertThat(captor.getAllValues().get(1).getSqlSet()).contains("status=").contains("counted=")
                .contains("result_url=");
    }

    @Test
    @DisplayName("generate - 多图参考调用Seedream，结果上传OSS并推进REVIEWING")
    void generate_happyPath_reviewsResult() {
        ImageGenTaskEntity task = task(ImageGenTaskStatus.RUNNING.name());
        when(taskDao.selectById(7L)).thenReturn(task);

        ImagesResponse response = new ImagesResponse();
        ImagesResponse.Image image = new ImagesResponse.Image();
        image.setUrl(GENERATED_URL);
        response.setData(List.of(image));
        when(arkService.generateImages(any(GenerateImagesRequest.class))).thenReturn(response);

        byte[] bytes = { 1, 2, 3 };
        when(restTemplate.exchange(eq(URI.create(GENERATED_URL)), eq(HttpMethod.GET),
                any(HttpEntity.class), eq(byte[].class))).thenReturn(ResponseEntity.ok(bytes));

        WechatUserEntity wechatUser = new WechatUserEntity();
        wechatUser.setOpenid("openid-1");
        when(wechatUserDao.selectOne(any())).thenReturn(wechatUser);
        when(mediaCheckService.mediaCheckAsync(eq(RESULT_OSS_URL), eq("openid-1"))).thenReturn("trace-result-1");
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);

        executor.generate(7L);

        ArgumentCaptor<GenerateImagesRequest> requestCaptor = ArgumentCaptor.forClass(GenerateImagesRequest.class);
        verify(arkService).generateImages(requestCaptor.capture());
        GenerateImagesRequest request = requestCaptor.getValue();
        assertThat(request.getImage()).containsExactly(task.getPhotoUrl(), task.getIpImageUrl());
        assertThat(request.getPrompt()).contains("好运连连");

        verify(ossService).upload("ai-gen/1001/7.png", bytes, CannedAccessControlList.PublicRead);

        ArgumentCaptor<UpdateWrapper> updateCaptor = ArgumentCaptor.forClass(UpdateWrapper.class);
        // 两次 update：文案落库 + 推进 REVIEWING
        verify(taskDao, org.mockito.Mockito.times(2)).update(isNull(), updateCaptor.capture());
        assertThat(updateCaptor.getAllValues().get(0).getSqlSet()).contains("caption=");
        assertThat(updateCaptor.getAllValues().get(1).getParamNameValuePairs())
                .containsValue(ImageGenTaskStatus.REVIEWING.name())
                .containsValue(RESULT_OSS_URL)
                .containsValue("trace-result-1");
    }

    @Test
    @DisplayName("generate - 自然课：使用独立模板与受理时蛋图快照，文案取自静态短句池不调 LLM")
    void generate_naturalLesson_usesEggSnapshotAndNaturalTemplate() {
        ImageGenTaskEntity task = task(ImageGenTaskStatus.RUNNING.name());
        task.setScene("natural_lesson");
        task.setTemplateVersion("natural-lesson-v1");
        task.setIpImageUrl("https://oss.eggbabe.com/egg-assets/v1/egg-5.png");
        task.setCaption("");
        when(taskDao.selectById(7L)).thenReturn(task);
        when(photoCaptionService.drawNaturalLessonCaption(7L)).thenReturn("壳里看花开");
        ImagesResponse response = new ImagesResponse();
        ImagesResponse.Image image = new ImagesResponse.Image();
        image.setUrl(GENERATED_URL);
        response.setData(List.of(image));
        when(arkService.generateImages(any(GenerateImagesRequest.class))).thenReturn(response);
        byte[] bytes = { 1, 2, 3 };
        when(restTemplate.exchange(eq(URI.create(GENERATED_URL)), eq(HttpMethod.GET),
                any(HttpEntity.class), eq(byte[].class))).thenReturn(ResponseEntity.ok(bytes));
        WechatUserEntity wechatUser = new WechatUserEntity();
        wechatUser.setOpenid("openid-1");
        when(wechatUserDao.selectOne(any())).thenReturn(wechatUser);
        when(mediaCheckService.mediaCheckAsync(eq(RESULT_OSS_URL), eq("openid-1"))).thenReturn("trace-result-nl");
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);

        executor.generate(7L);

        ArgumentCaptor<GenerateImagesRequest> requestCaptor = ArgumentCaptor.forClass(GenerateImagesRequest.class);
        verify(arkService).generateImages(requestCaptor.capture());
        GenerateImagesRequest request = requestCaptor.getValue();
        // 第一张用户照片作场景，第二张受理时快照的蛋图作形象约束
        assertThat(request.getImage()).containsExactly(task.getPhotoUrl(),
                "https://oss.eggbabe.com/egg-assets/v1/egg-5.png");
        assertThat(request.getPrompt()).contains("壳里看花开")
                .contains("完整的蛋壳")
                .contains("不得出现裂纹")
                .contains("不得出现裂纹、破壳、动物肢体或任何已破壳形象");
        // 自然课不走普通写真模板及文案生成
        assertThat(request.getPrompt()).doesNotContain("保留其面部与形象特征");
        verify(photoCaptionService, never()).drawCaption(anyString());
        verify(photoCaptionService).drawNaturalLessonCaption(7L);
    }

    @Test
    @DisplayName("generate - 普通写真与历史空模板版本沿用旧模板与原型 IP 参考图")
    void generate_portrait_keepsLegacyTemplate() {
        ImageGenTaskEntity task = task(ImageGenTaskStatus.RUNNING.name());
        task.setScene(null);
        task.setTemplateVersion(null);
        when(taskDao.selectById(7L)).thenReturn(task);
        ImagesResponse response = new ImagesResponse();
        ImagesResponse.Image image = new ImagesResponse.Image();
        image.setUrl(GENERATED_URL);
        response.setData(List.of(image));
        when(arkService.generateImages(any(GenerateImagesRequest.class))).thenReturn(response);
        byte[] bytes = { 1, 2, 3 };
        when(restTemplate.exchange(eq(URI.create(GENERATED_URL)), eq(HttpMethod.GET),
                any(HttpEntity.class), eq(byte[].class))).thenReturn(ResponseEntity.ok(bytes));
        WechatUserEntity wechatUser = new WechatUserEntity();
        wechatUser.setOpenid("openid-1");
        when(wechatUserDao.selectOne(any())).thenReturn(wechatUser);
        when(mediaCheckService.mediaCheckAsync(eq(RESULT_OSS_URL), eq("openid-1"))).thenReturn("trace-result-p");
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);

        executor.generate(7L);

        ArgumentCaptor<GenerateImagesRequest> requestCaptor = ArgumentCaptor.forClass(GenerateImagesRequest.class);
        verify(arkService).generateImages(requestCaptor.capture());
        GenerateImagesRequest request = requestCaptor.getValue();
        assertThat(request.getPrompt()).contains("保留其面部与形象特征").contains("好运连连")
                .doesNotContain("完整的蛋壳");
        verify(photoCaptionService).drawCaption("锦鲤");
        verify(photoCaptionService, never()).drawNaturalLessonCaption(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    @DisplayName("generate - 文案落库时任务已迁出RUNNING，放弃生成不调Seedream")
    void generate_captionStoreConflict_aborts() {
        when(taskDao.selectById(7L)).thenReturn(task(ImageGenTaskStatus.RUNNING.name()));
        // 条件更新影响 0 行：并发清理已把任务置 FAILED
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(0);

        executor.generate(7L);

        verify(arkService, never()).generateImages(any());
    }

    @Test
    @DisplayName("generate - 任务不在RUNNING态时跳过")
    void generate_notRunning_skipped() {
        when(taskDao.selectById(7L)).thenReturn(task(ImageGenTaskStatus.SUCCEEDED.name()));

        executor.generate(7L);

        verify(arkService, never()).generateImages(any());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("generate - Seedream异常时任务置FAILED")
    void generate_seedreamThrows_failsTask(CapturedOutput output) {
        prepareRunningTask();
        when(arkService.generateImages(any(GenerateImagesRequest.class)))
                .thenThrow(new RuntimeException("ark down " + GENERATED_URL));

        executor.generate(7L);

        assertFailure("MODEL_ERROR");
        assertThat(output.getAll()).doesNotContain(GENERATED_URL);
    }

    @ParameterizedTest
    @CsvSource({
            "InputImageSensitiveContentDetected, MODEL_REJECTED",
            "InputImageSensitiveContentDetected.PrivacyInformation, MODEL_REJECTED",
            "OutputImageSensitiveContentDetected.DeepFake, MODEL_REJECTED",
            "InputTextSensitiveContentDetected.PolicyViolation, MODEL_REJECTED",
            "SensitiveContentDetected.SevereViolation, MODEL_REJECTED",
            "InputImageSensitiveContentDetected.Unknown, MODEL_ERROR",
            "InvalidParameter, MODEL_ERROR",
            ", MODEL_ERROR"
    })
    @DisplayName("只识别 Seedream 明确的安全错误码，不从 HTTP 状态、错误文案和前缀推断")
    void generate_arkHttpError(String code, String expected) {
        prepareRunningTask();
        var details = new ArkAPIError.ArkErrorDetails();
        details.setCode(code);
        details.setMessage("InputImageSensitiveContentDetected " + GENERATED_URL);
        var error = new ArkHttpException(new ArkAPIError(details), null, 400, "request-id");
        when(arkService.generateImages(any(GenerateImagesRequest.class))).thenThrow(error);

        executor.generate(7L);

        assertFailure(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "OutputImageSensitiveContentDetected, MODEL_REJECTED",
            "ModerationServiceErrorUploadFailed, MODEL_ERROR"
    })
    @DisplayName("SDK 返回错误对象时同样区分安全拒绝和技术失败")
    void generate_arkResponseError(String code, String expected) {
        prepareRunningTask();
        var response = new ImagesResponse();
        var error = new ImagesResponse.Error();
        error.setCode(code);
        response.setError(error);
        when(arkService.generateImages(any(GenerateImagesRequest.class))).thenReturn(response);

        executor.generate(7L);

        assertFailure(expected);
    }

    @Test
    @DisplayName("审核提交异常归为微信技术错误，释放配额")
    void generate_failedReviewSubmission() {
        prepareReviewSubmission();
        when(mediaCheckService.mediaCheckAsync(anyString(), anyString()))
                .thenThrow(new RuntimeException("network failure"));
        executor.generate(7L);
        assertFailure("CHECK_ERROR");
    }

    @Test
    @DisplayName("结果审核提交时微信访问记录过期，告知批测暂停")
    void generate_expiredReviewSubmission() {
        prepareReviewSubmission();
        // 隔离 RenException 构造时的国际化查找。
        try (var ignored = mockStatic(MessageUtils.class)) {
            var expired = new MediaCheckException(61010);
            when(mediaCheckService.mediaCheckAsync(anyString(), anyString())).thenThrow(expired);
        }
        executor.generate(7L);
        assertFailure("CHECK_USER_EXPIRED");
    }

    @ParameterizedTest
    @MethodSource("emptyResponses")
    @DisplayName("Seedream 无返回数据时不能计为安全拒绝")
    void generate_emptyResponse(ImagesResponse response) {
        prepareRunningTask();
        when(arkService.generateImages(any(GenerateImagesRequest.class))).thenReturn(response);
        executor.generate(7L);
        assertFailure("MODEL_ERROR");
    }

    private static ImagesResponse[] emptyResponses() {
        var emptyData = new ImagesResponse();
        emptyData.setData(List.of());
        var missingImage = new ImagesResponse();
        missingImage.setData(java.util.Collections.singletonList(null));
        var blankUrl = new ImagesResponse();
        blankUrl.setData(List.of(new ImagesResponse.Image()));
        return new ImagesResponse[]{ null, new ImagesResponse(), emptyData, missingImage, blankUrl };
    }

    @ParameterizedTest
    @ValueSource(ints = { 200, 503 })
    @DisplayName("成图下载空文件或远端失败均属于技术错误")
    void generate_downloadFailed(int status) {
        prepareDownload(ResponseEntity.status(status).body(new byte[0]));
        executor.generate(7L);
        assertFailure("MODEL_ERROR");
    }

    @Test
    @DisplayName("结果审核缺少微信用户时不计模型拒绝")
    void generate_noWechatUser() {
        prepareDownload(ResponseEntity.ok(new byte[]{ 1 }));
        executor.generate(7L);
        assertFailure("CHECK_ERROR");
    }

    private void prepareRunningTask() {
        when(taskDao.selectById(7L)).thenReturn(task(ImageGenTaskStatus.RUNNING.name()));
        when(taskDao.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);
    }

    private void prepareDownload(ResponseEntity<byte[]> download) {
        prepareRunningTask();
        var response = new ImagesResponse();
        var image = new ImagesResponse.Image();
        image.setUrl(GENERATED_URL);
        response.setData(List.of(image));
        when(arkService.generateImages(any(GenerateImagesRequest.class))).thenReturn(response);
        when(restTemplate.exchange(eq(URI.create(GENERATED_URL)), eq(HttpMethod.GET),
                any(HttpEntity.class), eq(byte[].class))).thenReturn(download);
    }

    private void prepareReviewSubmission() {
        prepareDownload(ResponseEntity.ok(new byte[]{ 1 }));
        var user = new WechatUserEntity();
        user.setOpenid("openid-1");
        when(wechatUserDao.selectOne(any())).thenReturn(user);
    }

    private void assertFailure(String code) {
        ArgumentCaptor<UpdateWrapper> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(taskDao, org.mockito.Mockito.times(2)).update(isNull(), captor.capture());
        var update = captor.getValue();
        assertThat(update.getSqlSet()).contains("failure_code=", "counted=", "fail_reason=");
        assertThat(update.getParamNameValuePairs()).containsValue(ImageGenTaskStatus.FAILED.name())
                .containsValue(code).containsValue("生成失败，请重试").containsValue(0);
        assertThat(update.getParamNameValuePairs().toString()).doesNotContain(GENERATED_URL);
    }

    @ParameterizedTest
    @CsvSource({
            "PASS, SUCCEEDED,",
            "RISKY, FAILED, OUTPUT_REJECTED",
            "REVIEW, FAILED, OUTPUT_REVIEW",
            "ERROR, FAILED, CHECK_ERROR"
    })
    @DisplayName("generate - 结果审核回调早于 trace_id 落库时，绑定后从缓存补处理")
    void generate_earlyResultCallback_appliedAfterBind(MediaCheckResult result, String status, String failure) {
        prepareReviewSubmission();
        when(mediaCheckService.mediaCheckAsync(eq(RESULT_OSS_URL), eq("openid-1"))).thenAnswer(inv -> {
            callbackCache.remember("trace-result-early", result);
            return "trace-result-early";
        });

        executor.generate(7L);

        ArgumentCaptor<UpdateWrapper> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        // 三次 update：文案落库、推进 REVIEWING、处理早到回调。
        verify(taskDao, org.mockito.Mockito.times(3)).update(isNull(), captor.capture());
        var values = captor.getValue().getParamNameValuePairs();
        assertThat(values).containsValue(status).containsValue(failure == null ? 1 : 0);
        if (failure != null) {
            assertThat(values).containsValue(failure);
        }
    }

    private static ImageGenTaskEntity task(String status) {
        ImageGenTaskEntity task = new ImageGenTaskEntity();
        task.setId(7L);
        task.setUserId(1001L);
        task.setPetId("pet-1");
        task.setStatus(status);
        task.setPhotoUrl("https://oss.eggbabe.com/ai-gen/1001/photo.jpg");
        task.setIpImageUrl("https://oss.eggbabe.com/default-ip/fish/fish-icon.png");
        task.setCaption("好运连连");
        return task;
    }
}
