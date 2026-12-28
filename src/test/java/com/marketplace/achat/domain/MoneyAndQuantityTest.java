package com.marketplace.achat.domain;

import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import com.marketplace.achat.domain.shared.Money;
import com.marketplace.achat.domain.shared.Quantity;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Currency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneyAndQuantityTest {

    private static final Currency EUR = Currency.getInstance("EUR");
    private static final Currency USD = Currency.getInstance("USD");

    @Test
    void moneyNormalizesScaleAndPreservesExactDecimalArithmetic() {
        Money a = Money.of(new BigDecimal("19.9900"), EUR);
        Money b = Money.of("19.99", "EUR");

        assertThat(a).isEqualTo(b);
        assertThat(a.add(b)).isEqualTo(Money.of("39.98", "EUR"));
        assertThat(a.multiply(3)).isEqualTo(Money.of("59.97", "EUR"));
    }

    @Test
    void moneyRejectsCurrencyMismatch() {
        Money eur = Money.of("10.00", "EUR");
        Money usd = Money.of(new BigDecimal("10.00"), USD);

        assertThatThrownBy(() -> eur.add(usd))
                .isInstanceOf(DomainRuleViolationException.class)
                .hasMessageContaining("Currency mismatch");
    }

    @Test
    void quantityMustBeStrictlyPositiveAndBounded() {
        assertThat(Quantity.of(1).value()).isEqualTo(1);
        assertThat(Quantity.of(2).add(Quantity.of(3)).value()).isEqualTo(5);

        assertThatThrownBy(() -> Quantity.of(0))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> Quantity.of(-5))
                .isInstanceOf(DomainRuleViolationException.class);
        assertThatThrownBy(() -> Quantity.of(1001))
                .isInstanceOf(DomainRuleViolationException.class);
    }
}
