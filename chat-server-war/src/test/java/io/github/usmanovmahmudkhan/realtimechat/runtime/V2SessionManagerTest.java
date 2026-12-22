package io.github.usmanovmahmudkhan.realtimechat.runtime;

import io.github.usmanovmahmudkhan.realtimechat.core.domain.AuthenticatedUser;
import io.github.usmanovmahmudkhan.realtimechat.core.domain.DurableMessage;
import io.github.usmanovmahmudkhan.realtimechat.core.domain.MessageStatus;
import io.github.usmanovmahmudkhan.realtimechat.core.domain.RoomAccess;
import io.github.usmanovmahmudkhan.realtimechat.core.domain.RoomVisibility;
import io.github.usmanovmahmudkhan.realtimechat.core.domain.TenantRole;
import io.github.usmanovmahmudkhan.realtimechat.core.port.AccessRepository;
import io.github.usmanovmahmudkhan.realtimechat.core.port.CoordinationService;
import io.github.usmanovmahmudkhan.realtimechat.core.port.MessageRepository;
import io.github.usmanovmahmudkhan.realtimechat.core.protocol.ErrorCode;
import io.github.usmanovmahmudkhan.realtimechat.core.protocol.ProtocolCodec;
import io.github.usmanovmahmudkhan.realtimechat.core.protocol.ServerEvent;
import io.github.usmanovmahmudkhan.realtimechat.core.protocol.ServerEventType;
import io.github.usmanovmahmudkhan.realtimechat.core.service.AuthorizationService;
import io.github.usmanovmahmudkhan.realtimechat.core.service.MessageCommandService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import jakarta.websocket.CloseReason;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.SendHandler;
import jakarta.websocket.SendResult;
import jakarta.websocket.Session;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V2SessionManagerTest {
    private static final ProtocolCodec CODEC = new ProtocolCodec();

    @Test
    void joinSubscribesRefreshesPresenceTracksSessionAndSendsConnected() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            assertEquals(1, fixture.coordination.subscribeCount);
            assertEquals(1, fixture.coordination.touchPresenceCount);
            assertEquals(1.0, fixture.activeSessions());
            ServerEvent connected = fixture.session.sentEvent(0);
            assertEquals(ServerEventType.CONNECTED, connected.type());
            assertEquals("open-1", connected.correlationId());
            assertEquals(fixture.tenantId, connected.tenantId());
            assertEquals(fixture.roomId, connected.roomId());
        }
    }

    @Test
    void pingRefreshesPresenceAndReturnsPong() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"PING\",\"correlationId\":\"ping-1\"}");

            // Presence is throttled to once per 15s: the ping right after join
            // must not trigger a second Redis touch.
            assertEquals(1, fixture.coordination.touchPresenceCount);
            ServerEvent pong = fixture.session.sentEvent(1);
            assertEquals(ServerEventType.PONG, pong.type());
            assertEquals("ping-1", pong.correlationId());
        }
    }

    @Test
    void resumeReplaysDurableMessagesAndCompletes() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            UUID afterMessageId = UUID.randomUUID();
            DurableMessage message = fixture.message("replayed");
            fixture.messages.afterMessages = List.of(message);
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"RESUME","correlationId":"resume-1",
                     "afterMessageId":"%s"}
                    """.formatted(afterMessageId));

            assertEquals(afterMessageId, fixture.messages.lastAfterMessageId);
            ServerEvent replayed = fixture.session.sentEvent(1);
            ServerEvent complete = fixture.session.sentEvent(2);
            assertEquals(ServerEventType.CHAT, replayed.type());
            assertEquals(message.messageId(), replayed.eventId());
            assertEquals("resume-1", replayed.correlationId());
            assertEquals(ServerEventType.RESUME_COMPLETE, complete.type());
            assertEquals("resume-1", complete.correlationId());
        }
    }

    @Test
    void protocolViolationsSendErrorsIncrementMetricAndCloseAfterThreshold() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(), "{\"protocolVersion\":2,\"type\":\"PING\"}");
            fixture.manager.handle(fixture.session.session(), "{\"protocolVersion\":2,\"type\":\"PING\"}");
            fixture.manager.handle(fixture.session.session(), "{\"protocolVersion\":2,\"type\":\"PING\"}");

            assertEquals(3.0, fixture.counter("realtimechat_events_rejected_total").count());
            assertEquals(1, fixture.coordination.unsubscribeCount);
            assertTrue(fixture.session.closed());
            assertEquals(CloseReason.CloseCodes.VIOLATED_POLICY, fixture.session.closeReason().getCloseCode());
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR)
                    .toList();
            assertEquals(3, errors.size());
            assertTrue(errors.stream().allMatch(event -> event.errorCode() == ErrorCode.INVALID_EVENT));
            assertEquals(0.0, fixture.activeSessions());
        }
    }

    @Test
    void slowOutboundConsumerIsClosedAndCountedWhenQueueLimitIsExceeded() {
        try (TestFixture fixture = new TestFixture(1, SendMode.HOLD)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.coordination.emit(ServerEvent.chat(fixture.message("queued"), "publish-1"));
            fixture.coordination.emit(ServerEvent.chat(fixture.message("overflow"), "publish-2"));

            assertEquals(1.0, fixture.counter("realtimechat_slow_consumers_total").count());
            assertEquals(1, fixture.coordination.unsubscribeCount);
            assertTrue(fixture.session.closed());
            assertEquals(CloseReason.CloseCodes.TRY_AGAIN_LATER, fixture.session.closeReason().getCloseCode());
            assertEquals(0.0, fixture.activeSessions());
        }
    }

    @Test
    void typingPublishesTypingAndSenderReceivesNoEcho() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"TYPING\",\"correlationId\":\"typing-1\"}");

            List<ServerEvent> typing = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.TYPING)
                    .toList();
            assertEquals(1, typing.size());
            ServerEvent published = typing.get(0);
            assertEquals(ServerEventType.TYPING, published.type());
            assertEquals(fixture.user.userId(), published.actorId());
            assertEquals("Test User", published.actorDisplayName());
            // The sender's own echo is suppressed: only CONNECTED was delivered.
            assertEquals(1, fixture.session.sentEvents().size());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.TYPING));
        }
    }

    @Test
    void typingRateLimitedIsSilentlyDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.coordination.deniedDimensions.add("typing-user");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"TYPING\",\"correlationId\":\"typing-1\"}");

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.TYPING));
            assertEquals(1, fixture.session.sentEvents().size());
            assertEquals(0.0, fixture.counter("realtimechat_events_rejected_total").count());
        }
    }

    @Test
    void reactionWithValidEmojiPublishesReaction() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            UUID target = UUID.randomUUID();

            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"REACT","correlationId":"react-1",
                     "targetMessageId":"%s","content":"👍"}
                    """.formatted(target));

            assertEquals(1, fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.REACTION)
                    .count());
            ServerEvent published = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.REACTION)
                    .findFirst().orElseThrow();
            assertEquals(ServerEventType.REACTION, published.type());
            assertEquals(target, published.targetMessageId());
            assertEquals("👍", published.detail());
            assertEquals(fixture.user.userId(), published.actorId());
            assertEquals("Test User", published.actorDisplayName());
            // Sender does not receive its own reaction echo.
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.REACTION));
        }
    }

    @Test
    void reactionWithInvalidEmojiSendsError() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"REACT","correlationId":"react-1",
                     "targetMessageId":"%s","content":"hello"}
                    """.formatted(UUID.randomUUID()));

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.REACTION));
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR)
                    .toList();
            assertEquals(1, errors.size());
            assertEquals(ErrorCode.INVALID_MESSAGE, errors.get(0).errorCode());
        }
    }

    @Test
    void reactionWithoutTargetSendsError() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"REACT\",\"correlationId\":\"react-1\",\"content\":\"👍\"}");

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.REACTION));
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR)
                    .toList();
            assertEquals(1, errors.size());
            assertEquals(ErrorCode.INVALID_MESSAGE, errors.get(0).errorCode());
        }
    }

    @Test
    void ackWithAfterMessageIdPublishesReadReceipt() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            UUID after = UUID.randomUUID();

            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"ACK","correlationId":"ack-1",
                     "afterMessageId":"%s"}
                    """.formatted(after));

            assertEquals(1, fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.READ)
                    .count());
            ServerEvent published = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.READ)
                    .findFirst().orElseThrow();
            assertEquals(ServerEventType.READ, published.type());
            assertEquals(after, published.targetMessageId());
            assertEquals(fixture.user.userId(), published.actorId());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.READ));
        }
    }

    @Test
    void ackWithoutAfterMessageIdPublishesNothing() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"ACK\",\"correlationId\":\"ack-1\"}");

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.READ));
            assertEquals(1, fixture.session.sentEvents().size());
        }
    }

    @Test
    void joinPublishesJoinedAndSenderReceivesNoEcho() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            assertEquals(1, fixture.coordination.published.size());
            ServerEvent published = fixture.coordination.published.get(0);
            assertEquals(ServerEventType.JOINED, published.type());
            assertEquals(fixture.user.userId(), published.actorId());
            assertEquals("Test User", published.actorDisplayName());
            // The joiner never receives its own JOINED back.
            assertEquals(1, fixture.session.sentEvents().size());
            assertEquals(ServerEventType.CONNECTED, fixture.session.sentEvent(0).type());
        }
    }

    @Test
    void leavePublishesLeft() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.leave(fixture.session.session());

            List<ServerEvent> left = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.LEFT)
                    .toList();
            assertEquals(1, left.size());
            assertEquals(fixture.user.userId(), left.get(0).actorId());
            assertEquals(1, fixture.coordination.unsubscribeCount);
        }
    }

    @Test
    void editWithValidContentPublishesEditedAndSenderReceivesNoEcho() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            UUID target = UUID.randomUUID();

            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"EDIT","correlationId":"edit-1",
                     "targetMessageId":"%s","content":"fixed typo"}
                    """.formatted(target));

            List<ServerEvent> edited = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.EDITED)
                    .toList();
            assertEquals(1, edited.size());
            assertEquals(target, edited.get(0).targetMessageId());
            assertEquals("fixed typo", edited.get(0).detail());
            assertEquals(fixture.user.userId(), edited.get(0).actorId());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.EDITED));
        }
    }

    @Test
    void editWithoutTargetSendsError() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"EDIT\",\"correlationId\":\"edit-1\",\"content\":\"x\"}");

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.EDITED));
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR)
                    .toList();
            assertEquals(1, errors.size());
            assertEquals(ErrorCode.INVALID_MESSAGE, errors.get(0).errorCode());
        }
    }

    @Test
    void editWithBlankOrOverlongContentSendsError() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            UUID target = UUID.randomUUID();

            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"EDIT","correlationId":"edit-1",
                     "targetMessageId":"%s","content":"   "}
                    """.formatted(target));
            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"EDIT","correlationId":"edit-2",
                     "targetMessageId":"%s","content":"%s"}
                    """.formatted(target, "x".repeat(1001)));

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.EDITED));
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR)
                    .toList();
            assertEquals(2, errors.size());
            assertTrue(errors.stream().allMatch(event -> event.errorCode() == ErrorCode.INVALID_MESSAGE));
        }
    }

    @Test
    void editRateLimitedIsSilentlyDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.coordination.deniedDimensions.add("edit-user");

            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"EDIT","correlationId":"edit-1",
                     "targetMessageId":"%s","content":"fixed typo"}
                    """.formatted(UUID.randomUUID()));

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.EDITED));
            assertEquals(0.0, fixture.counter("realtimechat_events_rejected_total").count());
        }
    }

    @Test
    void deletePublishesDeletedAndSenderReceivesNoEcho() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            UUID target = UUID.randomUUID();

            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"DELETE","correlationId":"delete-1",
                     "targetMessageId":"%s"}
                    """.formatted(target));

            List<ServerEvent> deleted = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.DELETED)
                    .toList();
            assertEquals(1, deleted.size());
            assertEquals(target, deleted.get(0).targetMessageId());
            assertEquals(fixture.user.userId(), deleted.get(0).actorId());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.DELETED));
        }
    }

    @Test
    void deleteWithoutTargetSendsError() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"DELETE\",\"correlationId\":\"delete-1\"}");

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.DELETED));
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR)
                    .toList();
            assertEquals(1, errors.size());
            assertEquals(ErrorCode.INVALID_MESSAGE, errors.get(0).errorCode());
        }
    }

    @Test
    void deleteRateLimitedIsSilentlyDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.coordination.deniedDimensions.add("delete-user");

            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"DELETE","correlationId":"delete-1",
                     "targetMessageId":"%s"}
                    """.formatted(UUID.randomUUID()));

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.DELETED));
            assertEquals(0.0, fixture.counter("realtimechat_events_rejected_total").count());
        }
    }


    @Test
    void stopTypingPublishesTypingStoppedAndSenderReceivesNoEcho() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"STOP_TYPING\",\"correlationId\":\"stop-1\"}");

            List<ServerEvent> stopped = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.TYPING_STOPPED)
                    .toList();
            assertEquals(1, stopped.size());
            assertEquals(fixture.user.userId(), stopped.get(0).actorId());
            assertEquals("Test User", stopped.get(0).actorDisplayName());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.TYPING_STOPPED));
            assertEquals(1.0, fixture.counter("realtimechat_ephemeral_published_total").count());
        }
    }

    @Test
    void stopTypingRateLimitedIsSilentlyDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.coordination.deniedDimensions.add("typing-user");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"STOP_TYPING\",\"correlationId\":\"stop-1\"}");

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.TYPING_STOPPED));
            assertEquals(0.0, fixture.counter("realtimechat_events_rejected_total").count());
        }
    }

    @Test
    void pinAndUnpinPublishPinnedAndUnpinned() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            UUID target = UUID.randomUUID();

            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"PIN","correlationId":"pin-1",
                     "targetMessageId":"%s"}
                    """.formatted(target));
            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"UNPIN","correlationId":"unpin-1",
                     "targetMessageId":"%s"}
                    """.formatted(target));

            List<ServerEvent> pinned = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.PINNED)
                    .toList();
            List<ServerEvent> unpinned = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.UNPINNED)
                    .toList();
            assertEquals(1, pinned.size());
            assertEquals(target, pinned.get(0).targetMessageId());
            assertEquals(fixture.user.userId(), pinned.get(0).actorId());
            assertEquals(1, unpinned.size());
            assertEquals(target, unpinned.get(0).targetMessageId());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.PINNED
                            || event.type() == ServerEventType.UNPINNED));
            assertEquals(2.0, fixture.counter("realtimechat_ephemeral_published_total").count());
        }
    }

    @Test
    void pinWithoutTargetSendsError() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"PIN\",\"correlationId\":\"pin-1\"}");

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.PINNED));
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR)
                    .toList();
            assertEquals(1, errors.size());
            assertEquals(ErrorCode.INVALID_MESSAGE, errors.get(0).errorCode());
        }
    }

    @Test
    void pinRateLimitedIsSilentlyDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.coordination.deniedDimensions.add("pin-user");

            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"PIN","correlationId":"pin-1",
                     "targetMessageId":"%s"}
                    """.formatted(UUID.randomUUID()));

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.PINNED));
            assertEquals(0.0, fixture.counter("realtimechat_events_rejected_total").count());
        }
    }

    @Test
    void statusWithValidValuePublishesStatusChanged() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"STATUS\",\"correlationId\":\"status-1\","
                            + "\"content\":\"AWAY\"}");

            List<ServerEvent> changed = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.STATUS_CHANGED)
                    .toList();
            assertEquals(1, changed.size());
            assertEquals("AWAY", changed.get(0).detail());
            assertEquals(fixture.user.userId(), changed.get(0).actorId());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.STATUS_CHANGED));
        }
    }

    @Test
    void statusWithInvalidValueSendsError() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"STATUS\",\"correlationId\":\"status-1\","
                            + "\"content\":\"in a meeting\"}");

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.STATUS_CHANGED));
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR)
                    .toList();
            assertEquals(1, errors.size());
            assertEquals(ErrorCode.INVALID_MESSAGE, errors.get(0).errorCode());
        }
    }

    @Test
    void deliveredWithAfterMessageIdPublishesDeliveryReceipt() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            UUID after = UUID.randomUUID();

            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"DELIVERED","correlationId":"delivered-1",
                     "afterMessageId":"%s"}
                    """.formatted(after));

            List<ServerEvent> delivered = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.DELIVERED)
                    .toList();
            assertEquals(1, delivered.size());
            assertEquals(after, delivered.get(0).targetMessageId());
            assertEquals(fixture.user.userId(), delivered.get(0).actorId());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.DELIVERED));
        }
    }

    @Test
    void deliveredWithoutAfterMessageIdSendsError() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"DELIVERED\",\"correlationId\":\"delivered-1\"}");

            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.DELIVERED));
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR)
                    .toList();
            assertEquals(1, errors.size());
            assertEquals(ErrorCode.INVALID_MESSAGE, errors.get(0).errorCode());
        }
    }

    @Test
    void blankCorrelationIdSendsError() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"PING\",\"correlationId\":\"  \"}");

            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR)
                    .toList();
            assertEquals(1, errors.size());
            assertEquals(ErrorCode.INVALID_EVENT, errors.get(0).errorCode());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.PONG));
        }
    }


    @Test
    void unreactWithValidEmojiPublishesReactionRemoved() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            UUID target = UUID.randomUUID();
            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"UNREACT","correlationId":"unreact-1",
                     "targetMessageId":"%s","content":"👍"}
                    """.formatted(target));
            List<ServerEvent> removed = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.REACTION_REMOVED).toList();
            assertEquals(1, removed.size());
            assertEquals(target, removed.get(0).targetMessageId());
            assertEquals("👍", removed.get(0).detail());
            assertEquals(fixture.user.userId(), removed.get(0).actorId());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.REACTION_REMOVED));
        }
    }

    @Test
    void unreactWithoutTargetOrInvalidEmojiSendsError() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"UNREACT\",\"correlationId\":\"u1\",\"content\":\"👍\"}");
            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"UNREACT","correlationId":"u2",
                     "targetMessageId":"%s","content":"hello"}
                    """.formatted(UUID.randomUUID()));
            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.REACTION_REMOVED));
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR).toList();
            assertEquals(2, errors.size());
            assertTrue(errors.stream().allMatch(event -> event.errorCode() == ErrorCode.INVALID_MESSAGE));
        }
    }

    @Test
    void unreactRateLimitedIsSilentlyDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.coordination.deniedDimensions.add("reaction-user");
            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"UNREACT","correlationId":"u1",
                     "targetMessageId":"%s","content":"👍"}
                    """.formatted(UUID.randomUUID()));
            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.REACTION_REMOVED));
            assertEquals(0.0, fixture.counter("realtimechat_events_rejected_total").count());
        }
    }

    @Test
    void raiseAndLowerHandPublishHandEvents() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"RAISE_HAND\",\"correlationId\":\"hand-1\"}");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"LOWER_HAND\",\"correlationId\":\"hand-2\"}");
            assertEquals(1, fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.HAND_RAISED).count());
            assertEquals(1, fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.HAND_LOWERED).count());
            assertTrue(fixture.session.sentEvents().stream().noneMatch(event ->
                    event.type() == ServerEventType.HAND_RAISED
                            || event.type() == ServerEventType.HAND_LOWERED));
            assertEquals(2.0, fixture.counter("realtimechat_ephemeral_published_total").count());
        }
    }

    @Test
    void raiseHandRateLimitedIsSilentlyDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.coordination.deniedDimensions.add("hand-user");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"RAISE_HAND\",\"correlationId\":\"hand-1\"}");
            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.HAND_RAISED));
            assertEquals(0.0, fixture.counter("realtimechat_events_rejected_total").count());
        }
    }

    @Test
    void muteAndUnmutePublishMuteEvents() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"MUTE\",\"correlationId\":\"mute-1\"}");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"UNMUTE\",\"correlationId\":\"mute-2\"}");
            List<ServerEvent> muted = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.MUTED).toList();
            assertEquals(1, muted.size());
            assertEquals(fixture.user.userId(), muted.get(0).actorId());
            assertEquals(1, fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.UNMUTED).count());
            assertTrue(fixture.session.sentEvents().stream().noneMatch(event ->
                    event.type() == ServerEventType.MUTED || event.type() == ServerEventType.UNMUTED));
        }
    }

    @Test
    void muteRateLimitedIsSilentlyDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.coordination.deniedDimensions.add("mute-user");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"MUTE\",\"correlationId\":\"mute-1\"}");
            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.MUTED));
            assertEquals(0.0, fixture.counter("realtimechat_events_rejected_total").count());
        }
    }

    @Test
    void ackReadReceiptRateLimitedIsSilentlyDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.coordination.deniedDimensions.add("read-user");
            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"ACK","correlationId":"ack-1",
                     "afterMessageId":"%s"}
                    """.formatted(UUID.randomUUID()));
            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.READ));
            assertEquals(0.0, fixture.counter("realtimechat_events_rejected_total").count());
        }
    }

    @Test
    void overlongCorrelationIdSendsError() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"PING\",\"correlationId\":\""
                            + "x".repeat(129) + "\"}");
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR).toList();
            assertEquals(1, errors.size());
            assertEquals(ErrorCode.INVALID_EVENT, errors.get(0).errorCode());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.PONG));
        }
    }

    @Test
    void bookmarkAndUnbookmarkPublishBookmarkEvents() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            UUID target = UUID.randomUUID();
            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"BOOKMARK","correlationId":"bm-1",
                     "targetMessageId":"%s"}
                    """.formatted(target));
            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"UNBOOKMARK","correlationId":"bm-2",
                     "targetMessageId":"%s"}
                    """.formatted(target));
            List<ServerEvent> bookmarked = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.BOOKMARKED).toList();
            assertEquals(1, bookmarked.size());
            assertEquals(target, bookmarked.get(0).targetMessageId());
            assertEquals(fixture.user.userId(), bookmarked.get(0).actorId());
            assertEquals(1, fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.UNBOOKMARKED).count());
            assertTrue(fixture.session.sentEvents().stream().noneMatch(event ->
                    event.type() == ServerEventType.BOOKMARKED
                            || event.type() == ServerEventType.UNBOOKMARKED));
        }
    }

    @Test
    void bookmarkWithoutTargetSendsErrorAndRateLimitedIsDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"BOOKMARK\",\"correlationId\":\"bm-1\"}");
            fixture.coordination.deniedDimensions.add("bookmark-user");
            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"BOOKMARK","correlationId":"bm-2",
                     "targetMessageId":"%s"}
                    """.formatted(UUID.randomUUID()));
            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.BOOKMARKED));
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR).toList();
            assertEquals(1, errors.size());
            assertEquals(ErrorCode.INVALID_MESSAGE, errors.get(0).errorCode());
        }
    }

    @Test
    void nudgePublishesNudgedAndRateLimitedIsDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"NUDGE\",\"correlationId\":\"nudge-1\"}");
            List<ServerEvent> nudged = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.NUDGED).toList();
            assertEquals(1, nudged.size());
            assertEquals(fixture.user.userId(), nudged.get(0).actorId());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.NUDGED));
            fixture.coordination.deniedDimensions.add("nudge-user");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"NUDGE\",\"correlationId\":\"nudge-2\"}");
            assertEquals(1, fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.NUDGED).count());
            assertEquals(0.0, fixture.counter("realtimechat_events_rejected_total").count());
        }
    }

    @Test
    void voteWithValidOptionPublishesVoted() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            UUID target = UUID.randomUUID();
            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"VOTE","correlationId":"vote-1",
                     "targetMessageId":"%s","content":"C"}
                    """.formatted(target));
            List<ServerEvent> voted = fixture.coordination.published.stream()
                    .filter(event -> event.type() == ServerEventType.VOTED).toList();
            assertEquals(1, voted.size());
            assertEquals(target, voted.get(0).targetMessageId());
            assertEquals("C", voted.get(0).detail());
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.VOTED));
        }
    }

    @Test
    void voteWithoutTargetOrInvalidOptionSendsErrorAndRateLimitedIsDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"VOTE\",\"correlationId\":\"v1\",\"content\":\"A\"}");
            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"VOTE","correlationId":"v2",
                     "targetMessageId":"%s","content":"yes"}
                    """.formatted(UUID.randomUUID()));
            fixture.coordination.deniedDimensions.add("vote-user");
            fixture.manager.handle(fixture.session.session(), """
                    {"protocolVersion":2,"type":"VOTE","correlationId":"v3",
                     "targetMessageId":"%s","content":"B"}
                    """.formatted(UUID.randomUUID()));
            assertTrue(fixture.coordination.published.stream()
                    .noneMatch(event -> event.type() == ServerEventType.VOTED));
            List<ServerEvent> errors = fixture.session.sentEvents().stream()
                    .filter(event -> event.type() == ServerEventType.ERROR).toList();
            assertEquals(2, errors.size());
            assertTrue(errors.stream().allMatch(event -> event.errorCode() == ErrorCode.INVALID_MESSAGE));
        }
    }

    @Test
    void pingRateLimitedIsSilentlyDropped() {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            fixture.coordination.deniedDimensions.add("ping-user");
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"PING\",\"correlationId\":\"ping-1\"}");
            assertTrue(fixture.session.sentEvents().stream()
                    .noneMatch(event -> event.type() == ServerEventType.PONG));
            assertEquals(0.0, fixture.counter("realtimechat_events_rejected_total").count());
        }
    }

    @Test
    void presenceTouchHappensAgainAfterThrottleWindow() throws InterruptedException {
        try (TestFixture fixture = new TestFixture(10, SendMode.COMPLETE, Duration.ofMillis(50))) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");
            assertEquals(1, fixture.coordination.touchPresenceCount);

            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"PING\",\"correlationId\":\"ping-1\"}");
            assertEquals(1, fixture.coordination.touchPresenceCount);

            Thread.sleep(60);
            fixture.manager.handle(fixture.session.session(),
                    "{\"protocolVersion\":2,\"type\":\"PING\",\"correlationId\":\"ping-2\"}");
            assertEquals(2, fixture.coordination.touchPresenceCount);
        }
    }

    @Test
    void sendFailureClosesSessionAndUnsubscribes() {
        try (TestFixture fixture = new TestFixture(10, SendMode.FAIL)) {
            fixture.manager.join(fixture.session.session(), fixture.user, fixture.tenantId, fixture.roomId,
                    "open-1");

            assertTrue(fixture.session.closed());
            assertEquals(CloseReason.CloseCodes.UNEXPECTED_CONDITION, fixture.session.closeReason().getCloseCode());
            assertEquals(1, fixture.coordination.unsubscribeCount);
            assertEquals(0.0, fixture.activeSessions());
        }
    }

    private static final class TestFixture implements AutoCloseable {
        private final UUID tenantId = UUID.randomUUID();
        private final UUID roomId = UUID.randomUUID();
        private final AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), tenantId, "subject",
                "Test User", Set.of(TenantRole.MEMBER));
        private final FakeMessages messages = new FakeMessages();
        private final FakeCoordination coordination = new FakeCoordination();
        private final PrometheusMeterRegistry metrics = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        private final TestSession session;
        private final V2SessionManager manager;

        private TestFixture(int maximumQueueSize, SendMode sendMode) {
            this(maximumQueueSize, sendMode, Duration.ofSeconds(15));
        }

        private TestFixture(int maximumQueueSize, SendMode sendMode, Duration presenceThrottle) {
            this.session = new TestSession(sendMode);
            AccessRepository access = (ignoredUser, ignoredTenant, ignoredRoom) ->
                    Optional.of(new RoomAccess(tenantId, roomId, RoomVisibility.PUBLIC, false, Set.of()));
            MessageCommandService commandService = new MessageCommandService(messages, access, coordination,
                    new AuthorizationService(), 1000, 100);
            this.manager = new V2SessionManager(commandService, coordination, metrics, maximumQueueSize,
                    1000, presenceThrottle);
        }

        private DurableMessage message(String content) {
            return new DurableMessage(UUID.randomUUID(), tenantId, roomId, user.userId(), user.displayName(),
                    content, MessageStatus.ACTIVE, Instant.now());
        }

        private double activeSessions() {
            Gauge gauge = metrics.find("realtimechat_active_sessions").gauge();
            assertNotNull(gauge);
            return gauge.value();
        }

        private Counter counter(String name) {
            Counter counter = metrics.find(name).counter();
            assertNotNull(counter);
            return counter;
        }

        @Override
        public void close() {
            manager.close();
            metrics.close();
        }
    }

    private enum SendMode {
        COMPLETE,
        HOLD,
        FAIL
    }

    private static final class TestSession {
        private final AtomicBoolean open = new AtomicBoolean(true);
        private final List<String> sent = new ArrayList<>();
        private final SendMode sendMode;
        private CloseReason closeReason;
        private final RemoteEndpoint.Async async;
        private final Session session;

        private TestSession(SendMode sendMode) {
            this.sendMode = sendMode;
            this.async = (RemoteEndpoint.Async) Proxy.newProxyInstance(
                    RemoteEndpoint.Async.class.getClassLoader(),
                    new Class<?>[]{RemoteEndpoint.Async.class},
                    (proxy, method, arguments) -> {
                        if (method.getName().equals("sendText")) {
                            sent.add((String) arguments[0]);
                            if (arguments.length == 2 && arguments[1] instanceof SendHandler handler) {
                                if (sendMode == SendMode.COMPLETE) {
                                    handler.onResult(new SendResult());
                                } else if (sendMode == SendMode.FAIL) {
                                    handler.onResult(new SendResult(new IOException("send failed")));
                                }
                            }
                        }
                        return defaultValue(method.getReturnType());
                    }
            );
            this.session = (Session) Proxy.newProxyInstance(
                    Session.class.getClassLoader(),
                    new Class<?>[]{Session.class},
                    (proxy, method, arguments) -> switch (method.getName()) {
                        case "isOpen" -> open.get();
                        case "getAsyncRemote" -> async;
                        case "getId" -> "test-session";
                        case "close" -> {
                            open.set(false);
                            if (arguments != null && arguments.length == 1
                                    && arguments[0] instanceof CloseReason reason) {
                                closeReason = reason;
                            }
                            yield null;
                        }
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == arguments[0];
                        case "toString" -> "TestSession";
                        default -> defaultValue(method.getReturnType());
                    }
            );
        }

        private Session session() {
            return session;
        }

        private boolean closed() {
            return !open.get();
        }

        private CloseReason closeReason() {
            return closeReason;
        }

        private ServerEvent sentEvent(int index) {
            return CODEC.decodeServer(sent.get(index));
        }

        private List<ServerEvent> sentEvents() {
            return sent.stream().map(CODEC::decodeServer).toList();
        }
    }

    private static final class FakeMessages implements MessageRepository {
        private List<DurableMessage> afterMessages = List.of();
        private UUID lastAfterMessageId;

        public DurableMessage persist(DurableMessage message, UUID idempotencyKey, String correlationId) {
            return message;
        }

        public Optional<DurableMessage> findByIdempotencyKey(UUID tenantId, UUID senderId, UUID idempotencyKey) {
            return Optional.empty();
        }

        public List<DurableMessage> findAfter(UUID tenantId, UUID roomId, UUID afterMessageId, int limit) {
            lastAfterMessageId = afterMessageId;
            return afterMessages;
        }

        public boolean isReady() {
            return true;
        }
    }

    private static final class FakeCoordination implements CoordinationService {
        private int subscribeCount;
        private int unsubscribeCount;
        private int touchPresenceCount;
        private final List<ServerEvent> published = new ArrayList<>();
        private final Set<String> deniedDimensions = new java.util.HashSet<>();
        private Consumer<ServerEvent> subscriber;

        public void publish(ServerEvent event) {
            published.add(event);
            emit(event);
        }

        public AutoCloseable subscribe(UUID tenantId, UUID roomId, Consumer<ServerEvent> consumer) {
            subscribeCount++;
            subscriber = consumer;
            return () -> unsubscribeCount++;
        }

        public boolean allow(String dimension, String key, int limit, Duration window) {
            return !deniedDimensions.contains(dimension);
        }

        public void touchPresence(UUID tenantId, UUID roomId, UUID userId, Duration lease) {
            touchPresenceCount++;
        }

        public boolean isReady() {
            return true;
        }

        public void close() {
        }

        private void emit(ServerEvent event) {
            if (subscriber != null) {
                subscriber.accept(event);
            }
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == char.class) {
            return '\0';
        }
        return 0;
    }
}
