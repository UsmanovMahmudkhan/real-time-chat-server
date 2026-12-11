package io.github.usmanovmahmudkhan.realtimechat.core.protocol;

import java.util.Set;

/**
 * Allowlist for message reactions. Only a single emoji from this exact set
 * is accepted; anything else (text, empty input, multiple emoji, an emoji
 * outside the set) is rejected so clients cannot smuggle arbitrary content
 * through the ephemeral reaction channel.
 */
public final class ReactionValidator {
    public static final Set<String> ALLOWED_EMOJI = Set.of(
            "\uD83D\uDC4D",          // 👍
            "\u2764\uFE0F",          // ❤️
            "\uD83D\uDE02",          // 😂
            "\uD83C\uDF89",          // 🎉
            "\uD83D\uDE2E",          // 😮
            "\uD83D\uDE22",          // 😢
            "\uD83D\uDD25",          // 🔥
            "\uD83D\uDC4F",          // 👏
            "\uD83D\uDE4F"           // 🙏
    );

    private ReactionValidator() {
    }

    public static boolean isValid(String emoji) {
        return emoji != null && ALLOWED_EMOJI.contains(emoji);
    }

    public static void requireValid(String emoji) {
        if (!isValid(emoji)) {
            throw new ProtocolException(ErrorCode.INVALID_MESSAGE, "Invalid reaction emoji");
        }
    }
}
