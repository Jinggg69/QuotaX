package com.quotax.pojo.dto;

public record SnapshotDTO(
        String version, SnapshotDTO.Mode mode, long fixedPoints, long pointsPerInputToken, long pointsPerOutputToken
) {
    public enum Mode { PER_CALL, TOKEN }
}
