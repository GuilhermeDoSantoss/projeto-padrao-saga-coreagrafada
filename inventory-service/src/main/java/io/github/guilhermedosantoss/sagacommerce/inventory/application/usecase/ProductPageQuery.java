package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import java.util.Objects;

/**
 * One page of the catalog: {@code page} starts at 0, {@code perPage} is 1 to {@value #MAX_PER_PAGE}.
 * Ties are broken by product id, so paging is stable.
 */
public record ProductPageQuery(int page, int perPage, ProductSort sort, boolean ascending) {

    public static final int DEFAULT_PER_PAGE = 20;
    public static final int MAX_PER_PAGE = 100;

    public ProductPageQuery {
        Objects.requireNonNull(sort, "sort");
        if (page < 0) {
            throw new DomainValidationException("page must be >= 0");
        }
        if (perPage < 1 || perPage > MAX_PER_PAGE) {
            throw new DomainValidationException("perPage must be between 1 and " + MAX_PER_PAGE);
        }
    }

    public long offset() {
        return (long) page * perPage;
    }
}
