package xiaozhi.modules.pet.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("PetAdoptDTO 兼容旧请求与地图版可选字段")
class PetAdoptDTOTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("空对象与旧 inviteCode 请求均可反序列化")
    void legacyPayloadsAreAccepted() throws Exception {
        PetAdoptDTO empty = mapper.readValue("{}", PetAdoptDTO.class);
        assertThat(empty.getEggIndex()).isNull();
        assertThat(empty.getEncounter()).isNull();

        PetAdoptDTO legacy = mapper.readValue("{\"inviteCode\":\"LEGACY-1\"}", PetAdoptDTO.class);
        assertThat(legacy.getInviteCode()).isEqualTo("LEGACY-1");
        assertThat(legacy.getEggIndex()).isNull();
        assertThat(legacy.getEncounter()).isNull();
    }

    @Test
    @DisplayName("地图版 eggIndex + encounter 可解析，未知字段被忽略")
    void mapVersionPayloadParses() throws Exception {
        PetAdoptDTO dto = mapper.readValue(
                "{\"eggIndex\":0,\"encounter\":{\"gift\":\"music\",\"trait\":\"活泼\",\"beats\":[0,240],\"interest\":\"x\"}}",
                PetAdoptDTO.class);
        assertThat(dto.getEggIndex()).isZero();
        assertThat(dto.getEncounter().getGift()).isEqualTo("music");
        assertThat(dto.getEncounter().getTrait()).isEqualTo("活泼");
        assertThat(dto.getEncounter().getBeats()).containsExactly(0, 240);
    }
}
