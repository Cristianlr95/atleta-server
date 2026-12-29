package com.atleta.demo.dto.response;

import com.atleta.demo.enums.RoleType;
import com.fasterxml.jackson.annotation.JsonValue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Optional enrichment only: the existing active roster remains the membership source. */
public record TeamRosterEnrichmentResponse(Long teamId, List<Member> members) {
    public enum RatingStatus {
        RATED, UNRATED, UNAVAILABLE;

        @JsonValue
        public String wireValue() { return name().toLowerCase(Locale.ROOT); }
    }

    public record Rating(BigDecimal hybridOVR, int totalMatchesPlayed, Map<RoleType, BigDecimal> roleBreakdown) {}

    public record Member(UUID playerUuid, String pictureUrl, Rating rating,
                         RatingStatus ratingStatus, boolean ratingUnavailable) {}
}
