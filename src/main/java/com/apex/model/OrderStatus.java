package com.apex.model;

/**
 * Lifecycle status of an order in the matching engine.
 */
public enum OrderStatus {
    /** Newly submitted, pending matching */
    NEW,
    /** Partially filled — residual quantity remains on the book */
    PARTIALLY_FILLED,
    /** Fully filled — zero residual */
    FILLED,
    /** Cancelled by the trader before full fill */
    CANCELLED
}
