package org.prop.forecasting.api;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.prop.forecasting.application.ForecastService;
import org.prop.forecasting.domain.Forecast;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ForecastController {

    private final ForecastService service;

    ForecastController(ForecastService service) {
        this.service = service;
    }

    @PostMapping("/api/v1/forecasts/generate")
    @ResponseStatus(HttpStatus.ACCEPTED)
    GeneratedForecast generate(@Valid @RequestBody GenerateForecast request) {
        Forecast forecast = service.generate(request.workloadId());
        return new GeneratedForecast(forecast.correlationId(), forecast.forecastId(), forecast.workload().workloadId(),
                forecast.predicted().rps(), "PUBLISHED");
    }

    record GenerateForecast(@NotNull UUID workloadId) {
    }

    record GeneratedForecast(UUID correlationId, UUID forecastId, UUID workloadId, double predictedRps, String status) {
    }
}
