package com.pathayam.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Money is two decimals and BDT, always. The compact constructor is the only place that
 * is enforced, so it is the only place worth testing.
 */
class MoneyTest {

    @ParameterizedTest
    @CsvSource({
            "244.6,    244.60",
            "244,      244.00",
            "0,        0.00",
            "244.601,  244.60",
            "244.605,  244.61",   // HALF_UP, not HALF_EVEN
            "244.615,  244.62",   // HALF_EVEN would give 244.62 here too — the next case separates them
            "244.625,  244.63",   // HALF_EVEN would give 244.62
            "0.005,    0.01",
            "-244.605, -244.61",
    })
    @DisplayName("every amount lands on two decimals, rounding half away from zero")
    void scaleAndRounding(String input, String expected) {
        assertThat(Money.bdt(new BigDecimal(input)).amount())
                .isEqualByComparingTo(new BigDecimal(expected));
        assertThat(Money.bdt(new BigDecimal(input)).amount().scale()).isEqualTo(2);
    }

    @Test
    @DisplayName("the currency is BDT whatever the caller passes")
    void currencyIsAlwaysBdt() {
        assertThat(Money.bdt(BigDecimal.TEN).currency()).isEqualTo("BDT");
        assertThat(new Money(BigDecimal.TEN, "USD").currency()).isEqualTo("BDT");
        assertThat(new Money(BigDecimal.TEN, null).currency()).isEqualTo("BDT");
    }

    @Test
    @DisplayName("a float artefact is rounded away rather than stored")
    void floatArtefact() {
        BigDecimal artefact = new BigDecimal("244.60000000000001");
        assertThat(Money.bdt(artefact).amount()).isEqualByComparingTo(new BigDecimal("244.60"));
        assertThat(Money.bdt(artefact).amount().toPlainString()).isEqualTo("244.60");
    }

    @Test
    @DisplayName("two amounts that differ only in trailing zeros are the same money")
    void equalityIgnoresTrailingZeros() {
        assertThat(Money.bdt(new BigDecimal("10"))).isEqualTo(Money.bdt(new BigDecimal("10.00")));
        assertThat(Money.bdt(new BigDecimal("10")).hashCode())
                .isEqualTo(Money.bdt(new BigDecimal("10.00")).hashCode());
    }

    @Test
    @DisplayName("a large fare does not lose precision the way a double would")
    void largeAmountKeepsPrecision() {
        BigDecimal large = new BigDecimal("99999999.99");
        assertThat(Money.bdt(large).amount().toPlainString()).isEqualTo("99999999.99");
    }
}
