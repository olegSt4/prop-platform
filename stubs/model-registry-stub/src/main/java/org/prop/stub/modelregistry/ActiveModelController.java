package org.prop.stub.modelregistry;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ActiveModelController {

    private static final ModelConfig ACTIVE_MODEL = new ModelConfig("linear-trend-model", "1.0.0",
            "LINEAR_TREND", new Parameters(5, 60));

    @GetMapping("/stub/v1/models/active")
    ModelConfig activeModel() {
        return ACTIVE_MODEL;
    }

    record ModelConfig(String modelId, String version, String type, Parameters parameters) {
    }

    record Parameters(int windowSize, int forecastHorizonSeconds) {
    }
}
