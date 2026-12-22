package com.ceci.claimsworkbenchapi.common.exception;

import org.springframework.http.HttpStatus;

public class PreconditionFailedException extends ApiException {

    public PreconditionFailedException(String message) {
        super(HttpStatus.PRECONDITION_FAILED, "PRECONDITION_FAILED", message);
    }
}
