package com.atleta.demo.exception;

public final class FriendshipConflictException extends RuntimeException {
    private final Reason reason;

    public FriendshipConflictException(Reason reason) {
        super(reason.message);
        this.reason = reason;
    }

    public String getErrorCode() {
        return reason.name();
    }

    public enum Reason {
        FRIENDSHIP_ALREADY_ACCEPTED("Ya son amigos"),
        FRIENDSHIP_REQUEST_PENDING("Ya existe una solicitud pendiente entre estos jugadores"),
        FRIENDSHIP_REQUEST_ALREADY_DECIDED("La solicitud ya fue respondida");

        private final String message;

        Reason(String message) {
            this.message = message;
        }
    }
}
