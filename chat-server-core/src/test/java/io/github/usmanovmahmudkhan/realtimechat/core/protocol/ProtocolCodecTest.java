package io.github.usmanovmahmudkhan.realtimechat.core.protocol;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProtocolCodecTest {
    private final ProtocolCodec codec = new ProtocolCodec();

    @Test
    void decodesChatEvent() {
        UUID key = UUID.randomUUID();
        ClientEvent event = codec.decodeClient("""
                {"protocolVersion":2,"type":"CHAT","correlationId":"request-1",
                 "idempotencyKey":"%s","content":"hello"}
                """.formatted(key));
        assertEquals(ClientEventType.CHAT, event.type());
        assertEquals(key, event.idempotencyKey());
    }

    @Test
    void rejectsUnknownFields() {
        assertThrows(ProtocolException.class,
                () -> codec.decodeClient("{\"protocolVersion\":2,\"type\":\"PING\",\"unknown\":true}"));
    }

    @Test
    void decodesTypingEvent() {
        ClientEvent event = codec.decodeClient(
                "{\"protocolVersion\":2,\"type\":\"TYPING\",\"correlationId\":\"typing-1\"}");
        assertEquals(ClientEventType.TYPING, event.type());
        assertEquals("typing-1", event.correlationId());
    }

    @Test
    void decodesReactEventWithTargetMessageId() {
        UUID target = UUID.randomUUID();
        ClientEvent event = codec.decodeClient("""
                {"protocolVersion":2,"type":"REACT","correlationId":"react-1",
                 "targetMessageId":"%s","content":"👍"}
                """.formatted(target));
        assertEquals(ClientEventType.REACT, event.type());
        assertEquals(target, event.targetMessageId());
        assertEquals("👍", event.content());
    }

    @Test
    void decodesAckEventWithAfterMessageId() {
        UUID after = UUID.randomUUID();
        ClientEvent event = codec.decodeClient("""
                {"protocolVersion":2,"type":"ACK","correlationId":"ack-1",
                 "afterMessageId":"%s"}
                """.formatted(after));
        assertEquals(ClientEventType.ACK, event.type());
        assertEquals(after, event.afterMessageId());
    }

    @Test
    void roundTripsServerEventWithActorAndTargetFields() {
        UUID tenantId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        ServerEvent event = ServerEvent.reaction(tenantId, roomId, actorId, "Test User",
                target, "🔥", "react-1");

        ServerEvent decoded = codec.decodeServer(codec.encodeServer(event));

        assertEquals(ServerEventType.REACTION, decoded.type());
        assertEquals(actorId, decoded.actorId());
        assertEquals("Test User", decoded.actorDisplayName());
        assertEquals(target, decoded.targetMessageId());
        assertEquals("🔥", decoded.detail());
        assertEquals(tenantId, decoded.tenantId());
        assertEquals(roomId, decoded.roomId());
    }
}
