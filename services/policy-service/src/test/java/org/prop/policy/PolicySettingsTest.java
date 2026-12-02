package org.prop.policy;

import org.junit.jupiter.api.Test;
import org.prop.policy.domain.PolicySettings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class PolicySettingsTest {

    @Test
    void rejectsInvalidBoundsCapacityAndCooldown() {
        for (int[] bounds : new int[][]{{0, 2}, {3, 2}}) {
            assertThatIllegalArgumentException().isThrownBy(() -> new PolicySettings(bounds[0], bounds[1], 100, 0, true));
        }
        for (double capacity : new double[]{0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThatIllegalArgumentException().isThrownBy(() -> new PolicySettings(1, 10, capacity, 0, true));
        }
        assertThatIllegalArgumentException().isThrownBy(() -> new PolicySettings(1, 10, 100, -1, true));
    }

    @Test
    void allowsEqualPositiveBoundsAndDisabledPolicy() {
        assertThat(new PolicySettings(1, 1, 1, 0, false).enabled()).isFalse();
    }
}
