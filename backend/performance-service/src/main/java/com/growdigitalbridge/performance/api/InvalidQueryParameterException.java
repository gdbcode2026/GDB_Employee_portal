package com.growdigitalbridge.performance.api;

/** A query parameter with a value the endpoint cannot accept; reported as 400. */
class InvalidQueryParameterException extends RuntimeException {
    InvalidQueryParameterException(String message) { super(message); }
}
