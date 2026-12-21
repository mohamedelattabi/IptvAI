package be.streamtv.player;

import java.util.regex.Pattern;

/** Only numeric stable release tags, with optional v prefix. */
final class UpdateVersion {
    private static final Pattern VALID = Pattern.compile("[vV]?[0-9]{1,6}(\\.[0-9]{1,6}){1,3}");

    static String normalize(String value) {
        if (value == null || !VALID.matcher(value.trim()).matches()) return null;
        String s = value.trim();
        return s.startsWith("v") || s.startsWith("V") ? s.substring(1) : s;
    }

    static int compare(String a, String b) {
        String aa = normalize(a), bb = normalize(b);
        if (aa == null || bb == null) throw new IllegalArgumentException("Invalid version");
        String[] x = aa.split("\\."), y = bb.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int xv = i < x.length ? Integer.parseInt(x[i]) : 0;
            int yv = i < y.length ? Integer.parseInt(y[i]) : 0;
            int cmp = Integer.compare(xv, yv);
            if (cmp != 0) return cmp;
        }
        return 0;
    }
}
