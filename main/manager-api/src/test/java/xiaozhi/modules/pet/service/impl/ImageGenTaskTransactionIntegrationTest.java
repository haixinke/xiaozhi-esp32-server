package xiaozhi.modules.pet.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionTemplate;

import liquibase.integration.spring.SpringLiquibase;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import xiaozhi.common.config.AliyunOssProperties;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.support.MessageSourceMockSupport;
import xiaozhi.modules.pet.config.ImageGenEvalPolicy;
import xiaozhi.modules.pet.config.NaturalLessonPolicy;
import xiaozhi.modules.pet.config.PetEggAssetResolver;
import xiaozhi.modules.pet.config.PetEggAssetsProperties;
import xiaozhi.modules.pet.constant.ImageGenTaskStatus;
import xiaozhi.modules.pet.service.PetEncounterService;
import xiaozhi.modules.pet.dao.ImageGenTaskDao;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.entity.ImageGenTaskEntity;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.vo.ImageGenTaskVO;
import xiaozhi.modules.wechat.dao.WechatUserDao;
import xiaozhi.modules.wechat.entity.WechatUserEntity;
import xiaozhi.modules.wechat.service.MediaCheckResult;
import xiaozhi.modules.wechat.service.WechatMediaCheckService;

/**
 * 共享写真配额与幂等的真实 MySQL 事务集成测试。
 *
 * <p>独立 MySQL 8.4 容器 + 完整 Liquibase 变更日志 + 真实事务与账号行锁，
 * 验证并发争抢最后额度、失败释放、跨日归创建日与幂等重放/冲突。不连接开发库。
 */
@Testcontainers
@DisplayName("AI生图任务配额与幂等真实事务集成测试")
class ImageGenTaskTransactionIntegrationTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("ai_image_task_isolated_test")
            .withCommand("--log-bin-trust-function-creators=1");

    private static final Long USER_ID = 1001L;
    private static final String PET_ID = "pet-hatched-1";
    private static final String OSS_BASE = "https://oss.eggbabe.com";
    private static final String PHOTO_URL =
            OSS_BASE + "/ai-gen/" + USER_ID + "/0123456789abcdef0123456789abcdef.jpg";

    private static DataSource dataSource;
    private static JdbcTemplate jdbc;
    private static ImageGenTaskDao taskDao;
    private static PetDao petDao;
    private static WechatUserDao wechatUserDao;
    private static WechatMediaCheckService mediaCheckService;
    private static ImageGenExecutor imageGenExecutor;
    private static PetEncounterService petEncounterService;
    private static PetEggAssetResolver petEggAssetResolver;
    private static MutableClock clock;
    private static AtomicInteger traceSeq;
    private static PlatformTransactionManager transactionManager;

    private ImageGenTaskServiceImpl service;

    @BeforeAll
    static void setUpDatabase() throws Exception {
        MessageSourceMockSupport.install();
        DriverManagerDataSource ds = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        SpringLiquibase liquibase = new SpringLiquibase();
        liquibase.setDataSource(ds);
        liquibase.setChangeLog("classpath:/db/changelog/db.changelog-master.yaml");
        liquibase.afterPropertiesSet();
        dataSource = ds;
        jdbc = new JdbcTemplate(ds);

        MybatisSqlSessionFactoryBean factoryBean = new MybatisSqlSessionFactoryBean();
        factoryBean.setDataSource(ds);
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        factoryBean.setConfiguration(configuration);
        GlobalConfig globalConfig = new GlobalConfig();
        globalConfig.setDbConfig(new GlobalConfig.DbConfig());
        factoryBean.setGlobalConfig(globalConfig);
        SqlSessionFactory factory = factoryBean.getObject();
        factory.getConfiguration().addMapper(ImageGenTaskDao.class);
        factory.getConfiguration().addMapper(PetDao.class);
        SqlSessionTemplate sqlSession = new SqlSessionTemplate(factory);
        taskDao = sqlSession.getMapper(ImageGenTaskDao.class);
        petDao = sqlSession.getMapper(PetDao.class);
        transactionManager = new DataSourceTransactionManager(ds);

        wechatUserDao = mock(WechatUserDao.class);
        WechatUserEntity wechatUser = new WechatUserEntity();
        wechatUser.setOpenid("openid-1");
        when(wechatUserDao.selectOne(org.mockito.ArgumentMatchers.any())).thenReturn(wechatUser);
        mediaCheckService = mock(WechatMediaCheckService.class);
        imageGenExecutor = mock(ImageGenExecutor.class);
        clock = new MutableClock();
        PetEggAssetsProperties eggProperties = new PetEggAssetsProperties();
        java.util.Map<String, String> assets = new java.util.LinkedHashMap<>();
        for (int i = 0; i <= 6; i++) {
            assets.put("egg-" + i, "https://oss.eggbabe.com/egg-assets/v1/egg-" + i + ".png");
        }
        eggProperties.setEggAssets(assets);
        petEggAssetResolver = new PetEggAssetResolver(eggProperties);
        petEncounterService = mock(PetEncounterService.class);
        when(petEncounterService.resolveEggAssetKey(org.mockito.ArgumentMatchers.any(PetEntity.class)))
                .thenReturn("egg-0");
    }

    @AfterAll
    static void cleanUp() {
        if (dataSource instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception ignored) {
                // 容器随测试结束销毁
            }
        }
    }

    @BeforeEach
    void resetFixtures() {
        jdbc.update("DELETE FROM ai_image_task");
        jdbc.update("DELETE FROM ai_pet");
        jdbc.update("DELETE FROM sys_user");
        jdbc.update("INSERT INTO sys_user(id, username) VALUES (?, ?)", USER_ID, "test-user");
        insertPet();
        traceSeq = new AtomicInteger();
        clock.current = Instant.parse("2026-12-17T04:00:00Z"); // 上海 12:00
        org.mockito.Mockito.reset(mediaCheckService, imageGenExecutor);
        when(mediaCheckService.mediaCheckAsync(anyString(), anyString()))
                .thenAnswer(inv -> "trace-" + traceSeq.incrementAndGet());
        org.mockito.Mockito.reset(petEncounterService);
        when(petEncounterService.resolveEggAssetKey(org.mockito.ArgumentMatchers.any(PetEntity.class)))
                .thenAnswer(inv -> {
                    PetEntity pet = inv.getArgument(0);
                    if (pet != null && "pet-egg-noasset".equals(pet.getId())) {
                        return null;
                    }
                    return pet != null && pet.getId() != null && pet.getId().startsWith("pet-egg-")
                            ? "egg-2" : "egg-0";
                });

        AliyunOssProperties ossProperties = new AliyunOssProperties();
        ossProperties.setPublicUrl(OSS_BASE);
        service = new ImageGenTaskServiceImpl(petDao, wechatUserDao, mediaCheckService, ossProperties,
                imageGenExecutor, new ImageGenCallbackCache(), new ImageGenEvalPolicy(false, "", 6000, ""),
                new NaturalLessonPolicy(false),
                petEncounterService, petEggAssetResolver, transactionManager, clock);
        ReflectionTestUtils.setField(service, "baseDao", taskDao);
        ReflectionTestUtils.setField(service, "dailyLimit", 3);
        ReflectionTestUtils.setField(service, "naturalLessonPolicy", new NaturalLessonPolicy(false));
    }

    @Test
    @DisplayName("评测第四张仍经真实事务预占，回调异常可查，过期后仅能重放旧任务")
    void limitedTimeEvaluation() {
        ReflectionTestUtils.setField(service, "evalPolicy",
                new ImageGenEvalPolicy(true, String.valueOf(USER_ID), 6000, "2026-12-17T04:10:00Z"));
        for (int i = 0; i < 3; i++) {
            service.createTask(USER_ID, PET_ID, PHOTO_URL, null, UUID.randomUUID().toString());
        }
        String request = UUID.randomUUID().toString();
        var fourth = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, request);
        Long id = Long.valueOf(fourth.getTaskId());
        assertThat(fourth.getStatus()).isEqualTo("PENDING");
        service.handleMediaCheckResult(taskDao.selectById(id).getPhotoTraceId(), MediaCheckResult.ERROR);
        assertThat(service.getTask(USER_ID, id).getFailureCode()).isEqualTo("CHECK_ERROR");
        clock.current = Instant.parse("2026-12-17T04:10:00Z");
        assertThat(service.evaluationActive(USER_ID)).isFalse();
        assertThat(service.getTask(USER_ID, id).getFailureCode()).isNull();
        assertThat(service.createTask(USER_ID, PET_ID, PHOTO_URL, null, request).getTaskId())
                .isEqualTo(fourth.getTaskId());
        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, null, UUID.randomUUID().toString()))
                .isInstanceOfSatisfying(RenException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.IMAGE_GEN_QUOTA_EXCEEDED));
        verify(mediaCheckService, org.mockito.Mockito.times(4)).mediaCheckAsync(anyString(), anyString());
    }

    private void enableNaturalLesson() {
        ReflectionTestUtils.setField(service, "naturalLessonPolicy", new NaturalLessonPolicy(true));
    }

    private void insertEggPet(String petId, long userId, String source, String hatchStatus, long deletedAt) {
        PetEntity pet = new PetEntity();
        pet.setId(petId);
        pet.setUserId(userId);
        // 与基础夹具（用户 1001 的锦鲤已破壳宠物）区分原型，避免同账号同原型唯一约束冲突
        pet.setPrototype("玉兔");
        pet.setSource(source);
        pet.setHatchStatus(hatchStatus);
        pet.setDeletedAt(deletedAt);
        pet.setAcceleratedMinutes(0);
        pet.setHatchStartTime(new java.util.Date());
        pet.setExpectedHatchTime(new java.util.Date());
        pet.setCreateDate(new java.util.Date());
        petDao.insert(pet);
    }

    @Test
    @DisplayName("普通写真与自然课争抢最后一个名额：并发提交不同请求只受理一个")
    void portraitAndNaturalLesson_lastSlot_acceptedOnce() throws Exception {
        enableNaturalLesson();
        insertEggPet("pet-egg-1", USER_ID, "FREE", "EGG", 0L);
        ReflectionTestUtils.setField(service, "dailyLimit", 1);
        String eggRequestId = UUID.randomUUID().toString();
        String portraitRequestId = UUID.randomUUID().toString();

        List<Object> results = concurrently(2, index -> index == 0
                ? service.createTask(USER_ID, PET_ID, PHOTO_URL, null, portraitRequestId)
                : service.createTask(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson", eggRequestId));

        long accepted = results.stream().filter(value -> value instanceof ImageGenTaskVO).count();
        assertThat(accepted).isEqualTo(1);
        List<RenException> failures = results.stream()
                .filter(value -> value instanceof RenException)
                .map(value -> (RenException) value)
                .toList();
        assertThat(failures).hasSize(1);
        assertThat(failures.get(0).getCode()).isEqualTo(ErrorCode.IMAGE_GEN_QUOTA_EXCEEDED);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_image_task WHERE user_id = ?",
                Integer.class, USER_ID)).isEqualTo(1);
        verify(mediaCheckService, org.mockito.Mockito.times(1)).mediaCheckAsync(anyString(), anyString());
    }

    @Test
    @DisplayName("自然课胜出失败后释放名额，普通写真或自然课均可重新申请")
    void naturalLessonFailure_releasesSharedQuota() {
        enableNaturalLesson();
        insertEggPet("pet-egg-1", USER_ID, "FREE", "EGG", 0L);
        ReflectionTestUtils.setField(service, "dailyLimit", 1);
        RenException submitFailure = new RenException(ErrorCode.IMAGE_GEN_CHECK_SUBMIT_FAILED);
        when(mediaCheckService.mediaCheckAsync(anyString(), anyString())).thenThrow(submitFailure);

        assertThatThrownBy(() -> service.createTask(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson",
                UUID.randomUUID().toString()))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_CHECK_SUBMIT_FAILED);
        ImageGenTaskEntity failed = taskDao.selectOne(
                new QueryWrapper<ImageGenTaskEntity>().eq("user_id", USER_ID));
        assertThat(failed.getStatus()).isEqualTo(ImageGenTaskStatus.FAILED.name());
        assertThat(failed.getCounted()).isZero();
        assertThat(failed.getScene()).isEqualTo("natural_lesson");

        org.mockito.Mockito.doReturn("trace-retry-2")
                .when(mediaCheckService).mediaCheckAsync(anyString(), anyString());
        ImageGenTaskVO portrait = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null);
        assertThat(portrait.getStatus()).isEqualTo(ImageGenTaskStatus.PENDING.name());
        assertThat(portrait.getScene()).isEqualTo("portrait");
    }

    @Test
    @DisplayName("跨宠物共享配额：自然课占满后普通写真同样被拒绝")
    void sharedQuotaAcrossPetsAndScenes() {
        enableNaturalLesson();
        insertEggPet("pet-egg-1", USER_ID, "NFC", "EGG", 0L);
        ReflectionTestUtils.setField(service, "dailyLimit", 1);

        ImageGenTaskVO egg = service.createTask(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson",
                UUID.randomUUID().toString());
        assertThat(egg.getScene()).isEqualTo("natural_lesson");

        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_QUOTA_EXCEEDED);
    }

    @Test
    @DisplayName("开关关闭/已破壳/未知场景/越权照片/已删除宠物/无素材/设备来源：不占额度不调用外部服务")
    void naturalLessonUnavailableRequests_noQuotaNoExternalCall() {
        enableNaturalLesson();
        // 同账号同原型只能有一只未删除宠物：同账号内用已破壳/已删除边界，其余反例分账号
        insertEggPet("pet-egg-1", USER_ID, "FREE", "EGG", 0L);
        insertEggPet("pet-egg-hatched", 2003L, "FREE", "HATCHED", 0L);
        insertEggPet("pet-egg-deleted", USER_ID, "FREE", "EGG", 123L);
        insertEggPet("pet-egg-device", 2005L, "DEVICE_BIRTH", "EGG", 0L);
        insertEggPet("pet-egg-other", 1002L, "FREE", "EGG", 0L);
        insertEggPet("pet-egg-noasset", 2006L, "FREE", "EGG", 0L);
        ReflectionTestUtils.setField(service, "dailyLimit", 1);

        // 已破壳：换一个已破壳宠物所在账号（来源 FREE 但状态不符）
        assertCreateFails(2003L, "pet-egg-hatched", photoUrlFor(2003L), "natural_lesson",
                ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
        // 已删除
        assertCreateFails(USER_ID, "pet-egg-deleted", PHOTO_URL, "natural_lesson", ErrorCode.PET_NOT_FOUND);
        // 他人宠物
        assertCreateFails(USER_ID, "pet-egg-other", PHOTO_URL, "natural_lesson", ErrorCode.PET_NOT_FOUND);
        // 设备出生来源
        assertCreateFails(2005L, "pet-egg-device", photoUrlFor(2005L), "natural_lesson",
                ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
        // 无素材
        assertCreateFails(2006L, "pet-egg-noasset", photoUrlFor(2006L), "natural_lesson",
                ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
        // 未知场景
        assertCreateFails(USER_ID, "pet-egg-1", PHOTO_URL, "unknown_scene", ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
        // 他人照片目录
        assertCreateFails(USER_ID, "pet-egg-1",
                OSS_BASE + "/ai-gen/2002/0123456789abcdef0123456789abcdef.jpg",
                "natural_lesson", ErrorCode.IMAGE_GEN_PHOTO_URL_INVALID);
        // 开关关闭
        ReflectionTestUtils.setField(service, "naturalLessonPolicy", new NaturalLessonPolicy(false));
        assertCreateFails(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson", ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_image_task",
                Integer.class)).isZero();
        verify(mediaCheckService, never()).mediaCheckAsync(anyString(), anyString());
        verify(imageGenExecutor, never()).generateAsync(anyLong());
    }

    @Test
    @DisplayName("自然课受理后开关关闭或宠物破壳：同 requestId 重放仍返回原任务，新请求被拒")
    void naturalLessonAccepted_replayAfterSwitchOffOrHatch() {
        enableNaturalLesson();
        insertEggPet("pet-egg-1", USER_ID, "FREE", "EGG", 0L);
        String requestId = UUID.randomUUID().toString();
        ImageGenTaskVO first = service.createTask(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson", requestId);
        assertThat(first.getScene()).isEqualTo("natural_lesson");

        // 受理后宠物破壳且开关关闭
        jdbc.update("UPDATE ai_pet SET hatch_status = 'HATCHED' WHERE id = 'pet-egg-1'");
        ReflectionTestUtils.setField(service, "naturalLessonPolicy", new NaturalLessonPolicy(false));

        ImageGenTaskVO replay = service.createTask(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson", requestId);
        assertThat(replay.getTaskId()).isEqualTo(first.getTaskId());
        assertThat(replay.getScene()).isEqualTo("natural_lesson");

        assertThatThrownBy(() -> service.createTask(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson",
                UUID.randomUUID().toString()))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_SCENE_UNAVAILABLE);
        // 同 requestId 不同照片仍按幂等冲突
        assertThatThrownBy(() -> service.createTask(USER_ID, "pet-egg-1",
                OSS_BASE + "/ai-gen/" + USER_ID + "/ffffffffffffffffffffffffffffffff.jpg",
                "natural_lesson", requestId))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_REQUEST_CONFLICT);
    }

    @Test
    @DisplayName("自然课任务完整双重审核链路：照片通过→生成→结果通过成功计次；回调重复/乱序/迟到保持终态")
    void naturalLessonDoubleReviewLifecycle_andIdempotentCallbacks() {
        enableNaturalLesson();
        insertEggPet("pet-egg-1", USER_ID, "FREE", "EGG", 0L);
        ReflectionTestUtils.setField(service, "dailyLimit", 1);
        ImageGenTaskVO vo = service.createTask(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson",
                UUID.randomUUID().toString());
        Long taskId = Long.valueOf(vo.getTaskId());
        ImageGenTaskEntity pending = taskDao.selectById(taskId);
        assertThat(pending.getStatus()).isEqualTo(ImageGenTaskStatus.PENDING.name());
        String photoTrace = pending.getPhotoTraceId();
        assertThat(photoTrace).isNotBlank();

        // 重复照片通过回调：仅一次迁移 RUNNING 并仅触发一次生成
        service.handleMediaCheckResult(photoTrace, MediaCheckResult.PASS);
        service.handleMediaCheckResult(photoTrace, MediaCheckResult.PASS);
        assertThat(taskDao.selectById(taskId).getStatus()).isEqualTo(ImageGenTaskStatus.RUNNING.name());
        verify(imageGenExecutor, org.mockito.Mockito.times(1)).generateAsync(taskId);

        // 生成完成后进入结果审核
        jdbc.update("UPDATE ai_image_task SET status = 'REVIEWING', result_url = ?, result_trace_id = ? WHERE id = ?",
                OSS_BASE + "/ai-gen/" + USER_ID + "/" + taskId + ".png", "trace-result-nl", taskId);
        // 乱序/迟到：把照片通过回调再次重推不影响 REVIEWING
        service.handleMediaCheckResult(photoTrace, MediaCheckResult.PASS);
        assertThat(taskDao.selectById(taskId).getStatus()).isEqualTo(ImageGenTaskStatus.REVIEWING.name());
        // 结果审核通过：SUCCEEDED + counted=1，重复通过不重复计次
        service.handleMediaCheckResult("trace-result-nl", MediaCheckResult.PASS);
        service.handleMediaCheckResult("trace-result-nl", MediaCheckResult.PASS);
        ImageGenTaskEntity succeeded = taskDao.selectById(taskId);
        assertThat(succeeded.getStatus()).isEqualTo(ImageGenTaskStatus.SUCCEEDED.name());
        assertThat(succeeded.getCounted()).isEqualTo(1);
        // 终态后迟到驳回不改变结果
        service.handleMediaCheckResult("trace-result-nl", MediaCheckResult.RISKY);
        assertThat(taskDao.selectById(taskId).getStatus()).isEqualTo(ImageGenTaskStatus.SUCCEEDED.name());
        assertThat(taskDao.selectById(taskId).getCounted()).isEqualTo(1);
        assertThat(service.getTask(USER_ID, taskId).getResultUrl()).isNotBlank();
        assertThat(service.gallery(USER_ID, "pet-egg-1", 1, 10).getTotal()).isEqualTo(1);

        // 宠物破壳后查询仍可回看；删除后按不存在处理
        jdbc.update("UPDATE ai_pet SET hatch_status = 'HATCHED' WHERE id = 'pet-egg-1'");
        assertThat(service.getTask(USER_ID, taskId).getStatus()).isEqualTo(ImageGenTaskStatus.SUCCEEDED.name());
        jdbc.update("UPDATE ai_pet SET deleted_at = 12345 WHERE id = 'pet-egg-1'");
        assertThatThrownBy(() -> service.getTask(USER_ID, taskId))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_TASK_NOT_FOUND);
    }

    @Test
    @DisplayName("自然课结果审核驳回：FAILED 不计次并释放预占，之后可重新申请")
    void naturalLessonResultRejected_releasesQuota() {
        enableNaturalLesson();
        insertEggPet("pet-egg-1", USER_ID, "FREE", "EGG", 0L);
        ReflectionTestUtils.setField(service, "dailyLimit", 1);
        ImageGenTaskVO vo = service.createTask(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson",
                UUID.randomUUID().toString());
        Long taskId = Long.valueOf(vo.getTaskId());
        ImageGenTaskEntity pending = taskDao.selectById(taskId);
        service.handleMediaCheckResult(pending.getPhotoTraceId(), MediaCheckResult.PASS);
        jdbc.update("UPDATE ai_image_task SET status = 'REVIEWING', result_url = 'r', result_trace_id = 'trace-res-reject' WHERE id = ?", taskId);
        service.handleMediaCheckResult("trace-res-reject", MediaCheckResult.RISKY);
        ImageGenTaskEntity failed = taskDao.selectById(taskId);
        assertThat(failed.getStatus()).isEqualTo(ImageGenTaskStatus.FAILED.name());
        assertThat(failed.getCounted()).isZero();

        ImageGenTaskVO retried = service.createTask(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson",
                UUID.randomUUID().toString());
        assertThat(retried.getStatus()).isEqualTo(ImageGenTaskStatus.PENDING.name());
    }

    @Test
    @DisplayName("自然课受理快照蛋图与模板版本：后续破壳或换素材不影响原任务")
    void naturalLessonSnapshotPersisted() {
        enableNaturalLesson();
        insertEggPet("pet-egg-1", USER_ID, "FREE", "EGG", 0L);
        String requestId = UUID.randomUUID().toString();
        ImageGenTaskVO vo = service.createTask(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson", requestId);
        ImageGenTaskEntity saved = taskDao.selectById(Long.valueOf(vo.getTaskId()));
        assertThat(saved.getScene()).isEqualTo("natural_lesson");
        assertThat(saved.getTemplateVersion()).isEqualTo("natural-lesson-v1");
        assertThat(saved.getIpImageUrl()).isEqualTo("https://oss.eggbabe.com/egg-assets/v1/egg-2.png");
        assertThat(saved.getRequestId()).isEqualTo(requestId);
    }

    @Test
    @DisplayName("自然课失败终态后同一 requestId 再生成：明确失败后允许新请求标识重新申请")
    void naturalLessonRejected_thenNewRequestSucceeds() {
        enableNaturalLesson();
        insertEggPet("pet-egg-1", USER_ID, "FREE", "EGG", 0L);
        ReflectionTestUtils.setField(service, "dailyLimit", 1);
        String firstRequestId = UUID.randomUUID().toString();
        ImageGenTaskVO first = service.createTask(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson", firstRequestId);
        Long firstId = Long.valueOf(first.getTaskId());
        // 照片审核驳回：置 FAILED 且不计次
        jdbc.update("UPDATE ai_image_task SET photo_trace_id = 'trace-photo-reject' WHERE id = ?", firstId);
        service.handleMediaCheckResult("trace-photo-reject", MediaCheckResult.RISKY);
        ImageGenTaskEntity rejected = taskDao.selectById(firstId);
        assertThat(rejected.getStatus()).isEqualTo(ImageGenTaskStatus.FAILED.name());
        assertThat(rejected.getCounted()).isZero();

        ImageGenTaskVO retried = service.createTask(USER_ID, "pet-egg-1", PHOTO_URL, "natural_lesson",
                UUID.randomUUID().toString());
        assertThat(retried.getTaskId()).isNotEqualTo(first.getTaskId());
        assertThat(retried.getStatus()).isEqualTo(ImageGenTaskStatus.PENDING.name());
    }

    private static String photoUrlFor(long userId) {
        return OSS_BASE + "/ai-gen/" + userId + "/0123456789abcdef0123456789abcdef.jpg";
    }

    private void assertCreateFails(String petId, String photoUrl, String scene, int expectedCode) {
        assertCreateFails(USER_ID, petId, photoUrl, scene, expectedCode);
    }

    private void assertCreateFails(Long userId, String petId, String photoUrl, String scene, int expectedCode) {
        assertThatThrownBy(() -> service.createTask(userId, petId, photoUrl, scene, UUID.randomUUID().toString()))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(expectedCode);
    }

    @Test
    @DisplayName("普通写真争抢最后一份额度：并发不同请求只受理一个")
    void concurrentDistinctRequests_lastSlot_acceptedOnce() throws Exception {
        ReflectionTestUtils.setField(service, "dailyLimit", 2);
        // 今天已成功计次 1 次，仅剩 1 个名额
        insertExistingTask(9001L, ImageGenTaskStatus.SUCCEEDED.name(), 1,
                Instant.parse("2026-12-17T02:00:00Z"));

        List<Object> results = concurrently(8, index -> service.createTask(
                USER_ID, PET_ID, PHOTO_URL, null, UUID.randomUUID().toString()));

        long accepted = results.stream().filter(value -> value instanceof ImageGenTaskVO).count();
        assertThat(accepted).isEqualTo(1);
        List<RenException> failures = results.stream()
                .filter(value -> value instanceof RenException)
                .map(value -> (RenException) value)
                .toList();
        assertThat(failures).hasSize(7);
        assertThat(failures).allSatisfy(e -> {
            assertThat(e.getCode()).isEqualTo(ErrorCode.IMAGE_GEN_QUOTA_EXCEEDED);
            assertThat(e.getMsg()).isEqualTo("有照片正在生成或审核中，请稍后再试");
        });
        // 仅一条新任务落库（PENDING 预占），仅一次审核提交
        Integer todayTasks = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ai_image_task WHERE user_id = ? AND create_date >= '2026-12-17 00:00:00'",
                Integer.class, USER_ID);
        assertThat(todayTasks).isEqualTo(2);
        verify(mediaCheckService, org.mockito.Mockito.times(1)).mediaCheckAsync(anyString(), anyString());
    }

    @Test
    @DisplayName("今日成功次数已用完：并发请求提示额度耗尽消息")
    void concurrentRequests_quotaExhaustedBySuccess() throws Exception {
        ReflectionTestUtils.setField(service, "dailyLimit", 1);
        insertExistingTask(9001L, ImageGenTaskStatus.SUCCEEDED.name(), 1,
                Instant.parse("2026-12-17T02:00:00Z"));

        List<Object> results = concurrently(4, index -> service.createTask(
                USER_ID, PET_ID, PHOTO_URL, null, UUID.randomUUID().toString()));

        assertThat(results).allSatisfy(value -> {
            assertThat(value).isInstanceOf(RenException.class);
            RenException e = (RenException) value;
            assertThat(e.getCode()).isEqualTo(ErrorCode.IMAGE_GEN_QUOTA_EXCEEDED);
            assertThat(e.getMsg()).isEqualTo("今日生成次数已用完，明天再来吧");
        });
    }

    @Test
    @DisplayName("首审提交失败置 FAILED 释放预占，之后可再次申请")
    void submitFailure_releasesQuota() {
        ReflectionTestUtils.setField(service, "dailyLimit", 1);
        RenException failure = new RenException(ErrorCode.IMAGE_GEN_CHECK_SUBMIT_FAILED);
        when(mediaCheckService.mediaCheckAsync(anyString(), anyString())).thenThrow(failure);

        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_CHECK_SUBMIT_FAILED);
        ImageGenTaskEntity failed = taskDao.selectOne(
                new QueryWrapper<ImageGenTaskEntity>().eq("user_id", USER_ID));
        assertThat(failed.getStatus()).isEqualTo(ImageGenTaskStatus.FAILED.name());
        assertThat(failed.getCounted()).isZero();

        org.mockito.Mockito.doReturn("trace-retry")
                .when(mediaCheckService).mediaCheckAsync(anyString(), anyString());
        ImageGenTaskVO retried = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null);
        assertThat(retried.getStatus()).isEqualTo(ImageGenTaskStatus.PENDING.name());
        assertThat(retried.getTaskId()).isNotEqualTo(String.valueOf(failed.getId()));
    }

    @Test
    @DisplayName("跨上海零点：跨日完成仍归创建日，新的一天重新获得额度")
    void crossShanghaiMidnight_attributesToCreationDay() {
        ReflectionTestUtils.setField(service, "dailyLimit", 1);
        // 上海 12-17 23:59 创建
        clock.current = Instant.parse("2026-12-17T15:59:00Z");
        ImageGenTaskVO day1Task = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null);
        Long day1Id = Long.valueOf(day1Task.getTaskId());

        // 跨日：次日 00:01 结果审核通过，正式计次仍归创建日 12-17
        clock.current = Instant.parse("2026-12-17T16:01:00Z");
        jdbc.update("UPDATE ai_image_task SET status = 'REVIEWING', result_url = 'r', "
                + "result_trace_id = 'trace-result-day1' WHERE id = ?", day1Id);
        service.handleMediaCheckResult("trace-result-day1", MediaCheckResult.PASS);
        ImageGenTaskEntity day1 = taskDao.selectById(day1Id);
        assertThat(day1.getStatus()).isEqualTo(ImageGenTaskStatus.SUCCEEDED.name());
        assertThat(day1.getCounted()).isEqualTo(1);

        // 12-18 有新额度，可创建新任务；用完后拒绝
        ImageGenTaskVO day2Task = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null);
        assertThat(day2Task.getStatus()).isEqualTo(ImageGenTaskStatus.PENDING.name());
        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_QUOTA_EXCEEDED);
    }

    @Test
    @DisplayName("同账号只计创建日占用：历史成功任务不占今日名额，处理中任务占一个")
    void quotaCountsSuccessAndProcessingOfCreationDayOnly() {
        ReflectionTestUtils.setField(service, "dailyLimit", 2);
        // 昨日成功 5 条不计入今日
        for (int i = 0; i < 5; i++) {
            insertExistingTask(9100L + i, ImageGenTaskStatus.SUCCEEDED.name(), 1,
                    Instant.parse("2026-12-16T02:00:00Z"));
        }
        ImageGenTaskVO first = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null);
        assertThat(first.getStatus()).isEqualTo(ImageGenTaskStatus.PENDING.name());
        // 1 条处理中占 1 个名额，剩余 1 个
        ImageGenTaskVO second = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null);
        assertThat(second.getStatus()).isEqualTo(ImageGenTaskStatus.PENDING.name());
        // 两个处理中占满
        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, PHOTO_URL, null, null))
                .isInstanceOfSatisfying(RenException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.IMAGE_GEN_QUOTA_EXCEEDED);
                    assertThat(e.getMsg()).isEqualTo("有照片正在生成或审核中，请稍后再试");
                });
    }

    @Test
    @DisplayName("并发同 requestId 仅建一个任务且只提交一次审核；不同输入返回 10235 冲突")
    void concurrentSameRequestId_singleTask_andConflict() throws Exception {
        String requestId = UUID.randomUUID().toString();

        List<Object> results = concurrently(8, index -> service.createTask(
                USER_ID, PET_ID, PHOTO_URL, null, requestId));

        assertThat(results).noneMatch(value -> value instanceof Throwable);
        assertThat(results.stream().map(value -> ((ImageGenTaskVO) value).getTaskId()).distinct()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_image_task WHERE user_id = ?",
                Integer.class, USER_ID)).isEqualTo(1);
        verify(mediaCheckService, org.mockito.Mockito.times(1)).mediaCheckAsync(anyString(), anyString());

        String otherPhoto = OSS_BASE + "/ai-gen/" + USER_ID + "/ffffffffffffffffffffffffffffffff.png";
        assertThatThrownBy(() -> service.createTask(USER_ID, PET_ID, otherPhoto, null, requestId))
                .isInstanceOf(RenException.class)
                .extracting(e -> ((RenException) e).getCode())
                .isEqualTo(ErrorCode.IMAGE_GEN_REQUEST_CONFLICT);
    }

    @Test
    @DisplayName("配额已满时同 requestId 重放仍可恢复原任务")
    void replayWhenQuotaFull_returnsExisting() {
        ReflectionTestUtils.setField(service, "dailyLimit", 1);
        String requestId = UUID.randomUUID().toString();
        ImageGenTaskVO first = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, requestId);
        // 模拟任务已成功计次占满今日额度
        jdbc.update("UPDATE ai_image_task SET status = 'SUCCEEDED', counted = 1 WHERE id = ?",
                Long.valueOf(first.getTaskId()));

        ImageGenTaskVO replay = service.createTask(USER_ID, PET_ID, PHOTO_URL, null, requestId);
        assertThat(replay.getTaskId()).isEqualTo(first.getTaskId());
        assertThat(replay.getStatus()).isEqualTo(ImageGenTaskStatus.SUCCEEDED.name());
        verify(imageGenExecutor, never()).generateAsync(anyLong());
    }

    private static void insertPet() {
        PetEntity pet = new PetEntity();
        pet.setId(PET_ID);
        pet.setUserId(USER_ID);
        pet.setPrototype("锦鲤");
        pet.setSource("FREE");
        pet.setHatchStatus("HATCHED");
        pet.setDeletedAt(0L);
        pet.setAcceleratedMinutes(0);
        pet.setHatchStartTime(new java.util.Date());
        pet.setExpectedHatchTime(new java.util.Date());
        pet.setCreateDate(new java.util.Date());
        petDao.insert(pet);
    }

    private void insertExistingTask(Long id, String status, int counted, Instant createAt) {
        ImageGenTaskEntity task = new ImageGenTaskEntity();
        task.setId(id);
        task.setUserId(USER_ID);
        task.setPetId(PET_ID);
        task.setScene("portrait");
        task.setPhotoUrl(PHOTO_URL);
        task.setIpImageUrl("https://oss.eggbabe.com/default-ip/fish/fish-icon.png");
        task.setCaption("");
        task.setStatus(status);
        task.setCounted(counted);
        task.setCreateDate(java.util.Date.from(createAt));
        taskDao.insert(task);
    }

    private List<Object> concurrently(int count, java.util.function.IntFunction<Object> action) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int index = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        return action.apply(index);
                    } catch (Throwable failure) {
                        return failure;
                    }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    /** 可控上海时钟，用于跨日测试。 */
    static class MutableClock extends Clock {
        volatile Instant current = Instant.parse("2026-12-17T04:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Shanghai");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
