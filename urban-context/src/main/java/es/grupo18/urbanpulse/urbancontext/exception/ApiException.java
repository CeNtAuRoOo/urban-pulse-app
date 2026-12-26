package es.grupo18.urbanpulse.urbancontext.exception;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(int status, String message) {
        super(message);
        this.status = HttpStatus.valueOf(status);
    }

    public HttpStatus getStatus() {
        return status;
    }
}