package io.github.guilhermedosantoss.sagacommerce.inventory.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.Product;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductName;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.RejectionReason;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationDecision;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationPolicy;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.Money;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockInvariantViolationException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockLevel;
import java.time.Instant;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReservationPolicyAndCatalogTest {

    private static final Instant T0 = Instant.parse("2026-12-14T10:00:00Z");
    private static final ProductId ID = new ProductId(UUID.randomUUID());
    private static final Product ACTIVE = Product.create(ID, new ProductName("Mouse"), Money.brl(5_000), T0);

    private final ReservationPolicy policy = new ReservationPolicy();

    @Test
    void acceptsWhenEnoughUnitsAreAvailable() {
        assertThat(policy.decide(Optional.of(ACTIVE), Optional.of(StockLevel.initial(ID, 2, T0)), 2))
                .isInstanceOf(ReservationDecision.Accept.class);
    }

    @Test
    void rejectsWhenStockIsInsufficient() {
        assertThat(policy.decide(Optional.of(ACTIVE), Optional.of(StockLevel.initial(ID, 1, T0)), 2))
                .isEqualTo(new ReservationDecision.Reject(RejectionReason.INSUFFICIENT_STOCK));
    }

    @Test
    void rejectsAnUnknownProduct() {
        assertThat(policy.decide(Optional.empty(), Optional.empty(), 1))
                .isEqualTo(new ReservationDecision.Reject(RejectionReason.PRODUCT_NOT_FOUND));
    }

    @Test
    void rejectsAnInactiveProductEvenWithStock() {
        Product inactive = Product.restore(ID, new ProductName("Mouse"), Money.brl(5_000), false, T0, T0);

        assertThat(policy.decide(Optional.of(inactive), Optional.of(StockLevel.initial(ID, 10, T0)), 1))
                .isEqualTo(new ReservationDecision.Reject(RejectionReason.PRODUCT_INACTIVE));
    }

    @Test
    void aProductWithoutBalancesIsAnInvariantViolation() {
        assertThatThrownBy(() -> policy.decide(Optional.of(ACTIVE), Optional.empty(), 1))
                .isInstanceOf(StockInvariantViolationException.class);
    }

    @Test
    void productRequiresAPositiveBrlPrice() {
        assertThatThrownBy(() -> Product.create(ID, new ProductName("x"), Money.brl(0), T0))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(
                        () -> Product.create(ID, new ProductName("x"), new Money(100, Currency.getInstance("USD")), T0))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Money.brl(-1)).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Money.brl(Long.MAX_VALUE).times(2)).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void productNameIsTrimmedAndBounded() {
        assertThat(new ProductName("  Monitor  ").value()).isEqualTo("Monitor");
        assertThat(new ProductName("x".repeat(120)).value()).hasSize(120);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "tab\tinside"})
    void productNameRejectsBlankOrControlCharacters(String name) {
        assertThatThrownBy(() -> new ProductName(name)).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void productNameRejectsMoreThan120Characters() {
        assertThatThrownBy(() -> new ProductName("x".repeat(121))).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> new ProductName(null)).isInstanceOf(DomainValidationException.class);
    }
}
