package xiaozhi.modules.pet.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import xiaozhi.modules.pet.constant.ImageGenScene;

class ImageGenEvalPolicyTest {
    private static final Instant NOW = Instant.parse("2026-12-29T08:00:00Z");
    private static final String UNTIL = "2026-12-29T16:00:01+08:00";

    @Test
    void onlyAllowlistedPortraitBeforeExpiryWithChecksEnabled() {
        var policy = new ImageGenEvalPolicy(true, "1001, 1002", 6000, UNTIL);
        assertThat(policy.limit(1001L, ImageGenScene.PORTRAIT, NOW, false, 3)).isEqualTo(6000);
        assertThat(policy.limit(1002L, ImageGenScene.PORTRAIT, NOW, false, 3)).isEqualTo(6000);
        assertThat(policy.limit(100L, ImageGenScene.PORTRAIT, NOW, false, 3)).isEqualTo(3);
        assertThat(policy.limit(1001L, ImageGenScene.NATURAL_LESSON, NOW, false, 3)).isEqualTo(3);
        assertThat(policy.limit(1001L, ImageGenScene.PORTRAIT, NOW, true, 3)).isEqualTo(3);
        assertThat(policy.limit(1001L, ImageGenScene.PORTRAIT, NOW.plusSeconds(1), false, 3)).isEqualTo(3);
    }

    @Test
    void disabledOrIncompleteConfigCannotGrantQuota() {
        for (var policy : java.util.List.of(
                new ImageGenEvalPolicy(false, "1001", 6000, UNTIL),
                new ImageGenEvalPolicy(true, "", 6000, UNTIL),
                new ImageGenEvalPolicy(true, "1001", 0, UNTIL),
                new ImageGenEvalPolicy(true, "1001", 6000, ""),
                new ImageGenEvalPolicy(true, "1001", 6000, "invalid"))) {
            assertThat(policy.limit(1001L, ImageGenScene.PORTRAIT, NOW, false, 3)).isEqualTo(3);
        }
    }
}
