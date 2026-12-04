package com.utn.space.venueaapi.security;

public enum AuthErrorCode {
    AUTHENTICATION_REQUIRED,
    TOKEN_REVOKED,
    TOKEN_EXPIRED,
    TOKEN_INVALID,
    ACCOUNT_INACTIVE,
    EMAIL_NOT_VERIFIED,
    INVALID_CREDENTIALS
}
