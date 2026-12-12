package io.github.usmanovmahmudkhan.realtimechat.core.protocol;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessageContentValidatorTest {
    @Test
    void validContentWithinLimitPasses() {
        assertTrue(MessageContentValidator.isValid("Hello", 1000));
        assertTrue(MessageContentValidator.isValid("x".repeat(1000), 1000));
    }

    @Test
    void nullBlankOrOverlongContentFails() {
        assertFalse(MessageContentValidator.isValid(null, 1000));
        assertFalse(MessageContentValidator.isValid("", 1000));
        assertFalse(MessageContentValidator.isValid("   \n\t  ", 1000));
        assertFalse(MessageContentValidator.isValid("x".repeat(1001), 1000));
    }

    @Test
    void requireValidThrowsInvalidMessageForBadContent() {
        ProtocolException exception = assertThrows(ProtocolException.class,
                () -> MessageContentValidator.requireValid("   ", 1000));
        assertEquals(ErrorCode.INVALID_MESSAGE, exception.code());

        assertThrows(ProtocolException.class,
                () -> MessageContentValidator.requireValid("x".repeat(1001), 1000));
    }

    @Test
    void requireValidAcceptsGoodContent() {
        MessageContentValidator.requireValid("Hello", 1000);
    }
}
