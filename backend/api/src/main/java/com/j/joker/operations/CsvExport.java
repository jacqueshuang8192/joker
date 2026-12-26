package com.j.joker.operations;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.regex.Pattern;

/**
 * 运营后台 CSV 流式导出工具：
 * 统一写入 UTF-8 BOM（兼容 Excel 直接双击打开中文），并对文本单元格做公式注入防护与 RFC-4180 转义。
 */
final class CsvExport {
    private static final Pattern SAFE_NUMBER = Pattern.compile("-[0-9]+(?:\\.[0-9]+)?");

    private CsvExport() {}

    static OutputStream begin(HttpServletResponse res, String filename) throws IOException {
        String safeName = (filename == null || filename.isBlank())
                ? "export.csv"
                : filename.replaceAll("[^A-Za-z0-9._-]", "_");
        res.setContentType("text/csv;charset=UTF-8");
        res.setHeader("Content-Disposition", "attachment; filename=\"" + safeName + "\"");
        res.setHeader("X-Content-Type-Options", "nosniff");
        OutputStream out = res.getOutputStream();
        out.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        return out;
    }

    static void writeRow(OutputStream out, Object... cells) throws IOException {
        StringBuilder line = new StringBuilder(128);
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) line.append(',');
            line.append(escapeCell(cells[i]));
        }
        line.append("\r\n");
        out.write(line.toString().getBytes(StandardCharsets.UTF_8));
    }

    static String formatValue(Object raw) {
        if (raw == null) return "";
        if (raw instanceof LocalDateTime ldt) return SupportText.DATE.format(ldt);
        if (raw instanceof java.sql.Timestamp ts) return SupportText.DATE.format(ts.toLocalDateTime());
        return raw.toString();
    }

    static String escapeCell(Object raw) {
        String text = formatValue(raw);
        if (text.isEmpty()) return "";
        char first = text.charAt(0);
        if ((first == '=' || first == '+' || first == '@' || first == '\t' || first == '\r' || first == '\n'
                || (first == '-' && !SAFE_NUMBER.matcher(text).matches()))) {
            text = "'" + text;
        }
        boolean needsQuotes = text.indexOf(',') >= 0 || text.indexOf('"') >= 0
                || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0;
        if (!needsQuotes) return text;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
