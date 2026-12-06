package com.auditoria.backend.termoacordo;

import org.springframework.http.HttpStatus;

public class TermoAcordoException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final HttpStatus status;

    public TermoAcordoException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public TermoAcordoException(HttpStatus status, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
