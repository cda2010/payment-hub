package com.m2i.pti.service;

public class LedgerTransferException extends RuntimeException {

    private final String codeErr;

    public LedgerTransferException(String codeErr, String message) {
        super(message);
        this.codeErr = codeErr;
    }

    public String codeErr() {
        return codeErr;
    }

    public static LedgerTransferException rejected(String message) {
        return new LedgerTransferException("-1", message);
    }

    public static LedgerTransferException unknown(String message) {
        return new LedgerTransferException("-2", message);
    }
}
