package io.github.guilhermedosantoss.sagacommerce.payments.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.PaymentView;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import java.util.Optional;

/** Read-only projection for the operational API; never used to take a decision. */
public interface PaymentViews {

    Optional<PaymentView> findByOrderId(OrderId orderId);
}
