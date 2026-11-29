package com.j.joker.core.util;

import com.j.joker.core.constants.YTConstants;
import java.security.SecureRandom;
import java.util.concurrent.ThreadLocalRandom;

/** 旧接口保留原有字符集、长度和首位规则，供短信、邀请码和支付调用方使用。 */
public class RadomUtil {
    private static final SecureRandom RANDOM = new SecureRandom();

    public static String getCharAndNumr(int length, String outType) {
        StringBuilder result = new StringBuilder(Math.max(length, 0));
        boolean mixed = outType == null || outType.isEmpty() || YTConstants.RADOM_OUT_ALL.equalsIgnoreCase(outType);
        for (int i = 0; i < length; i++) {
            boolean letter = mixed ? RANDOM.nextBoolean() : "char".equalsIgnoreCase(outType);
            if (letter) {
                char base = RANDOM.nextBoolean() ? 'A' : 'a';
                result.append((char) (base + RANDOM.nextInt(26)));
            } else {
                result.append(RANDOM.nextInt(10));
            }
        }
        return result.toString();
    }

    public static String getRadomNum(int length) {
        StringBuilder result = new StringBuilder(Math.max(length, 0));
        for (int i = 0; i < length; i++) {
            int digit = RANDOM.nextInt(10);
            result.append(i == 0 && digit == 0 ? 1 : digit);
        }
        return result.toString();
    }

    public static String getRadom(int length) {
        return Integer.toString(RANDOM.nextInt(length));
    }

    /** 千分位概率，用于业务抽样。 */
    public static boolean calProbability(Double probability) {
        return ThreadLocalRandom.current().nextInt(1000) < probability * 1000;
    }
}
