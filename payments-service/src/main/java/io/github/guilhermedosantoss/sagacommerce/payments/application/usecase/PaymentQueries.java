package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.PaymentViews;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import java.util.Objects;
import org.springframework.transaction.annotation.Transactional;

/** GetPaymentByOrder (blueprint §17.3): operational read, no creation endpoint exists. */
public class PaymentQueries {

    private final PaymentViews views;

    public PaymentQueries(PaymentViews views) {
        this.views = Objects.requireNonNull(views, "views");
    }

    /** @throws PaymentNotFoundException if the order has no payment */
    @Transactional(readOnly = true)
    public PaymentView byOrder(OrderId orderId) {
        return views.findByOrderId(orderId).orElseThrow(() -> new PaymentNotFoundException(orderId));
    }
}
