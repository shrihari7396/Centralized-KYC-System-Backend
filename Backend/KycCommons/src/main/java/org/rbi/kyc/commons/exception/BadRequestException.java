package org.rbi.kyc.commons.exception;

public class BadRequestException extends KycException {
    public BadRequestException(String message) {
        super(message);
    }
}
