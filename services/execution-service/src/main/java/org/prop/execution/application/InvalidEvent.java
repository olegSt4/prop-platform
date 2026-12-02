package org.prop.execution.application;

public class InvalidEvent extends RuntimeException {
    public InvalidEvent(String message) {
        super(message);
    }
}
