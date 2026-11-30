package com.quotax.recovery;

/** Entry point for a recovery scheduler once reservation and receipt persistence are implemented. */
public interface RecoveryService {
    void recoverDueRequests();
}
