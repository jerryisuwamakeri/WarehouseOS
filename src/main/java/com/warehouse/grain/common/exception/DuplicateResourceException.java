package com.warehouse.grain.common.exception;

/** Thrown when a natural key would collide with an existing record. Maps to HTTP 409. */
public class DuplicateResourceException extends RuntimeException {

    public DuplicateResourceException(String message) {
        super(message);
    }
}
