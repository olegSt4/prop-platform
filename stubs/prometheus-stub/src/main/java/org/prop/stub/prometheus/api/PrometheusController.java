package org.prop.stub.prometheus.api;

import java.util.List;
import java.util.stream.Stream;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import org.prop.stub.prometheus.domain.MetricFixture;
import org.prop.stub.prometheus.domain.MetricSample;
import org.prop.stub.prometheus.application.PrometheusSimulation;
import org.prop.stub.prometheus.domain.WorkloadIdentity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/stub/v1")
class PrometheusController {

    private final PrometheusSimulation simulation;

    PrometheusController(PrometheusSimulation simulation) {
        this.simulation = simulation;
    }

    @GetMapping("/metrics")
    MetricWindow metrics(@RequestParam @NotBlank String clusterRef, @RequestParam @NotBlank String namespace,
                         @RequestParam @NotBlank String deploymentName,
                         @RequestParam(defaultValue = "5") @Min(2) @Max(60) int sampleCount) {
        return new MetricWindow(simulation.samples(new WorkloadIdentity(clusterRef, namespace, deploymentName),
                sampleCount));
    }

    @PutMapping("/fixtures")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void configure(@Valid @RequestBody Fixture fixture) {
        if (!Stream.of(fixture.rps(), fixture.cpuPercent(), fixture.networkBytesPerSecond())
                .flatMap(List::stream).allMatch(Double::isFinite)) {
            throw new IllegalArgumentException("Metric fixture values must be finite.");
        }
        simulation.configure(new WorkloadIdentity(fixture.clusterRef(), fixture.namespace(), fixture.deploymentName()),
                new MetricFixture(fixture.rps(), fixture.cpuPercent(), fixture.networkBytesPerSecond(),
                        fixture.sampleAgeSeconds(), fixture.spacingSeconds()));
    }

    @PostMapping("/fixtures/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reset() {
        simulation.reset();
    }

    record MetricWindow(List<MetricSample> samples) {
    }

    record Fixture(@NotBlank String clusterRef, @NotBlank String namespace, @NotBlank String deploymentName,
                   @NotNull @Size(min = 2, max = 60) List<@NotNull Double> rps,
                   @NotNull @Size(min = 2, max = 60) List<@NotNull Double> cpuPercent,
                   @NotNull @Size(min = 2, max = 60) List<@NotNull Double> networkBytesPerSecond,
                   @NotNull @PositiveOrZero Integer sampleAgeSeconds, @NotNull @Positive Integer spacingSeconds) {
    }
}
