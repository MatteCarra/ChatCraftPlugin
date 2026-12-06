package app.chatcraft.plugin;

import java.text.Normalizer;

/**
 * The rule a server's display name must follow before the plugin sends it: 2 to 32 characters (code points, after
 * Unicode NFC), made of letters, combining marks, digits, single spaces and {@code . - _ ' & ! : + ( ) | ,}, with at
 * least one letter, no emoji, no line breaks and no Minecraft colour codes. A name is rejected, never silently
 * cleaned, so the owner sees exactly what is wrong. The backend applies the same rule to every plugin from 1.2.0.
 */
final class ServerNameRule {

    static final int MIN_CODE_POINTS = 2;
    static final int MAX_CODE_POINTS = 32;
    private static final String ALLOWED_PUNCTUATION = ".-_'&!:+(),|";
    /** The characters after {@code &} or {@code §} that make a colour, format or hex code. */
    private static final String CODE_CHARS = "0123456789abcdefklmnorx#";

    static final class Result {
        /** The normalised name when valid, else null. */
        final String name;
        /** Why the name is not valid, else null. */
        final String reason;

        private Result(String name, String reason) {
            this.name = name;
            this.reason = reason;
        }

        boolean ok() {
            return name != null;
        }
    }

    private ServerNameRule() {
    }

    static Result check(String raw) {
        if (raw == null) {
            return bad("use 2 to 32 characters");
        }
        String name = Normalizer.normalize(raw, Normalizer.Form.NFC);
        if (name.indexOf('§') >= 0 || hasColourAmpersand(name)) {
            return bad("names cannot contain colour codes (§ or &6)");
        }
        if (name.indexOf('\n') >= 0 || name.indexOf('\r') >= 0 || name.contains("\\n")) {
            return bad("names cannot span several lines");
        }
        int count = name.codePointCount(0, name.length());
        for (int i = 0; i < name.length(); ) {
            int cp = name.codePointAt(i);
            i += Character.charCount(cp);
            if (cp > 0xFFFF) {
                return bad("emoji and other special symbols are not allowed");
            }
            if (Character.isISOControl(cp)) {
                return bad("control characters are not allowed");
            }
        }
        if (count < MIN_CODE_POINTS || count > MAX_CODE_POINTS) {
            return bad("use 2 to 32 characters");
        }
        if (name.startsWith(" ") || name.endsWith(" ") || name.contains("  ")) {
            return bad("leading, trailing or double spaces are not allowed");
        }
        boolean hasLetter = false;
        for (int i = 0; i < name.length(); ) {
            int cp = name.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetter(cp)) {
                hasLetter = true;
            } else if (cp != ' ' && !isMark(cp) && Character.getType(cp) != Character.DECIMAL_DIGIT_NUMBER
                    && ALLOWED_PUNCTUATION.indexOf(cp) < 0) {
                return bad("allowed punctuation is . - _ ' & ! : + ( ) | ,");
            }
        }
        if (!hasLetter) {
            return bad("include at least one letter");
        }
        return new Result(name, null);
    }

    private static boolean hasColourAmpersand(String name) {
        for (int i = 0; i + 1 < name.length(); i++) {
            if (name.charAt(i) == '&' && CODE_CHARS.indexOf(Character.toLowerCase(name.charAt(i + 1))) >= 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMark(int cp) {
        int type = Character.getType(cp);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    private static Result bad(String reason) {
        return new Result(null, reason);
    }
}
