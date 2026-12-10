package com.db.macs3.ecomms.spectre.util;

/**
 * How a Java-regex check must evaluate the {@code \b} the Lexicon Compile Service emits.
 *
 * <p>The Compile Service puts {@code \b} on ASCII word edges. Java's {@code \b} (with or without
 * {@code UNICODE_CHARACTER_CLASS}) gets mixed-script text wrong: with it, {@code 用}/{@code が}/{@code 을} are
 * letters, so {@code \bWhatsApp\b} misses "用WhatsApp聊"; without it, {@code ü} is a separator, so {@code \bber\b}
 * hits "über". The rule used platform-wide instead: a word is a run of Latin-family letters (Latin, Greek,
 * Cyrillic, Armenian, Georgian, plus combining accents), digits and {@code _}; any other character — including
 * CJK, Kana, Hangul, Thai, Arabic, Hebrew, Indic and emoji — ends it. This mirrors
 * {@code PatternCodeGenerator.NON_WORD}, the explicit boundary used on non-ASCII Latin-family edges.
 *
 * <p>Identical copies: Lexicon Scan Engine ({@code com.db.macs3.ecomms.spectre.util.WordBoundaries}) and the
 * Lexicon Compile Service's reference matcher (test tree, {@code com.db.macs3.ecomms.spectre.WordBoundaries}) —
 * keep the three in step.
 */
public final class WordBoundaries {

    /** One character that belongs to a word under the platform rule. */
    public static final String WORD_CHAR = "[\\p{IsLatin}\\p{IsGreek}\\p{IsCyrillic}\\p{IsArmenian}\\p{IsGeorgian}"
            + "\\p{InCombiningDiacriticalMarks}\\p{Nd}_&&[^\\x{FF00}-\\x{FFEF}]]";

    /** {@code \b} under the platform rule: a word character on exactly one side. */
    public static final String BOUNDARY =
            "(?:(?<=" + WORD_CHAR + ")(?!" + WORD_CHAR + ")|(?<!" + WORD_CHAR + ")(?=" + WORD_CHAR + "))";

    private WordBoundaries() {
    }

    /**
     * Replaces every {@code \b} word-boundary assertion with {@link #BOUNDARY}. Leaves {@code \b} inside a
     * character class (backspace), an escaped backslash followed by {@code b}, and {@code \Q...\E} literals alone.
     */
    public static String forJava(String pattern) {
        if (pattern == null || !pattern.contains("\\b")) {
            return pattern;
        }
        StringBuilder out = new StringBuilder(pattern.length() + 128);
        boolean inClass = false;
        int n = pattern.length();
        for (int i = 0; i < n; i++) {
            char c = pattern.charAt(i);
            if (c == '\\' && i + 1 < n) {
                char next = pattern.charAt(i + 1);
                if (next == 'Q') {
                    int end = pattern.indexOf("\\E", i + 2);
                    int stop = end < 0 ? n : end + 2;
                    out.append(pattern, i, stop);
                    i = stop - 1;
                    continue;
                }
                if (next == 'b' && !inClass) {
                    out.append(BOUNDARY);
                } else {
                    out.append(c).append(next);
                }
                i++;
                continue;
            }
            if (inClass) {
                if (c == ']') {
                    inClass = false;
                }
            } else if (c == '[') {
                inClass = true;
                out.append(c);
                // a ']' right after '[' or '[^' is a literal member, not the end of the class
                if (i + 1 < n && pattern.charAt(i + 1) == '^') {
                    out.append('^');
                    i++;
                }
                if (i + 1 < n && pattern.charAt(i + 1) == ']') {
                    out.append(']');
                    i++;
                }
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }
}
