package org.prop.telemetry.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.prop.telemetry.application.MetricWindowService;
import org.prop.telemetry.domain.WorkloadRef;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MetricWindowController {

    private final MetricWindowService service;

    MetricWindowController(MetricWindowService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/metrics/{workloadId}/window")
    MetricWindow window(@PathVariable UUID workloadId, @RequestParam @NotBlank String clusterRef,
                        @RequestParam @NotBlank String namespace, @RequestParam @NotBlank String deploymentName,
                        @RequestParam(defaultValue = "5") @Min(2) @Max(60) int sampleCount) {
        List<Sample> samples = service.window(new WorkloadRef(clusterRef, namespace, deploymentName), sampleCount)
                .stream().map(sample -> new Sample(sample.timestamp(), sample.rps(), sample.cpuPercent(),
                        sample.networkBytesPerSecond())).toList();
        return new MetricWindow(workloadId, samples);
    }

    record MetricWindow(UUID workloadId, List<Sample> samples) {
    }

    record Sample(Instant timestamp, double rps, double cpuPercent, double networkBytesPerSecond) {
    }
}
