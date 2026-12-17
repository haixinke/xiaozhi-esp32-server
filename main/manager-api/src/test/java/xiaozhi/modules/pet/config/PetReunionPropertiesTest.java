package xiaozhi.modules.pet.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("PetReunionProperties 截止时间解析")
class PetReunionPropertiesTest {

    @Test
    void defaultDisabledAndBlankCutoff() {
        PetReunionProperties properties = new PetReunionProperties();
        assertThat(properties.isEnabled()).isFalse();
        assertThat(properties.parseCutoffTime()).isNull();
        assertThat(properties.hasInvalidCutoffTime()).isTrue();
    }

    @Test
    void parsesExplicitOffsetTime() {
        PetReunionProperties properties = new PetReunionProperties();
        properties.setCutoffTime("2026-12-01T00:00:00+08:00");
        assertThat(properties.parseCutoffTime()).isEqualTo(Instant.parse("2026-11-30T16:00:00Z"));
        assertThat(properties.hasInvalidCutoffTime()).isFalse();
    }

    @Test
    void rejectsTimeWithoutTimezoneOrGarbage() {
        PetReunionProperties properties = new PetReunionProperties();
        properties.setCutoffTime("2026-12-01T00:00:00");
        assertThat(properties.parseCutoffTime()).isNull();
        properties.setCutoffTime("not-a-time");
        assertThat(properties.parseCutoffTime()).isNull();
    }
}
