package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import java.util.List;

/** A page of products with paging metadata. */
public record ProductPage(List<ProductView> items, int page, int perPage, long totalItems, long totalPages) {

    public ProductPage {
        items = List.copyOf(items);
    }

    public static ProductPage of(List<ProductView> items, ProductPageQuery query, long totalItems) {
        long totalPages = (totalItems + query.perPage() - 1) / query.perPage();
        return new ProductPage(items, query.page(), query.perPage(), totalItems, totalPages);
    }
}
