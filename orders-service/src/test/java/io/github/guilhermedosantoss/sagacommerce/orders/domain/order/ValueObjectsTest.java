package io.github.guilhermedosantoss.sagacommerce.orders.domain.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ValueObjectsTest {

    @ParameterizedTest
    @ValueSource(strings = {"", "ab", "has space", "semi;colon", "pipe|char"})
    void customerIdRejectsInvalidValues(String value) {
        assertThatThrownBy(() -> new CustomerId(value)).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void customerIdBoundaries() {
        assertThat(new CustomerId("abc").value()).isEqualTo("abc");
        assertThat(new CustomerId("a".repeat(64)).value()).hasSize(64);
        assertThatThrownBy(() -> new CustomerId("a".repeat(65))).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> new CustomerId(null)).isInstanceOf(DomainValidationException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 101, Integer.MAX_VALUE})
    void quantityOutsideOneToHundredIsRejected(int value) {
        assertThatThrownBy(() -> new Quantity(value)).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void quantityBoundariesAreAccepted() {
        assertThat(new Quantity(1).value()).isEqualTo(1);
        assertThat(new Quantity(100).value()).isEqualTo(100);
    }

    @Test
    void paymentTypeAcceptsOnlyTheV1Contract() {
        assertThat(PaymentType.parse("PIX")).isEqualTo(PaymentType.PIX);
        assertThat(PaymentType.parse("CREDIT_CARD")).isEqualTo(PaymentType.CREDIT_CARD);
        assertThatThrownBy(() -> PaymentType.parse("BOLETO")).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> PaymentType.parse("pix")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void moneyIsIntegerCentsAndNeverOverflowsSilently() {
        assertThat(Money.of(2_990, "BRL").times(2)).isEqualTo(Money.of(5_980, "BRL"));
        assertThatThrownBy(() -> Money.of(-1, "BRL")).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Money.of(1, "XYZ1")).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Money.of(1, null)).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Money.of(Long.MAX_VALUE, "BRL").times(2)).isInstanceOf(ArithmeticException.class);
    }
}
