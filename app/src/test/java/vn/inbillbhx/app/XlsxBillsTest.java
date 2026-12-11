package vn.inbillbhx.app;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class XlsxBillsTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void readsBhxExportAndKeepsExactAmounts() throws Exception {
        Path file = workbook("""
                <row r="1">
                  <c r="A1" t="s"><v>0</v></c>
                  %s%s%s%s%s%s%s%s%s
                </row>
                <row r="2">
                  %s%s%s%s%s%s%s%s%s%s
                </row>
                <row r="3">
                  %s%s%s%s
                </row>
                """.formatted(
                text("B1", "Mã phiếu xuất (mới)"), text("C1", "Ngày xuất"), text("D1", "Tên sản phẩm"),
                text("E1", "Số lượng"), text("F1", "Thuế suất"), text("G1", "Giá bán"),
                text("H1", "Giá bán niêm yết của sản phẩm được khuyến mãi (sau VAT)"),
                text("I1", "totalbf"), text("J1", "Tên siêu thị"),
                text("A2", "00000098"), text("B2", "OV-DEMO-01"), number("C2", "2.5"),
                text("D2", "Nước mắm nhĩ ớt"), number("E2", "1.125"), number("F2", "8"),
                number("G2", "33.76"), number("H2", "60.9"), number("I2", "38"),
                text("J2", "Cửa hàng mẫu"),
                text("D3", "Quà tặng"), number("E3", "1"), number("G3", "0"), number("H3", "12.9")));

        var bill = XlsxBills.read(file).get(0);
        assertEquals("OV-DEMO-01", bill.number());
        assertEquals("00000098", bill.legacyNumber());
        assertEquals("12:00", bill.time());
        assertEquals(LocalDate.of(1904, 1, 3), bill.date());
        assertEquals("Cửa hàng mẫu", bill.store());
        assertEquals("37,98 đ", Bill.money(bill.total()));
        assertEquals("43,4325 đ", Bill.money(bill.savings()));
        assertEquals(new BigDecimal("8"), bill.items().get(0).vat());
        assertTrue(bill.items().get(1).discounted());
    }

    @Test public void identifiesInvalidDataRow() throws Exception {
        Path file = workbook("<row r=\"1\">"
                + text("A1", "Số CT") + text("B1", "Ngày xuất") + text("C1", "Tên hàng")
                + text("D1", "SL") + text("E1", "Đơn giá") + "</row>"
                + "<row r=\"2\">" + text("A2", "TEST-01") + text("B2", "31/02/2026")
                + text("C2", "Hàng mẫu") + number("D2", "1") + number("E2", "10") + "</row>");
        IOException error = assertThrows(IOException.class, () -> XlsxBills.read(file));
        assertTrue(error.getMessage().contains("Sheet 1, dòng 2"));
    }

    private Path workbook(String rows) throws IOException {
        Path path = temp.newFile("synthetic.xlsx").toPath();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
            add(zip, "xl/workbook.xml", """
                    <workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                        <workbookPr date1904="1"/><sheets><sheet r:id="rId1"/></sheets>
                    </workbook>
                    """);
            add(zip, "xl/_rels/workbook.xml.rels", """
                    <Relationships>
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet"
                                    Target="worksheets/sheet1.xml"/>
                    </Relationships>
                    """);
            add(zip, "xl/sharedStrings.xml", "<sst><si><r><t>Mã phiếu </t></r><r><t>xuất</t></r></si></sst>");
            add(zip, "xl/worksheets/sheet1.xml", "<worksheet><sheetData>" + rows + "</sheetData></worksheet>");
        }
        return path;
    }

    private static String text(String cell, String value) {
        return "<c r=\"" + cell + "\" t=\"inlineStr\"><is><t>" + value + "</t></is></c>";
    }

    private static String number(String cell, String value) {
        return "<c r=\"" + cell + "\"><v>" + value + "</v></c>";
    }

    private static void add(ZipOutputStream zip, String path, String value) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(value.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
