package io.github.usmanovmahmudkhan.realtimechat.core.protocol;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReactionValidatorTest {

    @ParameterizedTest
    @ValueSource(strings = {"👍", "❤️", "😂", "🎉", "😮", "😢", "🔥", "👏", "🙏"})
    void allowsExactlyTheNineListedEmoji(String emoji) {
        assertTrue(ReactionValidator.isValid(emoji));
    }

    @ParameterizedTest
    @ValueSource(strings = {"hello", "👍👍", "👍❤️", "", " ", "thumbs up", "😀", "❤"})
    void rejectsTextEmptyMultipleAndUnlistedEmoji(String emoji) {
        assertFalse(ReactionValidator.isValid(emoji));
    }

    @Test
    void rejectsNullEmoji() {
        assertFalse(ReactionValidator.isValid(null));
    }

    @Test
    void requireValidThrowsInvalidMessageForBadEmoji() {
        ProtocolException exception = assertThrows(ProtocolException.class,
                () -> ReactionValidator.requireValid("nope"));
        assertTrue(exception.code() == ErrorCode.INVALID_MESSAGE);
    }
}
