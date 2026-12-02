package org.prop.stub.modelregistry;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ActiveModelControllerTest {

    @Test
    void returnsExactActiveModel() {
        assertThat(new ActiveModelController().activeModel()).isEqualTo(
                new ActiveModelController.ModelConfig("linear-trend-model", "1.0.0", "LINEAR_TREND",
                        new ActiveModelController.Parameters(5, 60)));
    }
}
