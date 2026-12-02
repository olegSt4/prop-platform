package org.prop.execution.api;

import java.util.List;
import java.util.UUID;

import org.prop.execution.domain.ExecutionTypes.Operation;
import org.prop.execution.persistence.OperationStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OperationsController {

    private final OperationStore store;

    OperationsController(OperationStore store) {
        this.store = store;
    }

    @GetMapping("/api/v1/operations")
    List<Operation> list(@RequestParam(required = false) UUID planId, @RequestParam(required = false) UUID workloadId) {
        return store.search(planId, workloadId);
    }

    @GetMapping("/api/v1/operations/{operationId}")
    Operation get(@PathVariable UUID operationId) {
        return store.get(operationId).orElseThrow(OperationNotFound::new);
    }

    static final class OperationNotFound extends RuntimeException {
    }
}
