package com.j.joker.core.excel;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 按 FieldMeta 标题导出旧版 XLS，按同一套标题映射读取 XLSX 模板。 */
public class MetadataExcelIo {
    private static final Logger LOG = LoggerFactory.getLogger(MetadataExcelIo.class);

    public static <T> String[][] parseLand(List<T> objects, Class<T> clazz) {
        Field[] fields = Arrays.stream(clazz.getDeclaredFields())
                .filter(f -> !Modifier.isStatic(f.getModifiers()) && !f.isSynthetic() && f.isAnnotationPresent(FieldMeta.class))
                .toArray(Field[]::new);
        String[][] content = new String[objects.size() + 1][fields.length];
        for (int column = 0; column < fields.length; column++) {
            Field field = fields[column];
            field.setAccessible(true);
            content[0][column] = field.getAnnotation(FieldMeta.class).name();
        }
        for (int row = 0; row < objects.size(); row++) {
            T object = objects.get(row);
            for (int column = 0; column < fields.length; column++) {
                try {
                    content[row + 1][column] = Objects.toString(fields[column].get(object), "");
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException("无法读取导出字段 " + fields[column].getName(), e);
                }
            }
        }
        return content;
    }

    public static String writeFile(String fileName, String[][] content) {
        String filePath = "c:\\data\\excel\\" + fileName + ".xls";
        Path temporary = null;
        try (var workbook = new HSSFWorkbook()) {
            // HSSF 保留旧版 BIFF8 格式。编号、前导零及以等号开头的文字都写为文本。
            var sheet = workbook.createSheet(WorkbookUtil.createSafeSheetName(fileName, '@'));
            var bounds = SpreadsheetVersion.EXCEL97;
            for (int index = 0; index < Math.min(content.length, bounds.getMaxRows()); index++) {
                String[] values = content[index];
                if (values == null) continue;
                Row row = sheet.createRow(index);
                for (int column = 0; column < Math.min(values.length, bounds.getMaxColumns()); column++) {
                    row.createCell(column).setCellValue(Objects.toString(values[column], ""));
                }
            }
            // 与目标文件同目录写临时文件，写完并关闭输出流后再替换，避免失败时覆盖已有报表。
            Path target = Path.of(filePath).toAbsolutePath();
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            temporary = Files.createTempFile(target.getParent(), ".joker-excel-", ".tmp");
            try (var output = Files.newOutputStream(temporary)) {
                workbook.write(output);
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return filePath;
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("无法写入 XLS 报表 {}", fileName, e);
            return null;
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException e) {
                    LOG.warn("无法清理导出临时文件 {}", temporary, e);
                }
            }
        }
    }

    public static int numSheet(File file) {
        try (var input = Files.newInputStream(file.toPath()); var workbook = new XSSFWorkbook(input)) {
            return workbook.getNumberOfSheets();
        } catch (IOException | RuntimeException e) {
            LOG.warn("无法读取 XLSX 的工作表数量", e);
            return 0;
        }
    }

    /** 工作表索引从 0 开始。行号按文件中实际存在的行从 1 开始，起止行均包含在内。 */
    public static <T> List<T> excelToClass(File file, Class<T> clazz, int numSheet, int readFrist, int readLast) {
        List<T> result = new ArrayList<>();
        try (var input = Files.newInputStream(file.toPath()); var workbook = new XSSFWorkbook(input)) {
            var sheet = workbook.getSheetAt(numSheet);
            var rows = sheet.iterator();
            if (!rows.hasNext()) return result;
            Row row = rows.next();
            Map<Integer,String> headers = new HashMap<>();
            DecimalFormat integers = new DecimalFormat("#");
            for (Cell cell : row) {
                headers.put(cell.getColumnIndex(), text(cell, integers));
            }
            var constructor = clazz.getDeclaredConstructor();
            for (int index = 0; index != readLast; index++) {
                if (index >= readFrist - 1) {
                    Map<String,String> values = new HashMap<>();
                    for (Cell cell : row) {
                        // 保留实际列号。空标题和模板右侧多余的列不能挤占其他字段的位置。
                        String title = headers.get(cell.getColumnIndex());
                        if (title != null) values.put(title, text(cell, integers));
                    }
                    T bean = constructor.newInstance();
                    MetadataBeanRefUtil.setFieldValue(bean, values);
                    result.add(bean);
                }
                if (!rows.hasNext()) break;
                row = rows.next();
            }
        } catch (IOException | ReflectiveOperationException e) {
            LOG.warn("无法导入 XLSX 报表", e);
        }
        return result;
    }

    private static String text(Cell cell, DecimalFormat integers) {
        // 沿用模板约定：数值按整数格式化，不执行公式，不用显示格式转换日期。
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> integers.format(cell.getNumericCellValue());
            case BOOLEAN -> Boolean.toString(cell.getBooleanCellValue());
            default -> "";
        };
    }

    public static String getUUID() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
