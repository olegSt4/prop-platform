package org.prop.planning.persistence;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

// PostgreSQL timestamps round to microseconds. Decimal epoch seconds preserve the wire instant
// and allow the database to order completion times exactly, including at cooldown boundaries.
@Converter
public class ExactInstantConverter implements AttributeConverter<Instant, BigDecimal> {

    @Override
    public BigDecimal convertToDatabaseColumn(Instant instant) {
        return instant == null ? null : BigDecimal.valueOf(instant.getEpochSecond())
                .add(BigDecimal.valueOf(instant.getNano(), 9));
    }

    @Override
    public Instant convertToEntityAttribute(BigDecimal seconds) {
        if (seconds == null) {
            return null;
        }
        BigDecimal whole = seconds.setScale(0, RoundingMode.FLOOR);
        return Instant.ofEpochSecond(whole.longValueExact(), seconds.subtract(whole).movePointRight(9).longValueExact());
    }
}
