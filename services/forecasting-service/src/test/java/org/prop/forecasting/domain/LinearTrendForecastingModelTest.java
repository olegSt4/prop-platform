package org.prop.forecasting.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.prop.forecasting.application.ForecastingModel;
import org.prop.forecasting.application.LinearTrendForecastingModel;
import org.prop.forecasting.domain.Forecast.Prediction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;

class LinearTrendForecastingModelTest {

    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private final ForecastingModel model = new LinearTrendForecastingModel();

    @Test
    void forecastsApprovedIncreasingRpsSeries() {
        List<MetricSample> samples = new ArrayList<>();
        for (int index = 0; index < 5; index++) {
            samples.add(sample(index * 60, 120 + 30 * index, 50, 1000));
        }
        assertThat(model.predict(samples, START.plusSeconds(300))).isEqualTo(new Prediction(270, 50, 1000));
    }

    @Test
    void fitsIndependentTrendsWithIrregularAndFractionalOffsets() {
        var samples = List.of(sample(0, 10, 60, 10_000), sample(1.5, 13, 57, 10_000), sample(10, 30, 40, 10_000));
        Prediction forecast = model.predict(samples, START.plusSeconds(14));
        assertThat(forecast.rps()).isCloseTo(38, within(1e-10));
        assertThat(forecast.cpuPercent()).isCloseTo(32, within(1e-10));
        assertThat(forecast.networkBytesPerSecond()).isEqualTo(10_000);
    }

    @Test
    void clampsAllMetricsAfterFiniteRegression() {
        var samples = List.of(sample(0, 10, 60, 20), sample(10, 5, 90, 5));
        assertThat(model.predict(samples, START.plusSeconds(30))).isEqualTo(new Prediction(0, 100, 0));
        var decliningCpu = List.of(sample(0, 5, 15, 10), sample(10, 5, 5, 10));
        assertThat(model.predict(decliningCpu, START.plusSeconds(30))).isEqualTo(new Prediction(5, 0, 10));
    }

    @Test
    void zeroLoadStaysZero() {
        assertThat(model.predict(List.of(sample(0, 0, 0, 0), sample(10, 0, 0, 0)), START.plusSeconds(30)))
                .isEqualTo(new Prediction(0, 0, 0));
    }

    @Test
    void rejectsZeroVarianceAndUnorderedInput() {
        assertThatIllegalArgumentException().isThrownBy(() -> model.predict(
                List.of(sample(0, 10, 20, 30), sample(0, 20, 30, 40)), START.plusSeconds(60)));
        assertThatIllegalArgumentException().isThrownBy(() -> model.predict(
                List.of(sample(1, 10, 20, 30), sample(0, 20, 30, 40)), START.plusSeconds(60)));
    }

    @Test
    void rejectsNonfiniteInputsAndIntermediateAndPredictedOverflowBeforeClamping() {
        assertThatIllegalArgumentException().isThrownBy(() -> model.predict(
                List.of(sample(0, Double.NaN, 0, 0), sample(1, 0, 0, 0)), START.plusSeconds(60)));
        assertThatIllegalArgumentException().isThrownBy(() -> model.predict(
                List.of(sample(0, Double.MAX_VALUE, 0, 0), sample(1, Double.MAX_VALUE, 0, 0)), START.plusSeconds(60)));
        assertThatIllegalArgumentException().isThrownBy(() -> model.predict(
                List.of(sample(0, Double.MAX_VALUE / 2, 0, 0), sample(1, 0, 0, 0)), START.plusSeconds(60)));
    }

    private static MetricSample sample(double seconds, double rps, double cpu, double network) {
        return new MetricSample(START.plusNanos((long) (seconds * 1_000_000_000)), rps, cpu, network);
    }
}
