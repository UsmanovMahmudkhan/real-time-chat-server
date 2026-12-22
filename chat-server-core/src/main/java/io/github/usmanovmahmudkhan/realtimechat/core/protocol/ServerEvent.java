package io.github.usmanovmahmudkhan.realtimechat.core.protocol;

import io.github.usmanovmahmudkhan.realtimechat.core.domain.DurableMessage;
import io.github.usmanovmahmudkhan.realtimechat.core.util.UuidV7;

import java.time.Instant;
import java.util.UUID;

public record ServerEvent(
        int protocolVersion,
        UUID eventId,
        ServerEventType type,
        UUID tenantId,
        UUID roomId,
        Instant timestamp,
        String correlationId,
        ErrorCode errorCode,
        Long retryAfterMillis,
        DurableMessage message,
        String detail,
        UUID actorId,
        String actorDisplayName,
        UUID targetMessageId
) {
    public static ServerEvent chat(DurableMessage message, String correlationId) {
        return new ServerEvent(2, message.messageId(), ServerEventType.CHAT, message.tenantId(),
                message.roomId(), message.createdAt(), correlationId, null, null, message, null,
                null, null, null);
    }

    public static ServerEvent error(UUID tenantId, UUID roomId, String correlationId,
                                    ErrorCode code, String detail) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.ERROR, tenantId, roomId,
                Instant.now(), correlationId, code, null, null, detail, null, null, null);
    }

    /** Ephemeral typing indicator. Never persisted; fanned out via coordination only. */
    public static ServerEvent typing(UUID tenantId, UUID roomId, UUID actorId,
                                     String actorDisplayName, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.TYPING, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, null);
    }

    /** Ephemeral message reaction. `detail` carries the single emoji. Never persisted. */
    public static ServerEvent reaction(UUID tenantId, UUID roomId, UUID actorId,
                                       String actorDisplayName, UUID targetMessageId,
                                       String emoji, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.REACTION, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, emoji,
                actorId, actorDisplayName, targetMessageId);
    }

    /** Ephemeral read receipt. `targetMessageId` is the last message the actor read. */
    public static ServerEvent read(UUID tenantId, UUID roomId, UUID actorId,
                                   String actorDisplayName, UUID targetMessageId, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.READ, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, targetMessageId);
    }

    /**
     * Ephemeral message edit. `detail` carries the replacement content.
     * Never persisted and not ownership-checked: clients treat it as a
     * provisional display update, exactly like reactions.
     */
    public static ServerEvent edited(UUID tenantId, UUID roomId, UUID actorId,
                                     String actorDisplayName, UUID targetMessageId,
                                     String content, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.EDITED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, content,
                actorId, actorDisplayName, targetMessageId);
    }

    /**
     * Ephemeral message deletion. Never persisted and not ownership-checked:
     * clients hide the target message locally, exactly like reactions.
     */
    public static ServerEvent deleted(UUID tenantId, UUID roomId, UUID actorId,
                                      String actorDisplayName, UUID targetMessageId,
                                      String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.DELETED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, targetMessageId);
    }

    /** Ephemeral presence announcement: the actor joined the room. */
    public static ServerEvent joined(UUID tenantId, UUID roomId, UUID actorId,
                                     String actorDisplayName, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.JOINED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, null);
    }

    /** Ephemeral presence announcement: the actor left the room. */
    public static ServerEvent left(UUID tenantId, UUID roomId, UUID actorId,
                                   String actorDisplayName, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.LEFT, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, null);
    }

    /** Ephemeral stop-typing signal: the actor stopped composing. Never persisted. */
    public static ServerEvent typingStopped(UUID tenantId, UUID roomId, UUID actorId,
                                            String actorDisplayName, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.TYPING_STOPPED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, null);
    }

    /** Ephemeral pin: clients mark the target message as pinned. Never persisted. */
    public static ServerEvent pinned(UUID tenantId, UUID roomId, UUID actorId,
                                     String actorDisplayName, UUID targetMessageId,
                                     String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.PINNED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, targetMessageId);
    }

    /** Ephemeral unpin: clients clear the pinned mark on the target message. */
    public static ServerEvent unpinned(UUID tenantId, UUID roomId, UUID actorId,
                                       String actorDisplayName, UUID targetMessageId,
                                       String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.UNPINNED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, targetMessageId);
    }

    /**
     * Ephemeral presence status change. `detail` carries one allowlisted
     * status (see {@link PresenceStatusValidator}). Never persisted.
     */
    public static ServerEvent statusChanged(UUID tenantId, UUID roomId, UUID actorId,
                                            String actorDisplayName, String status,
                                            String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.STATUS_CHANGED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, status,
                actorId, actorDisplayName, null);
    }

    /**
     * Ephemeral delivery receipt. `targetMessageId` is the last message the
     * actor's client received; distinct from READ, which means it was seen.
     */
    public static ServerEvent delivered(UUID tenantId, UUID roomId, UUID actorId,
                                        String actorDisplayName, UUID targetMessageId,
                                        String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.DELIVERED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, targetMessageId);
    }

    /** Ephemeral reaction removal. `detail` carries the emoji being removed. Never persisted. */
    public static ServerEvent reactionRemoved(UUID tenantId, UUID roomId, UUID actorId,
                                              String actorDisplayName, UUID targetMessageId,
                                              String emoji, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.REACTION_REMOVED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, emoji,
                actorId, actorDisplayName, targetMessageId);
    }

    /** Ephemeral raise-hand signal for moderated rooms. Never persisted. */
    public static ServerEvent handRaised(UUID tenantId, UUID roomId, UUID actorId,
                                         String actorDisplayName, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.HAND_RAISED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, null);
    }

    /** Ephemeral lower-hand signal: the actor no longer wants the floor. Never persisted. */
    public static ServerEvent handLowered(UUID tenantId, UUID roomId, UUID actorId,
                                          String actorDisplayName, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.HAND_LOWERED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, null);
    }

    /** Ephemeral mute signal: the actor muted room notifications. Never persisted. */
    public static ServerEvent muted(UUID tenantId, UUID roomId, UUID actorId,
                                    String actorDisplayName, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.MUTED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, null);
    }

    /** Ephemeral unmute signal: the actor re-enabled room notifications. Never persisted. */
    public static ServerEvent unmuted(UUID tenantId, UUID roomId, UUID actorId,
                                      String actorDisplayName, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.UNMUTED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, null);
    }

    /** Ephemeral bookmark: clients mark the target message as saved. Never persisted. */
    public static ServerEvent bookmarked(UUID tenantId, UUID roomId, UUID actorId,
                                         String actorDisplayName, UUID targetMessageId,
                                         String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.BOOKMARKED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, targetMessageId);
    }

    /** Ephemeral unbookmark: clients clear the saved mark on the target message. */
    public static ServerEvent unbookmarked(UUID tenantId, UUID roomId, UUID actorId,
                                           String actorDisplayName, UUID targetMessageId,
                                           String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.UNBOOKMARKED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, targetMessageId);
    }

    /** Ephemeral nudge: the actor asks the room for attention. Never persisted. */
    public static ServerEvent nudged(UUID tenantId, UUID roomId, UUID actorId,
                                     String actorDisplayName, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.NUDGED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, null,
                actorId, actorDisplayName, null);
    }

    /**
     * Ephemeral poll vote. `targetMessageId` is the poll message and `detail`
     * carries one allowlisted option (see {@link PollOptionValidator}).
     * Never persisted: clients tally votes locally.
     */
    public static ServerEvent voted(UUID tenantId, UUID roomId, UUID actorId,
                                    String actorDisplayName, UUID targetMessageId,
                                    String option, String correlationId) {
        return new ServerEvent(2, UuidV7.next(), ServerEventType.VOTED, tenantId, roomId,
                Instant.now(), correlationId, null, null, null, option,
                actorId, actorDisplayName, targetMessageId);
    }
}
