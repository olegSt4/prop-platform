package org.prop.policy.api;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.prop.policy.application.PolicyService;
import org.prop.policy.application.ServiceProblem;
import org.prop.policy.domain.PolicySettings;
import org.prop.policy.domain.ScalingPolicy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(PolicyController.class)
class PolicyHttpTest {

    private static final UUID ID = UUID.randomUUID();
    private static final String PATH = "/api/v1/policies/" + ID;
    @Autowired MockMvc mvc;
    @MockitoBean PolicyService service;

    @Test
    void createsAndSerializesDisabledPolicy() throws Exception {
        UUID policyId = UUID.randomUUID();
        var settings = new PolicySettings(1, 10, 100, 0, false);
        when(service.create(ID, settings)).thenReturn(new ScalingPolicy(ID, policyId, 1, settings));
        mvc.perform(post("/api/v1/policies").contentType(MediaType.APPLICATION_JSON).content("""
                {"workloadId":"%s","settings":{"minReplicas":1,"maxReplicas":10,"maxRpsPerReplica":100,
                "cooldownSeconds":0,"enabled":false}}
                """.formatted(ID))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.policyId").value(policyId.toString()))
                .andExpect(jsonPath("$.version").value(1)).andExpect(jsonPath("$.settings.enabled").value(false));
    }

    @Test
    void returnsInvalidPolicyForDomainViolations() throws Exception {
        for (String input : new String[]{"0,10,100,0", "3,2,100,0", "1,10,0,0", "1,10,-1,0", "1,10,100,-1"}) {
            String[] values = input.split(",");
            mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content("""
                    {"minReplicas":%s,"maxReplicas":%s,"maxRpsPerReplica":%s,"cooldownSeconds":%s,"enabled":true}
                    """.formatted(values[0], values[1], values[2], values[3])))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("INVALID_POLICY"));
        }
    }

    @Test
    void validatesMalformedUuidAndMissingSettings() throws Exception {
        mvc.perform(get("/api/v1/policies/invalid")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
    }

    @Test
    void returnsMissingPolicyAsProblemDetails() throws Exception {
        when(service.find(ID)).thenThrow(new ServiceProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Policy was not found."));
        mvc.perform(get(PATH)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }
}
