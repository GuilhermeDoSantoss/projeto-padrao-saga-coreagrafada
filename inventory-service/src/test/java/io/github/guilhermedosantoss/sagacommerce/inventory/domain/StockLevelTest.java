package io.github.guilhermedosantoss.sagacommerce.inventory.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.InsufficientStockException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockInvariantViolationException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockLevel;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StockLevelTest {

    private static final ProductId PRODUCT = new ProductId(UUID.randomUUID());
    private static final Instant T0 = Instant.parse("2026-12-14T10:00:00Z");
    private static final Instant T1 = T0.plusSeconds(1);

    @Test
    void reserveMovesUnitsFromAvailableToReserved() {
        StockLevel stock = StockLevel.initial(PRODUCT, 5, T0);

        stock.reserve(2, T1);

        assertThat(balances(stock)).containsExactly(3, 2, 0);
        assertThat(stock.updatedAt()).isEqualTo(T1);
    }

    @Test
    void theLastUnitCanBeReservedButNotOneMore() {
        StockLevel stock = StockLevel.initial(PRODUCT, 1, T0);

        assertThat(stock.canReserve(1)).isTrue();
        assertThat(stock.canReserve(2)).isFalse();
        stock.reserve(1, T1);
        assertThat(stock.canReserve(1)).isFalse();
        assertThatThrownBy(() -> stock.reserve(1, T1)).isInstanceOf(StockInvariantViolationException.class);
        assertThat(balances(stock)).containsExactly(0, 1, 0);
    }

    @Test
    void confirmMovesReservedUnitsToSold() {
        StockLevel stock = StockLevel.restore(PRODUCT, 3, 2, 0, T0);

        stock.confirm(2, T1);

        assertThat(balances(stock)).containsExactly(3, 0, 2);
    }

    @Test
    void releaseReturnsReservedUnitsToAvailable() {
        StockLevel stock = StockLevel.restore(PRODUCT, 3, 2, 0, T0);

        stock.release(2, T1);

        assertThat(balances(stock)).containsExactly(5, 0, 0);
    }

    @Test
    void confirmingOrReleasingMoreThanReservedBreaksAnInvariantAndChangesNothing() {
        StockLevel stock = StockLevel.restore(PRODUCT, 3, 1, 0, T0);

        assertThatThrownBy(() -> stock.confirm(2, T1)).isInstanceOf(StockInvariantViolationException.class);
        assertThatThrownBy(() -> stock.release(2, T1)).isInstanceOf(StockInvariantViolationException.class);
        assertThat(balances(stock)).containsExactly(3, 1, 0);
        assertThat(stock.updatedAt()).isEqualTo(T0);
    }

    @Test
    void adjustChangesOnlyTheAvailableBalance() {
        StockLevel stock = StockLevel.restore(PRODUCT, 3, 2, 1, T0);

        stock.adjust(4, T1);
        assertThat(balances(stock)).containsExactly(7, 2, 1);
        stock.adjust(-7, T1);
        assertThat(balances(stock)).containsExactly(0, 2, 1);
    }

    @Test
    void aRemovalLargerThanTheAvailableBalanceIsRefused() {
        StockLevel stock = StockLevel.restore(PRODUCT, 3, 2, 0, T0);

        assertThatThrownBy(() -> stock.adjust(-4, T1)).isInstanceOf(InsufficientStockException.class);
        assertThat(balances(stock)).containsExactly(3, 2, 0);
    }

    @Test
    void rejectsInvalidQuantities() {
        StockLevel stock = StockLevel.initial(PRODUCT, 3, T0);

        assertThatThrownBy(() -> stock.adjust(0, T1)).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> stock.reserve(0, T1)).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> stock.adjust(Integer.MAX_VALUE, T1)).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> StockLevel.initial(PRODUCT, -1, T0)).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> StockLevel.restore(PRODUCT, 0, -1, 0, T0))
                .isInstanceOf(StockInvariantViolationException.class);
    }

    private static int[] balances(StockLevel stock) {
        return new int[] {stock.available(), stock.reserved(), stock.sold()};
    }
}
