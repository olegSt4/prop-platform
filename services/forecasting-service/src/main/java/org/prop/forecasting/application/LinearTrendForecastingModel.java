package org.prop.forecasting.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.ToDoubleFunction;

import org.prop.forecasting.domain.Forecast.Prediction;
import org.prop.forecasting.domain.MetricSample;
import org.springframework.stereotype.Component;

@Component
public class LinearTrendForecastingModel implements ForecastingModel {

    @Override
    public Prediction predict(List<MetricSample> samples, Instant targetAt) {
        if (samples.size() < 2) {
            throw new IllegalArgumentException("A linear forecast requires at least two samples.");
        }
        Instant latest = samples.getLast().timestamp();
        double[] times = new double[samples.size()];
        double totalTime = 0;
        Instant previous = null;
        for (int index = 0; index < samples.size(); index++) {
            MetricSample sample = samples.get(index);
            Instant time = sample.timestamp();
            if ((previous != null && !time.isAfter(previous)) || !sample.hasValidValues()) {
                throw new IllegalArgumentException("A linear forecast requires ascending timestamps and valid values.");
            }
            // Subtract the instants before converting to double, preserving sub-second spacing.
            times[index] = -seconds(Duration.between(time, latest));
            totalTime = finite(totalTime + times[index]);
            previous = time;
        }

        double meanTime = finite(totalTime / times.length);
        double variance = 0;
        for (int index = 0; index < times.length; index++) {
            times[index] = finite(times[index] - meanTime);
            variance = finite(variance + finite(times[index] * times[index]));
        }
        if (variance <= 0) {
            throw new IllegalArgumentException("Metric timestamps have zero variance.");
        }

        double target = finite(seconds(Duration.between(latest, targetAt)));
        double rps = fit(samples, MetricSample::rps, times, meanTime, variance, target);
        double cpu = fit(samples, MetricSample::cpuPercent, times, meanTime, variance, target);
        double network = fit(samples, MetricSample::networkBytesPerSecond, times, meanTime, variance, target);
        return new Prediction(Math.max(0, rps), Math.clamp(cpu, 0, 100), Math.max(0, network));
    }

    private static double fit(List<MetricSample> samples, ToDoubleFunction<MetricSample> metric, double[] centeredTimes,
                              double meanTime, double variance, double target) {
        double sum = 0;
        for (MetricSample sample : samples) {
            sum = finite(sum + metric.applyAsDouble(sample));
        }
        double mean = finite(sum / samples.size());
        double covariance = 0;
        for (int index = 0; index < samples.size(); index++) {
            double centeredValue = finite(metric.applyAsDouble(samples.get(index)) - mean);
            covariance = finite(covariance + finite(centeredTimes[index] * centeredValue));
        }
        double slope = finite(covariance / variance);
        double intercept = finite(mean - finite(slope * meanTime));
        return finite(intercept + finite(slope * target));
    }

    private static double seconds(Duration duration) {
        return duration.getSeconds() + duration.getNano() / 1_000_000_000.0;
    }

    private static double finite(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Linear regression produced a nonfinite value.");
        }
        return value;
    }
}
