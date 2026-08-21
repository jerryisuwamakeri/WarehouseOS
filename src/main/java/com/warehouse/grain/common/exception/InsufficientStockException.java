package com.warehouse.grain.common.exception;

import java.math.BigDecimal;

/** Thrown when a lot cannot cover a requested withdrawal. Maps to HTTP 409. */
public class InsufficientStockException extends BusinessRuleException {

    public InsufficientStockException(String lotCode, BigDecimal requested, BigDecimal available) {
        super("Lot " + lotCode + " has " + available.toPlainString()
                + " kg available but " + requested.toPlainString() + " kg was requested");
    }
}
