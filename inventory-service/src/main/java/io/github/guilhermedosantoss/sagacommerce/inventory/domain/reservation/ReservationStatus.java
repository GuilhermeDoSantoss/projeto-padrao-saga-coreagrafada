package io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation;

/** State of a reservation decision (state-machines.md §2). {@code REJECTED}, {@code CONFIRMED} and {@code RELEASED} are terminal. */
public enum ReservationStatus {
    RESERVED,
    REJECTED,
    CONFIRMED,
    RELEASED
}
