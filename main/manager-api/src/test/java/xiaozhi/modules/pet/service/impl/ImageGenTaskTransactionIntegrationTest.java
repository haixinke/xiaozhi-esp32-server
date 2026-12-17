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
import xiaozhi.modules.pet.constant.ImageGenTaskStatus;
import xiaozhi.modules.pet.dao.ImageGenTaskDao;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.entity.ImageGenTaskEntity;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.vo.ImageGenTaskVO;
import xiaozhi.modules.wechat.dao.WechatUserDao;
import xiaozhi.modules.wechat.entity.WechatUserEntity;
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

        AliyunOssProperties ossProperties = new AliyunOssProperties();
        ossProperties.setPublicUrl(OSS_BASE);
        service = new ImageGenTaskServiceImpl(petDao, wechatUserDao, mediaCheckService, ossProperties,
                imageGenExecutor, new ImageGenCallbackCache(), transactionManager, clock);
        ReflectionTestUtils.setField(service, "baseDao", taskDao);
        ReflectionTestUtils.setField(service, "dailyLimit", 3);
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
        service.handleMediaCheckResult("trace-result-day1", true);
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
