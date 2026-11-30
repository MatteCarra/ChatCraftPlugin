package app.chatcraft.plugin;

/** Cleaning of the text of a server notification before it is encrypted. */
final class NotifyText {

    static final int MAX_LENGTH = 200;

    private NotifyText() {
    }

    /** Trimmed, control characters turned into spaces, cut to 200 code points, trimmed; "" when nothing is left. */
    static String clean(String text) {
        return clean(text, MAX_LENGTH);
    }

    static String clean(String text, int maxCodePoints) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        StringBuilder sb = new StringBuilder(trimmed.length());
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            sb.append(Character.isISOControl(c) ? ' ' : c); // exactly the Cc category
        }
        String s = sb.toString().trim();
        if (s.codePointCount(0, s.length()) > maxCodePoints) {
            s = s.substring(0, s.offsetByCodePoints(0, maxCodePoints)).trim();
        }
        return s;
    }
}
