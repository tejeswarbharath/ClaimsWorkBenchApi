package com.ceci.claimsworkbenchapi.common.exception;

import org.springframework.http.HttpStatus;

public class BusinessValidationException extends ApiException {

    public BusinessValidationException(String message) {
        super(HttpStatus.BAD_REQUEST, "BUSINESS_VALIDATION_ERROR", message);
    }
}
