package com.krikbuzz.live.chat;

import com.krikbuzz.live.chat.dto.ModerationResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class RuleBasedChatModeratorTest {

    private final RuleBasedChatModerator moderator = new RuleBasedChatModerator();

    @ParameterizedTest
    @ValueSource(strings = {
            "What a 6!! Kohli is unbelievable!",
            "4 runs through the covers, classic shot!",
            "Bumrah is killing it on this pitch today.",
            "Killer yorker, Starc destroyed the stumps!",
            "Pass me the popcorn, this chase is tense.",
            "Hell of a catch at slip! Assist from the wind?",
            "Go India! Let's win this over!",
            "That bounce was nasty, batters need to watch out.",
            "A bit unlucky there, smashed straight to mid-off."
    })
    void allowsCleanCricketBanter(String message) {
        ModerationResult result = moderator.moderate(message);
        assertThat(result.flagged()).as("Should allow clean banter: %s", message).isFalse();
        assertThat(result.reason()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "That umpire is a fucking idiot",
            "Total bullshit decision!",
            "What a sh1t delivery",
            "f*ck this match",
            "You are such a b!tch",
            "Stop acting like an a$$hole",
            "You're a complete retard",
            "Go kill yourself right now",
            "aaaaaaaaaa this chat is broken",
            "spam spam spam spam spam",
            "Get free bitcoin here!",
            "Check https://scam1.example and https://scam2.example right now"
    })
    void blocksProfanitySlursHarassmentAndSpam(String message) {
        ModerationResult result = moderator.moderate(message);
        assertThat(result.flagged()).as("Should flag message: %s", message).isTrue();
        assertThat(result.reason()).isNotBlank();
    }

    @Test
    void stripsZeroWidthCharactersBeforeMatching() {
        ModerationResult result = moderator.moderate("f\u200Bu\u200Bc\u200Bk this");
        assertThat(result.flagged()).isTrue();
        assertThat(result.reason()).isNotBlank();
    }
}
