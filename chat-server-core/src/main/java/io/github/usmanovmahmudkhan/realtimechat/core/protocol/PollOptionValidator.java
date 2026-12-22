package io.github.usmanovmahmudkhan.realtimechat.core.protocol;

import java.util.Set;

/**
 * Allowlist for ephemeral poll votes. A vote names exactly one option,
 * {@code A} through {@code E} (polls offer at most five choices); anything
 * else (free text, lowercase, empty input) is rejected so clients cannot
 * smuggle arbitrary content through the vote channel, mirroring
 * {@link PresenceStatusValidator}.
 */
public final class PollOptionValidator {
    public static final Set<String> ALLOWED_OPTIONS = Set.of(
            "A",
            "B",
            "C",
            "D",
            "E"
    );

    private PollOptionValidator() {
    }

    public static boolean isValid(String option) {
        return option != null && ALLOWED_OPTIONS.contains(option);
    }

    public static void requireValid(String option) {
        if (!isValid(option)) {
            throw new ProtocolException(ErrorCode.INVALID_MESSAGE, "Invalid poll option");
        }
    }
}
