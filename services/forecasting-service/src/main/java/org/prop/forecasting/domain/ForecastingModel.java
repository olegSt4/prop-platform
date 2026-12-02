package org.prop.forecasting.domain;

import java.time.Instant;
import java.util.List;

import org.prop.forecasting.domain.Forecast.Prediction;

public interface ForecastingModel {

    Prediction predict(List<MetricSample> samples, Instant targetAt);
}
