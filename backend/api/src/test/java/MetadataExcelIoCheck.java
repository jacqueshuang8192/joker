import com.j.joker.core.excel.FieldMeta;
import com.j.joker.core.excel.MetadataExcelIo;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/** 使用真实的二进制 XLS 和 OpenXML 压缩包验证历史导入导出格式。 */
public class MetadataExcelIoCheck {
    public static class Player {
        @FieldMeta(name="编号") private String code;
        @FieldMeta(name="积分") private Integer score;
        @FieldMeta(name="状态") private String state;
        public void setCode(String value) { code = value; }
        public void setScore(Integer value) { score = value; }
        public void setState(String value) { state = value; }
    }

    public static void main(String[] args) throws Exception {
        Player player = new Player();
        player.setCode("0007");
        player.setScore(18);
        String[][] content = MetadataExcelIo.parseLand(List.of(player),Player.class);
        require(Arrays.deepEquals(content, new String[][]{{"编号","积分","状态"},{"0007","18",""}}),"导出标题和空值");

        String name = "千玺-" + UUID.randomUUID().toString().substring(0,8);
        String returned = MetadataExcelIo.writeFile(name,new String[][]{content[0],content[1],{"=1+1",null,"中文"}});
        require(("c:\\data\\excel\\"+name+".xls").equals(returned),"旧导出路径");
        Path exported = Path.of(returned);
        try {
            require(FileMagic.valueOf(Files.readAllBytes(exported)) == FileMagic.OLE2,"BIFF8 文件头");
            try (var input=Files.newInputStream(exported); var book=new HSSFWorkbook(input)) {
                var sheet=book.getSheet(name);
                require(book.getNumberOfSheets()==1 && sheet.getLastRowNum()==2,"XLS 工作表和行数");
                require("0007".equals(sheet.getRow(1).getCell(0).getStringCellValue()),"文本前导零");
                require(sheet.getRow(1).getCell(1).getCellType()==CellType.STRING,"纯数字文本");
                require(sheet.getRow(2).getCell(0).getCellType()==CellType.STRING
                        && "=1+1".equals(sheet.getRow(2).getCell(0).getStringCellValue()),"公式字面值");
                require("".equals(sheet.getRow(2).getCell(1).getStringCellValue()),"空字符串");
            }
        } finally {
            Files.deleteIfExists(exported);
        }

        Path imported = Files.createTempFile("joker-excel-check-", ".xlsx");
        try {
            try (var book=new XSSFWorkbook(); var output=Files.newOutputStream(imported)) {
                book.createSheet("未使用");
                var sheet=book.createSheet("名单");
                var header=sheet.createRow(0);
                header.createCell(0).setCellValue("编号");
                header.createCell(2).setCellValue("积分");
                header.createCell(3).setCellValue("状态");
                var row=sheet.createRow(3);
                row.createCell(0).setCellValue("0007");
                row.createCell(1).setCellValue("忽略空表头");
                row.createCell(2).setCellValue(12.7);
                row.createCell(3).setCellValue(true);
                row.createCell(5).setCellValue("忽略额外列");
                sheet.createRow(4).createCell(3).setCellFormula("1+1");
                book.write(output);
            }
            require(MetadataExcelIo.numSheet(imported.toFile())==2,"XLSX 工作表数量");
            var selected=MetadataExcelIo.excelToClass(imported.toFile(),Player.class,1,2,2);
            require(selected.size()==1,"指定工作表、起止行");
            Player row=selected.getFirst();
            require("0007".equals(row.code) && row.score==13 && "true".equals(row.state),"XLSX 值与稀疏列");
            var more=MetadataExcelIo.excelToClass(imported.toFile(),Player.class,1,2,-1);
            require(more.size()==2 && more.getLast().state==null,"开放结束行和公式单元格");
        } finally {
            Files.deleteIfExists(imported);
        }
        System.out.println("Verified BIFF8 XLS export and XLSX sheet selection, sparse headers and value conversion.");
    }

    private static void require(boolean passed,String reason) {
        if (!passed) throw new AssertionError(reason);
    }
}
