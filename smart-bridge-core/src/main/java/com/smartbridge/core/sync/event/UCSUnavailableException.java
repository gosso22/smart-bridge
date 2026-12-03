package com.smartbridge.core.sync.event;

/** UCS could not be read (down, login refused, or an answer that is not JSON). The cursor must not move. */
public class UCSUnavailableException extends RuntimeException {

    public UCSUnavailableException(String message) {
        super(message);
    }

    public UCSUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
