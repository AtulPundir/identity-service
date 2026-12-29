package com.myapp.identityservice.exception;

import org.springframework.http.HttpStatus;

/**
 * Generic 429 for abuse protection (e.g. the resolve-or-create daily quota).
 * Deliberately carries no details about limits or counters.
 */
public class TooManyRequestsException extends AppException {

    public TooManyRequestsException() {
        super("Too many requests", HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMIT_EXCEEDED");
    }
}
