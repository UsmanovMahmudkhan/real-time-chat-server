package io.github.usmanovmahmudkhan.realtimechat.core.protocol;

public enum ServerEventType {
    CONNECTED,
    CHAT,
    SYSTEM,
    ERROR,
    RATE_LIMITED,
    AUTHORIZATION_REVOKED,
    RESUME_COMPLETE,
    PONG,
    TYPING,
    REACTION,
    READ,
    EDITED,
    DELETED,
    JOINED,
    LEFT,
    TYPING_STOPPED,
    PINNED,
    UNPINNED,
    STATUS_CHANGED,
    DELIVERED,
    REACTION_REMOVED,
    HAND_RAISED,
    HAND_LOWERED,
    MUTED,
    UNMUTED
}
