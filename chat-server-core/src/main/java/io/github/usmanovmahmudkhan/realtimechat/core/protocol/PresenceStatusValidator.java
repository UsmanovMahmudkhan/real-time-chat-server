package io.github.usmanovmahmudkhan.realtimechat.core.protocol;

import java.util.Set;

/**
 * Allowlist for ephemeral presence statuses. Only an exact, uppercase status
 * from this set is accepted; anything else (free text, lowercase, empty
 * input) is rejected so clients cannot smuggle arbitrary content through
 * the status channel, mirroring {@link ReactionValidator}.
 */
public final class PresenceStatusValidator {
    public static final Set<String> ALLOWED_STATUSES = Set.of(
            "ONLINE",
            "AWAY",
            "BUSY",
            "DO_NOT_DISTURB"
    );

    private PresenceStatusValidator() {
    }

    public static boolean isValid(String status) {
        return status != null && ALLOWED_STATUSES.contains(status);
    }

    public static void requireValid(String status) {
        if (!isValid(status)) {
            throw new ProtocolException(ErrorCode.INVALID_MESSAGE, "Invalid presence status");
        }
    }
}
