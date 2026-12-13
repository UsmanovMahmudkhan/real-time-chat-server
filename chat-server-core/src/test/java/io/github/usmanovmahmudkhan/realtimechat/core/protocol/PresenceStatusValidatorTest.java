package io.github.usmanovmahmudkhan.realtimechat.core.protocol;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PresenceStatusValidatorTest {

    @ParameterizedTest
    @ValueSource(strings = {"ONLINE", "AWAY", "BUSY", "DO_NOT_DISTURB"})
    void allowsExactlyTheFourListedStatuses(String status) {
        assertTrue(PresenceStatusValidator.isValid(status));
    }

    @ParameterizedTest
    @ValueSource(strings = {"online", "Away", "", " ", "IN_A_MEETING", "ONLINE ", " ONLINE", "OFFLINE"})
    void rejectsLowercasePaddedEmptyAndUnlistedStatuses(String status) {
        assertFalse(PresenceStatusValidator.isValid(status));
    }

    @Test
    void rejectsNullStatus() {
        assertFalse(PresenceStatusValidator.isValid(null));
    }

    @Test
    void requireValidThrowsInvalidMessageForBadStatus() {
        ProtocolException exception = assertThrows(ProtocolException.class,
                () -> PresenceStatusValidator.requireValid("free text status"));
        assertEquals(ErrorCode.INVALID_MESSAGE, exception.code());
    }
}
