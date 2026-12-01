package com.quotax.server.recovery;

/** Entry point for a recovery scheduler once reservation and receipt persistence are implemented. */
public interface RecoveryService {
    // 扫描到期的待核验请求，根据回执推进恢复。
    void recoverDueRequests();
}
