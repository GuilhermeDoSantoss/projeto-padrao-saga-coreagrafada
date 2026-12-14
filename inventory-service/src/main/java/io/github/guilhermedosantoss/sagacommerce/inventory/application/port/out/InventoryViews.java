package io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ProductPage;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ProductPageQuery;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ProductView;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReservationView;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import java.util.Optional;

/** Read-only projections for the HTTP API; never used to take a decision. */
public interface InventoryViews {

    Optional<ProductView> findProduct(ProductId id);

    ProductPage listProducts(ProductPageQuery query);

    Optional<ReservationView> findReservationByOrder(OrderId orderId);
}
