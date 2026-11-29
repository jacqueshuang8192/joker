package com.j.joker.service.common;

import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;

public final class PhonePasswords {
    private static final String PREFIX = "{pbkdf2-v1}";
    private static final Pbkdf2PasswordEncoder HASH = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private PhonePasswords() {}

    public static String encode(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 255) throw new IllegalArgumentException("密码长度无效");
        return PREFIX + HASH.encode(raw);
    }

    public static boolean matches(String raw, String stored) {
        if (raw == null || raw.isBlank() || raw.length() > 255 || stored == null) return false;
        return stored.startsWith(PREFIX) ? HASH.matches(raw, stored.substring(PREFIX.length())) : stored.equalsIgnoreCase(raw);
    }
}
