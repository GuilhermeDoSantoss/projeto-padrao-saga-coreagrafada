package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ProductPage;
import java.util.List;

/** {@code {items, page, perPage, totalItems, totalPages}} (blueprint §17.2). */
record ProductPageResponse(List<ProductResponse> items, int page, int perPage, long totalItems, long totalPages) {

    static ProductPageResponse of(ProductPage page) {
        return new ProductPageResponse(
                page.items().stream().map(ProductResponse::of).toList(),
                page.page(),
                page.perPage(),
                page.totalItems(),
                page.totalPages());
    }
}
