package es.grupo18.urbanpulse.urbancontext.grpc;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

final class ApiError {
    private ApiError() {}

    static StatusRuntimeException internal(String code, String msg) {
        return Status.INTERNAL
                .withDescription(code + ": " + msg)
                .asRuntimeException();
    }

    static StatusRuntimeException invalidArgument(String msg) {
        return Status.INVALID_ARGUMENT
                .withDescription(msg)
                .asRuntimeException();
    }
}