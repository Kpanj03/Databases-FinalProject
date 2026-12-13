package com.pashaboston.app.support;

import org.springframework.http.HttpStatus;

/** Thrown by controllers; GlobalExceptionHandler turns it into a JSON error with this status. */
public class ApiException extends RuntimeException {
    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() { return status; }

    public static ApiException notFound(String what)  { return new ApiException(HttpStatus.NOT_FOUND, what + " not found"); }
    public static ApiException badRequest(String msg) { return new ApiException(HttpStatus.BAD_REQUEST, msg); }
    public static ApiException conflict(String msg)   { return new ApiException(HttpStatus.CONFLICT, msg); }
}
