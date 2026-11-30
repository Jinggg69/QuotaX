package com.quotax.identity;

/** Authenticated identity derived from the Key, never from client-supplied app identifiers. */
public record CallingApplication(String id) {}
