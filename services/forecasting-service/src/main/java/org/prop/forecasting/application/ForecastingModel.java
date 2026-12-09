package org.prop.forecasting.application;

import java.time.Instant;
import java.util.List;

import org.prop.forecasting.domain.Forecast.Prediction;
import org.prop.forecasting.domain.MetricSample;

public interface ForecastingModel {

    Prediction predict(List<MetricSample> samples, Instant targetAt);
}
