package app.chatcraft.plugin;

/** Comparison of dotted plugin versions such as {@code 1.2.0}. */
final class Versions {

    private Versions() {
    }

    /**
     * True when {@code latest} is a higher version than {@code current}. Components compare as numbers, a missing
     * one counts as 0 and a suffix after {@code -} is ignored. A value that is not a dotted number is never newer.
     */
    static boolean isNewer(String latest, String current) {
        int[] a = parse(latest);
        int[] b = parse(current);
        if (a == null || b == null) {
            return false;
        }
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? a[i] : 0;
            int y = i < b.length ? b[i] : 0;
            if (x != y) {
                return x > y;
            }
        }
        return false;
    }

    private static int[] parse(String version) {
        if (version == null) {
            return null;
        }
        String v = version.trim();
        int dash = v.indexOf('-');
        if (dash >= 0) {
            v = v.substring(0, dash);
        }
        if (v.isEmpty()) {
            return null;
        }
        String[] parts = v.split("\\.", -1);
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].matches("[0-9]{1,6}")) {
                return null;
            }
            out[i] = Integer.parseInt(parts[i]);
        }
        return out;
    }
}
