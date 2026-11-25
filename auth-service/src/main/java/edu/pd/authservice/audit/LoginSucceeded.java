package edu.pd.authservice.audit;

import java.time.Instant;
import java.util.UUID;

public record LoginSucceeded(UUID eventId, UUID userId, Instant occurredAt) {
}
