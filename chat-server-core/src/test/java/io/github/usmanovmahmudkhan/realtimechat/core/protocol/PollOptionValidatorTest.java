package io.github.usmanovmahmudkhan.realtimechat.core.protocol;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PollOptionValidatorTest {

    @Test
    void acceptsEachAllowlistedOption() {
        for (String option : PollOptionValidator.ALLOWED_OPTIONS) {
            assertTrue(PollOptionValidator.isValid(option), option);
            PollOptionValidator.requireValid(option);
        }
        assertEquals(5, PollOptionValidator.ALLOWED_OPTIONS.size());
    }

    @Test
    void rejectsAnythingElse() {
        assertFalse(PollOptionValidator.isValid(null));
        assertFalse(PollOptionValidator.isValid(""));
        assertFalse(PollOptionValidator.isValid("a"));
        assertFalse(PollOptionValidator.isValid("F"));
        assertFalse(PollOptionValidator.isValid("AB"));
        assertFalse(PollOptionValidator.isValid(" A"));
        ProtocolException exception = assertThrows(ProtocolException.class,
                () -> PollOptionValidator.requireValid("yes"));
        assertEquals(ErrorCode.INVALID_MESSAGE, exception.code());
    }
}
