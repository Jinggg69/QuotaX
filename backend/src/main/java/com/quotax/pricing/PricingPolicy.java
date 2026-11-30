package com.quotax.pricing;

/** Resolve a price once before reservation and persist the snapshot with the request. */
public interface PricingPolicy {
    enum Mode { PER_CALL, TOKEN }
    record Snapshot(String version, Mode mode, long fixedPoints, long pointsPerInputToken, long pointsPerOutputToken) {}

    Snapshot current(String routeCode);

    long reserve(Snapshot price, long inputUpperBound, long outputLimit);
}
