package xiaozhi.modules.pet.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.support.MessageSourceMockSupport;
import xiaozhi.modules.pet.config.PetEggAssetResolver;
import xiaozhi.modules.pet.config.PetEggAssetsProperties;
import xiaozhi.modules.pet.dao.HatchActionDao;
import xiaozhi.modules.pet.dao.PetEncounterDao;
import xiaozhi.modules.pet.dao.PetReunionDao;
import xiaozhi.modules.pet.entity.PetReunionEntity;
import xiaozhi.modules.pet.dto.PetEncounterDTO;
import xiaozhi.modules.pet.entity.HatchActionEntity;
import xiaozhi.modules.pet.entity.PetEncounterEntity;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.service.PetEncounterRequest;
import xiaozhi.modules.pet.vo.PetEncounterVO;
import xiaozhi.modules.pet.vo.PetVO;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("PetEncounterService 校验、落库与批量回读测试")
class PetEncounterServiceImplTest {

    @BeforeAll
    static void initMessageSource() {
        MessageSourceMockSupport.install();
    }

    @Mock private PetEncounterDao encounterDao;
    @Mock private HatchActionDao hatchActionDao;
    @Mock private PetReunionDao reunionDao;

    private PetEncounterServiceImpl service;

    @BeforeEach
    void setUp() {
        PetEggAssetsProperties properties = new PetEggAssetsProperties();
        Map<String, String> assets = new LinkedHashMap<>();
        for (int i = 0; i <= 6; i++) {
            assets.put("egg-" + i, "https://oss.eggbabe.com/egg-assets/v1/egg-" + i + ".png");
        }
        properties.setEggAssets(assets);
        service = new PetEncounterServiceImpl(encounterDao, hatchActionDao,
                new PetEggAssetResolver(properties), new ObjectMapper(), reunionDao);
    }

    private PetEncounterDTO encounter(String gift, String trait, List<Object> beats) {
        PetEncounterDTO dto = new PetEncounterDTO();
        dto.setGift(gift);
        dto.setTrait(trait);
        dto.setBeats(beats);
        return dto;
    }

    @Test
    @DisplayName("同时省略选蛋编号和相遇信息：返回 null（旧版免费领取）")
    void bothOmittedReturnsNull() {
        assertThat(service.validate(null, null)).isNull();
    }

    @Test
    @DisplayName("合法参数：编号 0/6 有效，缺省节拍按空数组")
    void validEncounter() {
        PetEncounterRequest zero = service.validate(0, encounter("music", "活泼", null));
        assertThat(zero.eggIndex()).isZero();
        assertThat(zero.gift()).isEqualTo("music");
        assertThat(zero.trait()).isEqualTo("活泼");
        assertThat(zero.beats()).isEmpty();

        PetEncounterRequest six = service.validate(6, encounter("blanket", "温柔", List.of(0, 350, 6000)));
        assertThat(six.eggIndex()).isEqualTo(6);
        assertThat(six.beats()).containsExactly(0, 350, 6000);
    }

    @Test
    @DisplayName("只传一个字段或编号越界：拒绝并返回 10233")
    void invalidIndexOrMissingPair() {
        assertInvalid(null, encounter("music", "活泼", null));
        assertInvalid(3, null);
        assertInvalid(-1, encounter("music", "活泼", null));
        assertInvalid(7, encounter("music", "活泼", null));
    }

    @Test
    @DisplayName("无效礼物或性格：拒绝")
    void invalidGiftOrTrait() {
        assertInvalid(0, encounter(null, "活泼", null));
        assertInvalid(0, encounter("doll", "活泼", null));
        assertInvalid(0, encounter("music", null, null));
        assertInvalid(0, encounter("music", "暴躁", null));
    }

    @Test
    @DisplayName("节拍越界、倒序、非整数或超过 8 拍：拒绝")
    void invalidBeats() {
        assertInvalid(0, encounter("music", "活泼", List.of(1, 200)));
        assertInvalid(0, encounter("music", "活泼", List.of(0, 0)));
        assertInvalid(0, encounter("music", "活泼", List.of(0, 500, 400)));
        assertInvalid(0, encounter("music", "活泼", List.of(0, 6001)));
        assertInvalid(0, encounter("music", "活泼", List.of(0, -1)));
        assertInvalid(0, encounter("music", "活泼", List.of(0, 1.5)));
        assertInvalid(0, encounter("music", "活泼", List.of("0", 200)));
        assertInvalid(0, encounter("music", "活泼", List.of(0, 1, 2, 3, 4, 5, 6, 7, 8)));
    }

    private void assertInvalid(Integer eggIndex, PetEncounterDTO dto) {
        assertThatThrownBy(() -> service.validate(eggIndex, dto))
                .isInstanceOf(RenException.class)
                .satisfies(e -> assertThat(((RenException) e).getCode())
                        .isEqualTo(ErrorCode.PET_ENCOUNTER_INVALID));
    }

    @Test
    @DisplayName("落库：保存白名单字段、eggAssetKey、collected=true 与服务端 metAt")
    void savePersistsWhitelistFields() {
        PetEncounterRequest request = service.validate(2, encounter("crayon", "好奇", List.of(0, 240)));

        PetEncounterEntity saved = service.save(42L, "pet-1", request);

        ArgumentCaptor<PetEncounterEntity> captor = ArgumentCaptor.forClass(PetEncounterEntity.class);
        verify(encounterDao).insert(captor.capture());
        PetEncounterEntity row = captor.getValue();
        assertThat(row.getUserId()).isEqualTo(42L);
        assertThat(row.getPetId()).isEqualTo("pet-1");
        assertThat(row.getEggIndex()).isEqualTo(2);
        assertThat(row.getEggAssetKey()).isEqualTo("egg-2");
        assertThat(row.getGiftType()).isEqualTo("crayon");
        assertThat(row.getTrait()).isEqualTo("好奇");
        assertThat(row.getBeats()).isEqualTo("[0,240]");
        assertThat(row.getCollected()).isTrue();
        assertThat(row.getMetAt()).isNotNull();
        assertThat(saved.getPetId()).isEqualTo("pet-1");
    }

    @Test
    @DisplayName("批量回读：一次查询相遇记录与首次 NICKNAME，无记录不虚构 encounter")
    void enrichBatchReadsEncounterAndFirstNickname() {
        PetEntity withEncounter = pet("pet-1", "锦鲤");
        PetEntity legacy = pet("pet-2", "玉兔");
        PetEntity nfc = pet("pet-3", "锦鲤");
        List<PetEntity> pets = List.of(withEncounter, legacy, nfc);
        List<PetVO> vos = new ArrayList<>(List.of(new PetVO(), new PetVO(), new PetVO()));
        vos.get(0).setId("pet-1");
        vos.get(1).setId("pet-2");
        vos.get(2).setId("pet-3");

        PetEncounterEntity row = new PetEncounterEntity();
        row.setPetId("pet-1");
        row.setUserId(42L);
        row.setEggIndex(6);
        row.setEggAssetKey("egg-6");
        row.setGiftType("shell");
        row.setTrait("慢热");
        row.setBeats("[0,200,500]");
        row.setMetAt(new java.util.Date(1000L));
        row.setCollected(true);
        when(encounterDao.selectList(any(QueryWrapper.class))).thenReturn(List.of(row));

        HatchActionEntity first = new HatchActionEntity();
        first.setPetId("pet-1");
        first.setActionType("NICKNAME");
        first.setPayload("{\"nickname\":\"小锦\"}");
        when(hatchActionDao.selectList(any(QueryWrapper.class))).thenReturn(List.of(first));

        service.enrich(42L, pets, vos);

        // 仅一次批量查询，避免 N+1
        verify(encounterDao).selectList(any(QueryWrapper.class));
        verify(hatchActionDao).selectList(any(QueryWrapper.class));

        assertThat(vos.get(0).getEggAssetKey()).isEqualTo("egg-6");
        PetEncounterVO encounterVO = vos.get(0).getEncounter();
        assertThat(encounterVO).isNotNull();
        assertThat(encounterVO.getEggIndex()).isEqualTo(6);
        assertThat(encounterVO.getGift()).isEqualTo("shell");
        assertThat(encounterVO.getTrait()).isEqualTo("慢热");
        assertThat(encounterVO.getBeats()).containsExactly(0, 200, 500);
        assertThat(encounterVO.getMetAt()).isEqualTo(new java.util.Date(1000L));
        assertThat(encounterVO.getCollected()).isTrue();
        assertThat(encounterVO.getNickname()).isEqualTo("小锦");
        assertThat(encounterVO.getCardNo()).isNull();

        // 存量蛋与 NFC 蛋无相遇记录：不虚构认领书，按原型默认蛋图
        assertThat(vos.get(1).getEncounter()).isNull();
        assertThat(vos.get(1).getEggAssetKey()).isEqualTo("egg-1");
        assertThat(vos.get(2).getEncounter()).isNull();
        assertThat(vos.get(2).getEggAssetKey()).isEqualTo("egg-0");
    }

    @Test
    @DisplayName("缺少 NICKNAME 时昵称为空字符串；后续改名动作不会覆盖首次昵称")
    void missingFirstNicknameIsEmptyAndLaterRenameIgnored() {
        PetEntity pet = pet("pet-1", "锦鲤");
        PetVO vo = new PetVO();
        PetEncounterEntity row = new PetEncounterEntity();
        row.setPetId("pet-1");
        row.setUserId(42L);
        row.setEggIndex(1);
        row.setGiftType("music");
        row.setTrait("活泼");
        row.setBeats("[]");
        row.setCollected(true);
        when(encounterDao.selectList(any(QueryWrapper.class))).thenReturn(List.of(row));
        when(hatchActionDao.selectList(any(QueryWrapper.class))).thenReturn(List.of());
        service.enrich(42L, List.of(pet), List.of(vo));
        assertThat(vo.getEncounter().getNickname()).isEmpty();

        // 已有首次 NICKNAME：即使后续 PUT 改名，pet.nickname 变了也不影响认领书昵称
        PetVO renamedVO = new PetVO();
        HatchActionEntity first = new HatchActionEntity();
        first.setPetId("pet-1");
        first.setActionType("NICKNAME");
        first.setPayload("{\"nickname\":\"原名\"}");
        when(hatchActionDao.selectList(any(QueryWrapper.class))).thenReturn(List.of(first));
        PetEntity renamed = pet("pet-1", "锦鲤");
        renamed.setNickname("改过的名字");
        service.enrich(42L, List.of(renamed), List.of(renamedVO));
        assertThat(renamedVO.getEncounter().getNickname()).isEqualTo("原名");
    }

    @Test
    @DisplayName("重逢新宠回读该次核销证号；普通免费领取/NFC 无核销记录保持 null")
    void enrichReadsReunionCardNoOnlyForReunionPet() {
        PetEntity reunionPet = pet("pet-reunion", "锦鲤");
        PetEntity freePet = pet("pet-free", "锦鲤");
        List<PetVO> vos = new ArrayList<>(List.of(new PetVO(), new PetVO()));
        vos.get(0).setId("pet-reunion");
        vos.get(1).setId("pet-free");

        PetEncounterEntity reunionRow = new PetEncounterEntity();
        reunionRow.setPetId("pet-reunion");
        reunionRow.setUserId(42L);
        reunionRow.setEggIndex(6);
        reunionRow.setGiftType("music");
        reunionRow.setTrait("慢热");
        reunionRow.setBeats("[]");
        reunionRow.setCollected(true);
        PetEncounterEntity freeRow = new PetEncounterEntity();
        freeRow.setPetId("pet-free");
        freeRow.setUserId(42L);
        freeRow.setEggIndex(0);
        freeRow.setGiftType("crayon");
        freeRow.setTrait("活泼");
        freeRow.setBeats("[]");
        freeRow.setCollected(true);
        when(encounterDao.selectList(any(QueryWrapper.class))).thenReturn(List.of(reunionRow, freeRow));
        when(hatchActionDao.selectList(any(QueryWrapper.class))).thenReturn(List.of());

        PetReunionEntity redeemed = new PetReunionEntity();
        redeemed.setUserId(42L);
        redeemed.setNewPetId("pet-reunion");
        redeemed.setKeeperNo("000042");
        when(reunionDao.selectList(any(QueryWrapper.class))).thenReturn(List.of(redeemed));

        service.enrich(42L, List.of(reunionPet, freePet), vos);

        // 批量一次读取核销记录，避免 N+1
        verify(reunionDao, org.mockito.Mockito.times(1)).selectList(any(QueryWrapper.class));
        assertThat(vos.get(0).getEncounter().getCardNo()).isEqualTo("000042");
        assertThat(vos.get(1).getEncounter().getCardNo()).isNull();
        assertThat(vos.get(1).getEggAssetKey()).isEqualTo("egg-0");
    }

    @Test
    @DisplayName("无核销记录时普通领取证号为 null，不伪造重逢信息")
    void enrichWithoutReunionRecordKeepsCardNoNull() {
        PetEntity pet = pet("pet-free", "玉兔");
        PetVO vo = new PetVO();
        PetEncounterEntity row = new PetEncounterEntity();
        row.setPetId("pet-free");
        row.setUserId(42L);
        row.setEggIndex(3);
        row.setGiftType("shell");
        row.setTrait("好奇");
        row.setBeats("[]");
        row.setCollected(true);
        when(encounterDao.selectList(any(QueryWrapper.class))).thenReturn(List.of(row));
        when(hatchActionDao.selectList(any(QueryWrapper.class))).thenReturn(List.of());
        when(reunionDao.selectList(any(QueryWrapper.class))).thenReturn(List.of());

        service.enrich(42L, List.of(pet), List.of(vo));

        assertThat(vo.getEncounter().getCardNo()).isNull();
        assertThat(vo.getEggAssetKey()).isEqualTo("egg-3");
    }

    private PetEntity pet(String id, String prototype) {
        PetEntity pet = new PetEntity();
        pet.setId(id);
        pet.setUserId(42L);
        pet.setPrototype(prototype);
        return pet;
    }
}
