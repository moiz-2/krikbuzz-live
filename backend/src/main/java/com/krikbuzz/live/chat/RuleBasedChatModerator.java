package com.krikbuzz.live.chat;

import com.krikbuzz.live.chat.dto.ModerationResult;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class RuleBasedChatModerator {

    private static final Pattern ZERO_WIDTH_PATTERN = Pattern.compile("[\\u200B-\\u200D\\uFEFF]");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");
    private static final Pattern EDGE_PUNCTUATION_PATTERN = Pattern.compile("^[^\\p{Alnum}@$]+|[^\\p{Alnum}@$]+$");
    private static final Pattern REPEATED_ALNUM_PATTERN = Pattern.compile("([a-z0-9])\\1{9,}");
    private static final Pattern URL_PATTERN = Pattern.compile("(?i)(?:https?://|www\\.)\\S+");
    private static final Pattern MASKED_PROFANITY_PATTERN = Pattern.compile("(?i)\\b(?:f[\\*\\._-]+c?k|sh[\\*\\._-]+t|b[\\*\\._-]+tch|a[\\*\\$]{2}hole)\\b");

    private static final Set<String> PROFANITY_TOKENS = Set.of(
            "fuck", "fucker", "fucking", "fucked", "fucks", "motherfucker", "mf",
            "shit", "bullshit", "shitty",
            "bitch", "bitches", "asshole", "bastard", "cunt", "dickhead",
            "wanker", "prick", "slut", "whore"
    );

    private static final Set<String> SLUR_TOKENS = Set.of(
            "nigger", "nigga", "faggot", "fag", "retard", "retarded",
            "chink", "spic", "kike", "paki", "raghead", "tranny"
    );

    private static final List<String> HARASSMENT_PHRASES = List.of(
            "kill yourself",
            "go die",
            "kys",
            "i will kill you",
            "i am going to kill you",
            "hope you die",
            "go back to your country"
    );

    private static final List<String> SPAM_PHRASES = List.of(
            "free bitcoin",
            "free crypto",
            "buy followers",
            "click here now",
            "guaranteed profit",
            "double your money",
            "dm me on whatsapp",
            "telegram @"
    );

    public ModerationResult moderate(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return ModerationResult.allowed();
        }

        String normalized = normalizeBase(rawText);
        if (MASKED_PROFANITY_PATTERN.matcher(normalized).find()) {
            return ModerationResult.flagged("Contains profanity");
        }

        String[] rawTokens = WHITESPACE_PATTERN.split(normalized);
        StringBuilder normalizedPhraseBuilder = new StringBuilder();
        String prevToken = null;
        int consecutiveRepeat = 0;

        for (String rawToken : rawTokens) {
            if (rawToken.isEmpty()) {
                continue;
            }
            String stripped = EDGE_PUNCTUATION_PATTERN.matcher(rawToken).replaceAll("");
            if (stripped.isEmpty()) {
                continue;
            }
            String leetNormalized = normalizeToken(stripped);

            if (SLUR_TOKENS.contains(leetNormalized)) {
                return ModerationResult.flagged("Contains hate speech or slur");
            }
            if (PROFANITY_TOKENS.contains(leetNormalized)) {
                return ModerationResult.flagged("Contains profanity");
            }

            if (leetNormalized.equals(prevToken)) {
                consecutiveRepeat++;
                if (consecutiveRepeat >= 5) {
                    return ModerationResult.flagged("Detected spam repetition");
                }
            } else {
                prevToken = leetNormalized;
                consecutiveRepeat = 1;
            }

            if (!normalizedPhraseBuilder.isEmpty()) {
                normalizedPhraseBuilder.append(' ');
            }
            normalizedPhraseBuilder.append(leetNormalized);
        }

        String normalizedPhrase = normalizedPhraseBuilder.toString();
        String paddedPhrase = " " + normalizedPhrase + " ";

        for (String phrase : HARASSMENT_PHRASES) {
            if (paddedPhrase.contains(" " + phrase + " ")) {
                return ModerationResult.flagged("Contains harassment or threat");
            }
        }

        if (REPEATED_ALNUM_PATTERN.matcher(normalized).find()) {
            return ModerationResult.flagged("Detected spam flood");
        }

        for (String spamPhrase : SPAM_PHRASES) {
            if (normalized.contains(spamPhrase)) {
                return ModerationResult.flagged("Detected promotional spam");
            }
        }

        if (countUrls(normalized) >= 2) {
            return ModerationResult.flagged("Detected excessive links");
        }

        return ModerationResult.allowed();
    }

    private static String normalizeBase(String input) {
        String nfkc = Normalizer.normalize(input, Normalizer.Form.NFKC);
        return ZERO_WIDTH_PATTERN.matcher(nfkc)
                .replaceAll("")
                .toLowerCase(Locale.ROOT)
                .trim();
    }

    private static String normalizeToken(String token) {
        StringBuilder sb = new StringBuilder(token.length());
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            switch (c) {
                case '@' -> sb.append('a');
                case '$' -> sb.append('s');
                case '0' -> sb.append('o');
                case '1', '!' -> sb.append('i');
                case '3' -> sb.append('e');
                case '4' -> sb.append('a');
                case '5' -> sb.append('s');
                case '7' -> sb.append('t');
                case '*', '.', '_', '-' -> {
                    // Strip inline obfuscation separators inside a single token.
                }
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int countUrls(String text) {
        Matcher matcher = URL_PATTERN.matcher(text);
        int count = 0;
        while (matcher.find()) {
            count++;
            if (count >= 2) {
                return count;
            }
        }
        return count;
    }
}
