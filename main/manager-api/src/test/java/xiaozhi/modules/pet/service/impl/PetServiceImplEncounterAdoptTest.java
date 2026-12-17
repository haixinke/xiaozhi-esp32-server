package xiaozhi.modules.pet.service.impl;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.support.MessageSourceMockSupport;
import xiaozhi.modules.agent.dao.AiAgentChatHistoryDao;
import xiaozhi.modules.agent.service.AgentService;
import xiaozhi.modules.device.dao.DeviceDao;
import xiaozhi.modules.llm.service.LLMService;
import xiaozhi.modules.pet.config.PetAvatarProperties;
import xiaozhi.modules.pet.config.PetCollectionCardProperties;
import xiaozhi.modules.pet.config.PetSceneProperties;
import xiaozhi.modules.pet.dao.MemoryDao;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.dao.UserProfileDao;
import xiaozhi.modules.pet.dto.PetAdoptDTO;
import xiaozhi.modules.pet.dto.PetEncounterDTO;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.service.PetEncounterRequest;
import xiaozhi.modules.pet.service.PetEncounterService;
import xiaozhi.modules.pet.vo.PetVO;
import xiaozhi.modules.wechat.service.WechatPhoneGate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("PetService.adopt 免费领取同时写入相遇记录")
class PetServiceImplEncounterAdoptTest {

    @BeforeAll
    static void initMessageSource() {
        MessageSourceMockSupport.install();
    }

    @Mock private PetDao petDao;
    @Mock private DeviceDao deviceDao;
    @Mock private LLMService llmService;
    @Mock private AiAgentChatHistoryDao chatHistoryDao;
    @Mock private MemoryDao memoryDao;
    @Mock private UserProfileDao userProfileDao;
    @Mock private AgentService agentService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private xiaozhi.modules.pet.service.PetCollectionCardService petCollectionCardService;
    @Mock private PetEncounterService petEncounterService;
    @Mock private xiaozhi.modules.dailynote.service.CompanionDaysService companionDaysService;

    private PetServiceImpl petService;

    @BeforeEach
    void setUp() {
        petService = new PetServiceImpl(petDao, deviceDao, llmService, chatHistoryDao,
                memoryDao, userProfileDao, agentService, null, eventPublisher,
                new PetAvatarProperties(), new PetCollectionCardProperties(), petCollectionCardService,
                new PetSceneProperties(), null, null, companionDaysService,
                new PetAdoptionModule(petDao, mock(xiaozhi.modules.pet.dao.PdcEggNoSequenceDao.class)),
                petEncounterService);
        when(petCollectionCardService.listByPetId(anyString())).thenReturn(List.of());
        when(petDao.insert(any(PetEntity.class))).thenAnswer(inv -> {
            PetEntity pet = inv.getArgument(0);
            pet.setId("pet-new");
            return 1;
        });
    }

    private PetAdoptDTO dto(Integer eggIndex, PetEncounterDTO encounter) {
        PetAdoptDTO dto = new PetAdoptDTO();
        dto.setEggIndex(eggIndex);
        dto.setEncounter(encounter);
        return dto;
    }

    private PetEncounterDTO encounterDto(String gift, String trait, List<Object> beats) {
        PetEncounterDTO dto = new PetEncounterDTO();
        dto.setGift(gift);
        dto.setTrait(trait);
        dto.setBeats(beats);
        return dto;
    }

    @Test
    @DisplayName("同时提交 eggIndex + encounter：建蛋后按新 petId 写相遇记录")
    void adoptWithEncounterSavesRecordForNewPet() {
        PetEncounterDTO encounterDto = encounterDto("music", "活泼", List.of(0, 300));
        PetEncounterRequest normalized = new PetEncounterRequest(6, "music", "活泼", List.of(0, 300));
        when(petEncounterService.validate(6, encounterDto)).thenReturn(normalized);

        PetVO result = petService.adopt(3001L, dto(6, encounterDto));

        assertThat(result.getId()).isEqualTo("pet-new");
        verify(petEncounterService).save(eq(3001L), eq("pet-new"), eq(normalized));
    }

    @Test
    @DisplayName("编号 0 作为有效选择：写相遇记录")
    void adoptWithZeroEggIndexIsValid() {
        PetEncounterDTO encounterDto = encounterDto("crayon", "好奇", null);
        PetEncounterRequest normalized = new PetEncounterRequest(0, "crayon", "好奇", List.of());
        when(petEncounterService.validate(0, encounterDto)).thenReturn(normalized);

        petService.adopt(3002L, dto(0, encounterDto));

        verify(petEncounterService).save(eq(3002L), eq("pet-new"), eq(normalized));
    }

    @Test
    @DisplayName("旧版空请求 / inviteCode：不校验、不写相遇记录")
    void legacyAdoptDoesNotCreateEncounter() {
        when(petEncounterService.validate(null, null)).thenReturn(null);
        PetAdoptDTO legacy = new PetAdoptDTO();
        legacy.setInviteCode("LEGACY");

        PetVO result = petService.adopt(3003L, legacy);

        assertThat(result.getId()).isEqualTo("pet-new");
        verify(petEncounterService).validate(null, null);
        verify(petEncounterService).save(eq(3003L), anyString(), any());
        // save 收到 null 请求时不插入记录（由实现保证）
    }

    @Test
    @DisplayName("参数不合法：在建蛋前抛出 10233，不写宠物和相遇记录")
    void invalidEncounterFailsBeforeCreatingPet() {
        PetEncounterDTO invalid = encounterDto("music", "暴躁", null);
        RenException invalidException = new RenException(ErrorCode.PET_ENCOUNTER_INVALID);
        when(petEncounterService.validate(1, invalid)).thenThrow(invalidException);

        assertThatThrownBy(() -> petService.adopt(3004L, dto(1, invalid)))
                .isInstanceOf(RenException.class)
                .satisfies(e -> assertThat(((RenException) e).getCode())
                        .isEqualTo(ErrorCode.PET_ENCOUNTER_INVALID));

        verify(petDao, never()).insert(any(PetEntity.class));
        verify(petEncounterService, never()).save(any(), any(), any());
    }

    @Test
    @DisplayName("回读：toVO 批量补充 eggAssetKey 与 encounter")
    void toVOEnrichesPet() {
        PetEntity pet = new PetEntity();
        pet.setId("pet-new");
        pet.setUserId(3005L);
        pet.setPrototype("锦鲤");
        pet.setHatchStatus("EGG");
        org.mockito.Mockito.doAnswer(inv -> {
            List<PetVO> vos = inv.getArgument(2);
            vos.get(0).setEggAssetKey("egg-5");
            return null;
        }).when(petEncounterService).enrich(eq(3005L), any(), any());

        PetVO vo = petService.toVO(pet);

        assertThat(vo.getEggAssetKey()).isEqualTo("egg-5");
        verify(petEncounterService).enrich(eq(3005L), any(), any());
    }
}
