package com.quotax.pojo.dto;

/** Authenticated identity derived from the Key, never from client-supplied app identifiers. */
public record CallingApplicationDTO(String id) {}
