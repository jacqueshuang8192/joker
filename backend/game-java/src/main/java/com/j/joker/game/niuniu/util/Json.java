package com.j.joker.game.niuniu.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 解析/输出，避免引入第三方依赖。
 * 只支持对象、数组、字符串、数字、布尔、null，足够解析服务端下发的 gameConfig / 协议 JSON。
 */
public final class Json {

    private Json() {
    }

    public static Object parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("JSON 输入不能为空");
        }
        Parser p = new Parser(text);
        Object v = p.value();
        p.skipWs();
        if (p.i < text.length()) {
            throw new IllegalArgumentException("JSON 根元素后存在多余内容 @" + p.i);
        }
        return v;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        Object v = parse(text);
        if (!(v instanceof Map)) {
            throw new IllegalArgumentException("不是 JSON 对象: " + text);
        }
        return (Map<String, Object>) v;
    }

    public static String write(Object value) {
        StringBuilder sb = new StringBuilder();
        writeValue(sb, value);
        return sb.toString();
    }

    private static void writeValue(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String s) {
            sb.append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"' -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\b' -> sb.append("\\b");
                    case '\f' -> sb.append("\\f");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> {
                        if (c < 0x20) {
                            sb.append(String.format("\\u%04x", (int) c));
                        } else {
                            sb.append(c);
                        }
                    }
                }
            }
            sb.append('"');
        } else if (v instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                writeValue(sb, String.valueOf(e.getKey()));
                sb.append(':');
                writeValue(sb, e.getValue());
            }
            sb.append('}');
        } else if (v instanceof Iterable<?> it) {
            sb.append('[');
            boolean first = true;
            for (Object o : it) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                writeValue(sb, o);
            }
            sb.append(']');
        } else if (v.getClass().isArray()) {
            sb.append('[');
            int len = java.lang.reflect.Array.getLength(v);
            for (int i = 0; i < len; i++) {
                if (i > 0) sb.append(',');
                writeValue(sb, java.lang.reflect.Array.get(v, i));
            }
            sb.append(']');
        } else if (v instanceof Double d) {
            if (!Double.isFinite(d)) throw new IllegalArgumentException("JSON 不支持非有限浮点数: " + d);
            sb.append(d);
        } else if (v instanceof Float f) {
            if (!Float.isFinite(f)) throw new IllegalArgumentException("JSON 不支持非有限浮点数: " + f);
            sb.append(f);
        } else {
            sb.append(v);
        }
    }

    private static final class Parser {
        private static final int MAX_DEPTH = 64;
        private final String s;
        private int i;
        private int depth;

        Parser(String s) {
            this.s = s;
        }

        void skipWs() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
        }

        Object value() {
            skipWs();
            if (i >= s.length()) {
                throw new IllegalArgumentException("JSON 意外结束");
            }
            char c = s.charAt(i);
            return switch (c) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> number();
            };
        }

        private Object literal(String word, Object v) {
            if (!s.startsWith(word, i)) {
                throw new IllegalArgumentException("非法字面量 @" + i);
            }
            i += word.length();
            return v;
        }

        private Map<String, Object> object() {
            if (++depth > MAX_DEPTH) {
                throw new IllegalArgumentException("JSON 嵌套层级超限");
            }
            try {
                i++; // {
                Map<String, Object> map = new LinkedHashMap<>();
                skipWs();
                if (i < s.length() && s.charAt(i) == '}') {
                    i++;
                    return map;
                }
                while (true) {
                    skipWs();
                    String key = string();
                    skipWs();
                    expect(':');
                    Object v = value();
                    map.put(key, v);
                    skipWs();
                    if (i >= s.length()) {
                        throw new IllegalArgumentException("JSON 对象未闭合 @" + i);
                    }
                    char c = s.charAt(i++);
                    if (c == '}') {
                        return map;
                    }
                    if (c != ',') {
                        throw new IllegalArgumentException("对象分隔符错误 @" + i);
                    }
                }
            } finally {
                depth--;
            }
        }

        private List<Object> array() {
            if (++depth > MAX_DEPTH) {
                throw new IllegalArgumentException("JSON 嵌套层级超限");
            }
            try {
                i++; // [
                List<Object> list = new ArrayList<>();
                skipWs();
                if (i < s.length() && s.charAt(i) == ']') {
                    i++;
                    return list;
                }
                while (true) {
                    list.add(value());
                    skipWs();
                    if (i >= s.length()) {
                        throw new IllegalArgumentException("JSON 数组未闭合 @" + i);
                    }
                    char c = s.charAt(i++);
                    if (c == ']') {
                        return list;
                    }
                    if (c != ',') {
                        throw new IllegalArgumentException("数组分隔符错误 @" + i);
                    }
                }
            } finally {
                depth--;
            }
        }

        private String string() {
            skipWs();
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    if (i >= s.length()) {
                        throw new IllegalArgumentException("字符串转义未闭合 @" + i);
                    }
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (i + 4 > s.length()) {
                                throw new IllegalArgumentException("Unicode 转义不完整 @" + i);
                            }
                            int codePoint = 0;
                            for (int k = 0; k < 4; k++) {
                                int digit = Character.digit(s.charAt(i + k), 16);
                                if (digit < 0) {
                                    throw new IllegalArgumentException("非法 Unicode 十六进制转义 @" + (i + k));
                                }
                                codePoint = (codePoint << 4) | digit;
                            }
                            sb.append((char) codePoint);
                            i += 4;
                        }
                        default -> throw new IllegalArgumentException("非法转义 \\" + e);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("字符串未闭合");
        }

        private Object number() {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) {
                i++;
            }
            String num = s.substring(start, i);
            if (num.isEmpty()) {
                throw new IllegalArgumentException("非法 JSON 字符 @" + start + ": " + s.charAt(start));
            }
            if (num.contains(".") || num.contains("e") || num.contains("E")) {
                return Double.parseDouble(num);
            }
            long l = Long.parseLong(num);
            return l;
        }

        private void expect(char c) {
            if (i >= s.length() || s.charAt(i) != c) {
                throw new IllegalArgumentException("期望 '" + c + "' @" + i);
            }
            i++;
        }
    }
}
