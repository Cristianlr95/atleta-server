package com.atleta.demo.dto.response;

import java.math.BigDecimal;
import java.util.List;

/** One ranking snapshot: preview rows and authenticated viewer position before the limit. */
public record LeaderboardSnapshotResponse(List<LeaderboardEntryResponse> entries, Position position) {
    public record Position(Integer rank, int totalEligible, BigDecimal score, String unrankedReason) {}
}
