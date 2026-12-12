package com.sakhtyar.agents.provider;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PersianAiParameterPolicyTest {

    @Test
    void acceptsOnlyExplicitAndPlausiblePersianFacts() {
        String text = "زمین 500 متر با سطح اشغال 60 درصد جنوبی و پارکینگ دارد و قیمت 500 تومان است";
        Map<String, Object> values = Map.of(
                "landAreaM2", new BigDecimal("500"),
                "coverageRatio", new BigDecimal("60"),
                "orientation", "SOUTH",
                "currencyUnit", "TOMAN",
                "hasParking", true
        );

        assertDoesNotThrow(() -> PersianAiParameterPolicy.validate(values, text, Map.of()));
    }

    @Test
    void rejectsUnknownFieldsAndInventedNumbers() {
        assertThrows(IllegalStateException.class, () ->
                PersianAiParameterPolicy.validate(
                        Map.of("inventedField", new BigDecimal("10")),
                        "زمین 500 متر",
                        Map.of()
                ));

        assertThrows(IllegalStateException.class, () ->
                PersianAiParameterPolicy.validate(
                        Map.of("landAreaM2", new BigDecimal("900")),
                        "زمین 500 متر",
                        Map.of()
                ));
    }

    @Test
    void rejectsImpossiblePercentagesAndUnstatedCurrency() {
        assertThrows(IllegalStateException.class, () ->
                PersianAiParameterPolicy.validate(
                        Map.of("coverageRatio", new BigDecimal("101")),
                        "سطح اشغال 101 درصد",
                        Map.of()
                ));

        assertThrows(IllegalStateException.class, () ->
                PersianAiParameterPolicy.validate(
                        Map.of("currencyUnit", "TOMAN"),
                        "قیمت ملک مشخص نیست",
                        Map.of()
                ));
    }

    @Test
    void safeContextDropsInternalAndUnknownKeys() {
        Map<String, Object> safe = PersianAiParameterPolicy.safeContext(Map.of(
                "landAreaM2", new BigDecimal("500"),
                "_inputGatewayRequestId", "internal",
                "unknown", "not-for-model"
        ));

        org.assertj.core.api.Assertions.assertThat(safe)
                .containsOnlyKeys("landAreaM2");
    }
}
