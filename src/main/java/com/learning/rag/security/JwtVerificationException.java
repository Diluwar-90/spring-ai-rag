package com.learning.rag.security;

public class JwtVerificationException extends RuntimeException {

    public JwtVerificationException(String message) {
        super(message);
    }
}

