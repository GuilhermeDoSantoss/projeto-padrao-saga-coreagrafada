package io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock;

/**
 * A movement would break INV-01 or INV-13 (e.g. confirming more units than are reserved). It can only come
 * from corrupted data or a bug, never from a legal event sequence: the transaction rolls back and the
 * balances stay untouched.
 */
public final class StockInvariantViolationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public StockInvariantViolationException(String message) {
        super(message);
    }
}
