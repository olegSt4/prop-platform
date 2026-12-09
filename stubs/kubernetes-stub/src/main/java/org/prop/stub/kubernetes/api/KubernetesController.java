package org.prop.stub.kubernetes.api;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import org.prop.stub.kubernetes.application.KubernetesSimulation;
import org.prop.stub.kubernetes.domain.Topology;
import org.prop.stub.kubernetes.domain.DeploymentIdentity;
import org.prop.stub.kubernetes.domain.ExternalDeployment;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/stub/v1")
class KubernetesController {

    private static final String CLUSTER = "/clusters/{clusterRef}";
    private static final String DEPLOYMENT = CLUSTER + "/deployments/{namespace}/{name}";

    private final KubernetesSimulation simulation;

    KubernetesController(KubernetesSimulation simulation) {
        this.simulation = simulation;
    }

    @GetMapping(CLUSTER + "/access")
    Access access(@PathVariable String clusterRef) {
        simulation.checkAccess(clusterRef);
        return new Access(true);
    }

    @GetMapping(CLUSTER + "/deployments")
    List<ExternalDeployment> discover(@PathVariable String clusterRef) {
        return simulation.discover(clusterRef);
    }

    @GetMapping(CLUSTER + "/topology")
    Topology topology(@PathVariable String clusterRef) {
        return simulation.topology(clusterRef);
    }

    @GetMapping(DEPLOYMENT)
    ExternalDeployment deployment(@PathVariable String clusterRef, @PathVariable String namespace,
                                  @PathVariable String name) {
        return simulation.deployment(new DeploymentIdentity(clusterRef, namespace, name));
    }

    @PutMapping(DEPLOYMENT + "/replicas")
    ExternalDeployment scale(@PathVariable String clusterRef, @PathVariable String namespace,
                             @PathVariable String name, @Valid @RequestBody ReplicaUpdate update) {
        return simulation.scale(new DeploymentIdentity(clusterRef, namespace, name), update.desiredReplicas());
    }

    @PutMapping("/fixtures")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void configure(@Valid @RequestBody Fixture fixture) {
        simulation.configure(new DeploymentIdentity(fixture.clusterRef(), fixture.namespace(), fixture.deploymentName()),
                fixture.desiredReplicas(), fixture.readyReplicas(), fixture.readinessDelaySeconds(), fixture.failReadiness());
    }

    @PostMapping("/fixtures/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reset() {
        simulation.reset();
    }

    record Access(boolean authorized) {
    }

    record ReplicaUpdate(@NotNull @PositiveOrZero Integer desiredReplicas) {
    }

    record Fixture(@NotBlank String clusterRef, @NotBlank String namespace, @NotBlank String deploymentName,
                   @NotNull @PositiveOrZero Integer desiredReplicas, @NotNull @PositiveOrZero Integer readyReplicas,
                   @NotNull @PositiveOrZero Integer readinessDelaySeconds, @NotNull Boolean failReadiness) {
    }
}
