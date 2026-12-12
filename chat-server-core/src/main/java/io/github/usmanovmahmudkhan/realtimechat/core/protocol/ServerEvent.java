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
}
