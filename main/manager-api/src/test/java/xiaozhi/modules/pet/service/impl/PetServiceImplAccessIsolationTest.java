package xiaozhi.modules.pet.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import xiaozhi.common.exception.ErrorCode;
import xiaozhi.common.exception.RenException;
import xiaozhi.common.page.PageData;
import xiaozhi.common.support.MessageSourceMockSupport;
import xiaozhi.modules.agent.dao.AiAgentChatHistoryDao;
import xiaozhi.modules.agent.service.AgentService;
import xiaozhi.modules.device.dao.DeviceDao;
import xiaozhi.modules.device.entity.DeviceEntity;
import xiaozhi.modules.dailynote.service.CompanionDaysService;
import xiaozhi.modules.llm.service.LLMService;
import xiaozhi.modules.pet.config.PetAvatarProperties;
import xiaozhi.modules.pet.config.PetCollectionCardProperties;
import xiaozhi.modules.pet.config.PetSceneProperties;
import xiaozhi.modules.pet.dao.MemoryDao;
import xiaozhi.modules.pet.dao.PetDao;
import xiaozhi.modules.pet.dao.UserProfileDao;
import xiaozhi.modules.pet.entity.PetEntity;
import xiaozhi.modules.pet.service.PetCollectionCardService;
import xiaozhi.modules.pet.vo.ChatHistoryVO;
import xiaozhi.modules.pet.vo.MemoryVO;
import xiaozhi.modules.pet.vo.UserProfileVO;
import xiaozhi.modules.wechat.service.WechatPhoneGate;

/**
 * ADR 0006 访问隔离：旧宠物 ID、旧设备、聊天历史/记忆/画像和智能体历史按不存在处理，
 * 实体设备或仍关联活跃宠物的设备保持原行为，历史数据不级联删除。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("PetService ADR 0006 访问隔离测试")
class PetServiceImplAccessIsolationTest {

    private static final String DEVICE_ID = "dev-old";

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
    @Mock private PetCollectionCardService petCollectionCardService;
    @Mock private CompanionDaysService companionDaysService;

    private PetServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PetServiceImpl(petDao, deviceDao, llmService, chatHistoryDao,
                memoryDao, userProfileDao, agentService, null, null,
                new PetAvatarProperties(), new PetCollectionCardProperties(), petCollectionCardService,
                new PetSceneProperties(), mock(WechatPhoneGate.class), null, companionDaysService,
                new PetAdoptionModule(petDao, mock(xiaozhi.modules.pet.dao.PdcEggNoSequenceDao.class)), null);
        when(petCollectionCardService.listByPetId(anyString())).thenReturn(List.of());
        when(companionDaysService.companionDays(any())).thenReturn(0);
    }

    private DeviceEntity device(String board) {
        DeviceEntity device = new DeviceEntity();
        device.setId(DEVICE_ID);
        device.setMacAddress(DEVICE_ID);
        device.setUserId(1001L);
        device.setBoard(board);
        device.setAgentId("agent-old");
        return device;
    }

    @Test
    @DisplayName("按 deviceId 查详情只返回未删除宠物，已删除宠物按不存在处理")
    void getByDeviceIdHidesDeletedPet() {
        when(petDao.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> service.getByDeviceId(DEVICE_ID))
                .isInstanceOfSatisfying(RenException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PET_NOT_FOUND));
    }

    @Test
    @DisplayName("已退役设备（仅关联已删除宠物）的聊天历史/记忆/画像返回空，库内数据不删除")
    void retiredDeviceQueriesReturnEmpty() {
        when(petDao.selectCount(any())).thenReturn(0L, 1L, 0L, 1L, 0L, 1L);

        Map<String, Object> params = new HashMap<>();
        params.put("page", 1);
        params.put("limit", 10);
        PageData<ChatHistoryVO> history = service.getChatHistoryByMacAddress(DEVICE_ID, params);
        assertThat(history.getList()).isEmpty();
        assertThat(history.getTotal()).isZero();

        PageData<MemoryVO> memory = service.getMemoryByDeviceId(DEVICE_ID, params);
        assertThat(memory.getList()).isEmpty();
        assertThat(memory.getTotal()).isZero();

        assertThat(service.getUserProfileByDeviceId(DEVICE_ID)).isNull();
    }

    @Test
    @DisplayName("无宠物记录的设备保持原查询行为，不影响实体设备与存量接口")
    void deviceWithoutPetRecordsKeepsQuerying() {
        when(petDao.selectCount(any())).thenReturn(0L, 0L);
        when(memoryDao.selectPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());
        when(chatHistoryDao.selectPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());
        when(userProfileDao.selectOne(any())).thenReturn(null);

        Map<String, Object> params = new HashMap<>();
        params.put("page", 1);
        params.put("limit", 10);
        assertThat(service.getChatHistoryByMacAddress(DEVICE_ID, params).getList()).isEmpty();
        assertThat(service.getMemoryByDeviceId(DEVICE_ID, params).getList()).isEmpty();
        assertThat(service.getUserProfileByDeviceId(DEVICE_ID)).isNull();
        org.mockito.Mockito.verify(memoryDao).selectPage(any(), any());
    }

    @Test
    @DisplayName("旧小程序设备宠物删除后会话活跃为 false，仍关联未删除宠物或实体设备为 true")
    void isDevicePetActiveRules() {
        // 已有活跃宠物
        when(petDao.selectCount(any())).thenReturn(1L);
        assertThat(service.isDevicePetActive(DEVICE_ID)).isTrue();

        // 小程序虚拟设备且已无活跃宠物
        when(petDao.selectCount(any())).thenReturn(0L);
        when(deviceDao.selectById(DEVICE_ID)).thenReturn(device("wechat-egg-miniprogram"));
        assertThat(service.isDevicePetActive(DEVICE_ID)).isFalse();

        // 实体设备保持活跃
        when(deviceDao.selectById(DEVICE_ID)).thenReturn(device("esp32"));
        assertThat(service.isDevicePetActive(DEVICE_ID)).isTrue();
    }

    @Test
    @DisplayName("智能体仅关联已删除宠物时按退役处理，仍有活跃宠物或非宠物设备时保持 false")
    void isAgentRetiredRules() {
        when(deviceDao.selectList(any())).thenReturn(List.of(device("wechat-egg-miniprogram")));
        // 仍有活跃宠物
        when(petDao.selectCount(any())).thenReturn(1L);
        assertThat(service.isAgentRetired("agent-old")).isFalse();

        // 无活跃宠物但存在已删除宠物
        when(petDao.selectCount(any())).thenReturn(0L, 1L);
        assertThat(service.isAgentRetired("agent-old")).isTrue();

        // 无任何宠物记录：不退役（非宠物渠道智能体）
        when(petDao.selectCount(any())).thenReturn(0L, 0L);
        assertThat(service.isAgentRetired("agent-old")).isFalse();
    }
}
