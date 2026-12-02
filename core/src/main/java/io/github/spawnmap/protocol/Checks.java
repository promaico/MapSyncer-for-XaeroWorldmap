package io.github.spawnmap.protocol;

import java.util.regex.Pattern;

final class Checks {
    private static final Pattern DIM = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    private Checks() {
    }

    static void dimension(String s) {
        if (s == null || s.isEmpty() || s.length() > Limits.MAX_DIMENSION_CHARS || !DIM.matcher(s).matches()) {
            throw new ProtocolException("invalid dimension id");
        }
        int colon = s.indexOf(':');
        String ns = s.substring(0, colon);
        if (ns.equals(".") || ns.equals("..")) {
            throw new ProtocolException("invalid dimension namespace");
        }
        for (String seg : s.substring(colon + 1).split("/", -1)) {
            if (seg.isEmpty() || seg.equals(".") || seg.equals("..")) {
                throw new ProtocolException("invalid dimension path");
            }
        }
    }

    static void sha(String s) {
        if (s == null || s.length() != 64) {
            throw new ProtocolException("invalid sha256");
        }
        for (int i = 0; i < 64; i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                throw new ProtocolException("invalid sha256");
            }
        }
    }

    static void version(int v) {
        if (v < 0) {
            throw new ProtocolException("invalid protocol version");
        }
    }
}
