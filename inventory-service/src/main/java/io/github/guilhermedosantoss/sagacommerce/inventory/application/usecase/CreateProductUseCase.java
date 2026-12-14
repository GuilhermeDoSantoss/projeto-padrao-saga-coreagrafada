package io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.IdGenerator;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ProductRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.StockLevelRepository;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.Product;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.Money;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockLevel;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.springframework.transaction.annotation.Transactional;

/** Creates a product and its balances atomically: a product never exists without a lockable stock row. */
public class CreateProductUseCase {

    private final ProductRepository products;
    private final StockLevelRepository stockLevels;
    private final IdGenerator ids;
    private final Clock clock;

    public CreateProductUseCase(
            ProductRepository products, StockLevelRepository stockLevels, IdGenerator ids, Clock clock) {
        this.products = Objects.requireNonNull(products, "products");
        this.stockLevels = Objects.requireNonNull(stockLevels, "stockLevels");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional
    public ProductView execute(CreateProductCommand command) {
        Instant now = clock.instant();
        Product product =
                Product.create(new ProductId(ids.next()), command.name(), Money.brl(command.unitPriceCents()), now);
        StockLevel stock = StockLevel.initial(product.id(), command.initialQuantity(), now);
        products.add(product);
        stockLevels.add(stock);
        return new ProductView(
                product.id().value(),
                product.name().value(),
                product.unitPrice().amountCents(),
                product.unitPrice().currency().getCurrencyCode(),
                product.isActive(),
                StockView.of(stock),
                product.createdAt(),
                product.updatedAt());
    }
}
