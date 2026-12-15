package io.github.guilhermedosantoss.sagacommerce.payments.application.usecase;

/**
 * Payments that are not final yet or need a person.
 *
 * @param unknown payments without a definitive answer (never a refusal, INV-09); the worker keeps reconciling them
 * @param manualReview {@code UNKNOWN} payments older than the review threshold (they keep reconciling too)
 * @param overdue {@code PENDING} or {@code UNKNOWN} payments due for longer than expected: the worker is not running
 * @param expiredLeases {@code PROCESSING} payments whose lease expired: a worker crashed in the middle of an attempt
 */
public record PaymentBacklog(long unknown, long manualReview, long overdue, long expiredLeases) {}
