package com.atleta.demo.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

// Requester identity is injected from the authenticated JWT, never the body.
@JsonIgnoreProperties("requesterUuid")
public class CreateFriendRequest {
    private UUID requesterUuid;
    @NotNull
    private UUID targetUuid;

    public UUID getRequesterUuid() {
        return requesterUuid;
    }

    public void setRequesterUuid(UUID requesterUuid) {
        this.requesterUuid = requesterUuid;
    }

    public UUID getTargetUuid() {
        return targetUuid;
    }

    public void setTargetUuid(UUID targetUuid) {
        this.targetUuid = targetUuid;
    }
}
