package com.atleta.demo.repository;

import com.atleta.demo.entity.PasswordResetToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, UUID> {
    @Query("select token.athlete.atletaUuid from PasswordResetToken token where token.tokenHash = :tokenHash")
    Optional<UUID> findAthleteUuidByTokenHash(@Param("tokenHash") String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    @Modifying
    @Query("update PasswordResetToken token set token.usedAt = :now where token.athlete.atletaUuid = :athleteUuid and token.usedAt is null")
    int invalidateAllByAthleteUuid(@Param("athleteUuid") UUID athleteUuid, @Param("now") Instant now);
}
