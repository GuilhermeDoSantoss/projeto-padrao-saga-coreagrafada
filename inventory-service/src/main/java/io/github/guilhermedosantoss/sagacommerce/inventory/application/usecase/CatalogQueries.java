package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.InventoryViews;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import java.util.Objects;
import org.springframework.transaction.annotation.Transactional;

/** Read use cases of the HTTP API: ListProducts, GetProduct, GetProductStock and GetReservationByOrder. */
public class CatalogQueries {

    private final InventoryViews views;

    public CatalogQueries(InventoryViews views) {
        this.views = Objects.requireNonNull(views, "views");
    }

    /** @throws ProductNotFoundException if the product does not exist */
    @Transactional(readOnly = true)
    public ProductView product(ProductId id) {
        return views.findProduct(id).orElseThrow(() -> new ProductNotFoundException(id));
    }

    /** @throws ProductNotFoundException if the product does not exist */
    @Transactional(readOnly = true)
    public StockView stock(ProductId id) {
        return product(id).stock();
    }

    @Transactional(readOnly = true)
    public ProductPage products(ProductPageQuery query) {
        return views.listProducts(query);
    }

    /** @throws ReservationNotFoundException if the order has no decision */
    @Transactional(readOnly = true)
    public ReservationView reservationOf(OrderId orderId) {
        return views.findReservationByOrder(orderId).orElseThrow(() -> new ReservationNotFoundException(orderId));
    }
}
