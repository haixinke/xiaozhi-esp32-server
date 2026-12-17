package xiaozhi.modules.pet;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.support.MessageSourceMockSupport;
import xiaozhi.modules.dailynote.service.CompanionDaysService;
import xiaozhi.modules.llm.service.LLMService;
import xiaozhi.modules.pdc.nfc.support.MySqlContainerSupport;
import xiaozhi.modules.pet.config.PetEggAssetResolver;
import xiaozhi.modules.pet.config.PetEggAssetsProperties;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.dao.PetEncounterDao;
import xiaozhi.modules.pet.dto.PetAdoptDTO;
import xiaozhi.modules.pet.dto.PetEncounterDTO;
import xiaozhi.modules.pet.entity.PetEncounterEntity;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.service.PetCollectionCardService;
import xiaozhi.modules.pet.service.PetEncounterService;
import xiaozhi.modules.pet.service.PetService;
import xiaozhi.modules.pet.service.impl.PetAdoptionModule;
import xiaozhi.modules.pet.service.impl.PetEncounterServiceImpl;
import xiaozhi.modules.pet.service.impl.PetServiceImpl;
import xiaozhi.modules.pet.vo.PetVO;
import xiaozhi.modules.wechat.service.WechatPhoneGate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 免费领取与相遇记录的隔离 MySQL 真实事务测试：同事务写入、错误输入无残留、写入故障回滚与回读。
 */
@SpringJUnitConfig(PetEncounterTransactionIntegrationTest.TestConfig.class)
@DisplayName("免费领取相遇记录真实事务集成测试")
class PetEncounterTransactionIntegrationTest extends MySqlContainerSupport {

    private static final Long USER_ID = 2001L;
    private static boolean schemaInitialized = false;
    /** 注入相遇写入故障开关，验证事务回滚。 */
    static volatile boolean failOnSave = false;

    @Autowired private PetService petService;
    @Autowired private PetDao petDao;
    @Autowired private PetEncounterDao encounterDao;
    @Autowired private DataSource dataSource;

    @BeforeAll
    static void initMessageSource() {
        MessageSourceMockSupport.install();
    }

    @BeforeEach
    void setUpDatabase() throws Exception {
        if (!schemaInitialized) {
            SpringLiquibase liquibase = new SpringLiquibase();
            liquibase.setDataSource(dataSource);
            liquibase.setChangeLog("classpath:/db/changelog/db.changelog-master.yaml");
            liquibase.afterPropertiesSet();
            schemaInitialized = true;
        }
        failOnSave = false;
        encounterDao.delete(new QueryWrapper<>());
        petDao.delete(new QueryWrapper<PetEntity>().eq("user_id", USER_ID));
    }

    private PetAdoptDTO mapAdopt(Integer eggIndex, String gift, String trait, List<Object> beats) {
        PetAdoptDTO dto = new PetAdoptDTO();
        dto.setEggIndex(eggIndex);
        PetEncounterDTO encounter = new PetEncounterDTO();
        encounter.setGift(gift);
        encounter.setTrait(trait);
        encounter.setBeats(beats);
        dto.setEncounter(encounter);
        return dto;
    }

    @Test
    @DisplayName("同时提交 eggIndex + encounter：宠物与相遇记录同事务落库并可回读")
    void adoptWithEncounterPersistsAtomicallyAndReadsBack() {
        assertThat(AopUtils.isAopProxy(petService)).isTrue();

        PetVO vo = petService.adopt(USER_ID, mapAdopt(6, "music", "慢热", List.of(0, 350)));

        assertThat(vo.getId()).isNotBlank();
        assertThat(vo.getHatchStatus()).isEqualTo("EGG");
        assertThat(vo.getEggAssetKey()).isEqualTo("egg-6");
        assertThat(vo.getEncounter()).isNotNull();
        assertThat(vo.getEncounter().getEggIndex()).isEqualTo(6);
        assertThat(vo.getEncounter().getGift()).isEqualTo("music");
        assertThat(vo.getEncounter().getTrait()).isEqualTo("慢热");
        assertThat(vo.getEncounter().getBeats()).containsExactly(0, 350);
        assertThat(vo.getEncounter().getCollected()).isTrue();
        assertThat(vo.getEncounter().getMetAt()).isNotNull();
        assertThat(vo.getEncounter().getNickname()).isEmpty();

        // 独立查询验证库内记录
        PetEncounterEntity saved = encounterDao.selectOne(new QueryWrapper<PetEncounterEntity>()
                .eq("pet_id", vo.getId()));
        assertThat(saved).isNotNull();
        assertThat(saved.getUserId()).isEqualTo(USER_ID);
        assertThat(saved.getEggAssetKey()).isEqualTo("egg-6");
        assertThat(saved.getBeats()).isEqualTo("[0,350]");

        // 列表回读同样带相遇信息
        List<PetVO> list = petService.listByUserId(USER_ID);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).getEggAssetKey()).isEqualTo("egg-6");
        assertThat(list.get(0).getEncounter().getTrait()).isEqualTo("慢热");
    }

    @Test
    @DisplayName("编号 0 有效且不影响原型随机分配")
    void eggIndexZeroIsValidAndDoesNotChoosePrototype() {
        PetVO vo = petService.adopt(USER_ID, mapAdopt(0, "crayon", "好奇", null));
        assertThat(vo.getEggAssetKey()).isEqualTo("egg-0");
        assertThat(vo.getEncounter().getBeats()).isEmpty();
        assertThat(vo.getPrototype()).isIn("锦鲤", "玉兔");
    }

    @Test
    @DisplayName("错误输入：不产生新宠物或残缺相遇记录")
    void invalidEncounterLeavesNoRows() {
        List<PetAdoptDTO> invalid = List.of(
                mapAdopt(7, "music", "活泼", null),
                mapAdopt(1, "doll", "活泼", null),
                mapAdopt(1, "music", "暴躁", null),
                mapAdopt(1, "music", "活泼", List.of(0, 500, 400)),
                mapAdopt(1, "music", "活泼", List.of(0, 6001)),
                mapAdopt(1, "music", "活泼", List.of(0, 1, 2, 3, 4, 5, 6, 7, 8)));
        for (PetAdoptDTO dto : invalid) {
            assertThatThrownBy(() -> petService.adopt(USER_ID, dto))
                    .isInstanceOf(RenException.class)
                    .satisfies(e -> assertThat(((RenException) e).getCode())
                            .isEqualTo(ErrorCode.PET_ENCOUNTER_INVALID));
        }
        // 只传一个字段同样非法
        PetAdoptDTO onlyIndex = new PetAdoptDTO();
        onlyIndex.setEggIndex(3);
        assertThatThrownBy(() -> petService.adopt(USER_ID, onlyIndex))
                .isInstanceOf(RenException.class)
                .satisfies(e -> assertThat(((RenException) e).getCode())
                        .isEqualTo(ErrorCode.PET_ENCOUNTER_INVALID));
        PetAdoptDTO onlyEncounter = new PetAdoptDTO();
        PetEncounterDTO encounter = new PetEncounterDTO();
        encounter.setGift("music");
        encounter.setTrait("活泼");
        onlyEncounter.setEncounter(encounter);
        assertThatThrownBy(() -> petService.adopt(USER_ID, onlyEncounter))
                .isInstanceOf(RenException.class)
                .satisfies(e -> assertThat(((RenException) e).getCode())
                        .isEqualTo(ErrorCode.PET_ENCOUNTER_INVALID));

        assertThat(petDao.selectCount(new QueryWrapper<PetEntity>().eq("user_id", USER_ID))).isZero();
        assertThat(encounterDao.selectCount(new QueryWrapper<>())).isZero();
    }

    @Test
    @DisplayName("相遇写入故障：整笔回滚，不留新宠物")
    void encounterWriteFailureRollsBackPetCreation() {
        assertThat(AopUtils.isAopProxy(petService)).isTrue();
        failOnSave = true;

        assertThatThrownBy(() -> petService.adopt(USER_ID, mapAdopt(2, "shell", "温柔", List.of(0, 200))))
                .isInstanceOf(RuntimeException.class);

        assertThat(petDao.selectCount(new QueryWrapper<PetEntity>().eq("user_id", USER_ID))).isZero();
        assertThat(encounterDao.selectCount(new QueryWrapper<>())).isZero();
    }

    @Test
    @DisplayName("旧版空请求与旧 inviteCode 兼容：不产生相遇记录，按原型默认蛋图")
    void legacyAdoptCreatesNoEncounterAndUsesPrototypeDefault() {
        PetVO emptyBody = petService.adopt(USER_ID, null);
        assertThat(emptyBody.getEncounter()).isNull();
        assertThat(emptyBody.getEggAssetKey()).isEqualTo("锦鲤".equals(emptyBody.getPrototype()) ? "egg-0" : "egg-1");
        assertThat(encounterDao.selectCount(new QueryWrapper<>())).isZero();

        // 清理后测旧 inviteCode
        petDao.delete(new QueryWrapper<PetEntity>().eq("user_id", USER_ID));
        PetAdoptDTO legacy = new PetAdoptDTO();
        legacy.setInviteCode("LEGACY-CODE");
        PetVO legacyVO = petService.adopt(USER_ID, legacy);
        assertThat(legacyVO.getEncounter()).isNull();
        assertThat(encounterDao.selectCount(new QueryWrapper<>())).isZero();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @MapperScan({"xiaozhi.modules.pet.dao"})
    @ImportAutoConfiguration({
            DataSourceAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            MybatisPlusAutoConfiguration.class
    })
    @Import({PetAdoptionModule.class})
    static class TestConfig {

        @Bean
        MybatisPlusInterceptor mybatisPlusInterceptor() {
            MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
            interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
            return interceptor;
        }

        @Bean
        PetEggAssetsProperties petEggAssetsProperties() {
            PetEggAssetsProperties properties = new PetEggAssetsProperties();
            properties.setEggAssets(Map.of(
                    "egg-0", "https://oss.eggbabe.com/egg-assets/v1/egg-0.png",
                    "egg-1", "https://oss.eggbabe.com/egg-assets/v1/egg-1.png",
                    "egg-2", "https://oss.eggbabe.com/egg-assets/v1/egg-2.png",
                    "egg-3", "https://oss.eggbabe.com/egg-assets/v1/egg-3.png",
                    "egg-4", "https://oss.eggbabe.com/egg-assets/v1/egg-4.png",
                    "egg-5", "https://oss.eggbabe.com/egg-assets/v1/egg-5.png",
                    "egg-6", "https://oss.eggbabe.com/egg-assets/v1/egg-6.png"));
            return properties;
        }

        @Bean
        PetEggAssetResolver petEggAssetResolver(PetEggAssetsProperties properties) {
            return new PetEggAssetResolver(properties);
        }

        @Bean
        PetEncounterService petEncounterService(PetEncounterDao encounterDao,
                                                xiaozhi.modules.pet.dao.HatchActionDao hatchActionDao,
                                                PetEggAssetResolver resolver) {
            PetEncounterServiceImpl delegate = new PetEncounterServiceImpl(
                    encounterDao, hatchActionDao, resolver,
                    new xiaozhi.modules.pet.config.NaturalLessonPolicy(false),
                    new com.fasterxml.jackson.databind.ObjectMapper());
            return new PetEncounterService() {
                @Override
                public xiaozhi.modules.pet.service.PetEncounterRequest validate(
                        Integer eggIndex, PetEncounterDTO encounter) {
                    return delegate.validate(eggIndex, encounter);
                }

                @Override
                public PetEncounterEntity save(Long userId, String petId,
                                               xiaozhi.modules.pet.service.PetEncounterRequest request) {
                    if (request == null) {
                        return null;
                    }
                    delegate.save(userId, petId, request);
                    if (failOnSave) {
                        // 在真实写入后抛错，由 Spring 事务统一回滚宠物与相遇两笔写入
                        throw new IllegalStateException("simulated encounter persist failure");
                    }
                    return null;
                }

                @Override
                public void enrich(Long userId, List<PetEntity> pets, List<PetVO> vos) {
                    delegate.enrich(userId, pets, vos);
                }

                @Override
                public String resolveEggAssetKey(PetEntity pet) {
                    return delegate.resolveEggAssetKey(pet);
                }

                @Override
                public String resolveEggAssetUrl(PetEntity pet) {
                    return delegate.resolveEggAssetUrl(pet);
                }
            };
        }

        @Bean
        PetCollectionCardService petCollectionCardService() {
            PetCollectionCardService service = mock(PetCollectionCardService.class);
            lenient().when(service.listByPetId(anyString())).thenReturn(List.of());
            return service;
        }

        @Bean
        LLMService llmService() {
            LLMService llm = mock(LLMService.class);
            lenient().when(llm.isAvailable()).thenReturn(false);
            return llm;
        }

        @Bean
        CompanionDaysService companionDaysService() {
            CompanionDaysService service = mock(CompanionDaysService.class);
            lenient().when(service.companionDays(USER_ID)).thenReturn(0);
            return service;
        }

        @Bean
        WechatPhoneGate wechatPhoneGate() {
            return mock(WechatPhoneGate.class);
        }

        @Bean
        @Primary
        PetService petService(PetDao petDao, PetEncounterService encounterService, LLMService llmService,
                              PetCollectionCardService cardService, CompanionDaysService companionDaysService) {
            return new PetServiceImpl(petDao, null, llmService, null, null, null, null,
                    null, null, null, null, cardService, null, null, null,
                    companionDaysService,
                    new PetAdoptionModule(petDao, mock(xiaozhi.modules.pet.dao.PdcEggNoSequenceDao.class)),
                    encounterService);
        }
    }
}
