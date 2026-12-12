package io.github.usmanovmahmudkhan.realtimechat.core.protocol;

/**
 * Shared content rule for chat messages and ephemeral edits: content must be
 * present, contain non-whitespace text, and fit within the configured
 * maximum message length. Both the durable send path and the ephemeral edit
 * path use this so the two channels cannot drift apart.
 */
public final class MessageContentValidator {
    private MessageContentValidator() {
    }

    public static boolean isValid(String content, int maximumLength) {
        return content != null && !content.isBlank() && content.length() <= maximumLength;
    }

    public static void requireValid(String content, int maximumLength) {
        if (!isValid(content, maximumLength)) {
            throw new ProtocolException(ErrorCode.INVALID_MESSAGE, "Invalid message content");
        }
    }
}
