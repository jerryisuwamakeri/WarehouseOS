package com.warehouse.grain.common.exception;

/** Thrown when an operation is rejected by a domain rule. Maps to HTTP 409. */
public class BusinessRuleException extends RuntimeException {

    public BusinessRuleException(String message) {
        super(message);
    }
}
