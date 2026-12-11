package vn.inbillbhx.app;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.ext.DefaultHandler2;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.parsers.SAXParserFactory;

final class XlsxBills {
    static final long MAX_FILE_BYTES = 32L * 1024 * 1024;
    private static final int MAX_XML_BYTES = 64 * 1024 * 1024;
    private static final int MAX_ROWS = 100_000;
    static final int MAX_NUMBER_LENGTH = 96;
    private static final DateTimeFormatter VI_DATE = DateTimeFormatter
            .ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final Map<String, String> HEADERS = headers();

    private record Key(String number, LocalDate date) {}
    private record Issue(LocalDate date, String time) {}
    private record Draft(String legacyNumber, String time, String store, List<Bill.Item> items) {}
    private record Cell(String value, String type, int style) {
        boolean numeric() {
            return type.isEmpty() || type.equals("n");
        }
    }

    static List<Bill> read(Path path) throws IOException {
        try (ZipFile zip = new ZipFile(path.toFile())) {
            Workbook book = new Workbook();
            parse(zip, "xl/workbook.xml", book);
            Map<String, String> sheets = new HashMap<>();
            parse(zip, "xl/_rels/workbook.xml.rels", new DefaultHandler2() {
                @Override public void startElement(String uri, String name, String tag, Attributes attrs) {
                    String type = attr(attrs, "Type");
                    if (name.equals("Relationship") && type.endsWith("/worksheet")
                            && !"External".equals(attr(attrs, "TargetMode"))) {
                        String target = attr(attrs, "Target");
                        String relative = target.startsWith("/") ? target.substring(1) : "xl/" + target;
                        if (relative.startsWith("xl/") && !relative.contains("..")) {
                            sheets.put(attr(attrs, "Id"), relative);
                        }
                    }
                }
            });
            List<String> strings = sharedStrings(zip);
            List<String> formats = zeroFormats(zip);
            Map<Key, Draft> bills = new LinkedHashMap<>();
            int sheetNo = 0;
            int rows = 0;
            for (String id : book.ids) {
                sheetNo++;
                String sheet = sheets.get(id);
                if (sheet == null) continue;
                Sheet handler = new Sheet(sheetNo, strings, formats, book.date1904, bills, rows);
                parse(zip, sheet, handler);
                rows = handler.totalRows;
            }
            if (bills.isEmpty()) {
                throw new IOException("Không tìm thấy dòng hàng. Kiểm tra tiêu đề Số CT, Ngày xuất, Tên hàng, SL và cột giá.");
            }
            List<Bill> result = new ArrayList<>();
            bills.forEach((key, draft) -> result.add(new Bill(key.number, draft.legacyNumber, key.date,
                    draft.time, draft.store, Collections.unmodifiableList(draft.items))));
            return result;
        } catch (IOException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IOException("Không đọc được cấu trúc XLSX. Kiểm tra file và lưu lại dưới định dạng .xlsx.", ex);
        }
    }

    private static final class Workbook extends DefaultHandler2 {
        final List<String> ids = new ArrayList<>();
        boolean date1904;

        @Override public void startElement(String uri, String name, String tag, Attributes attrs) {
            if (name.equals("workbookPr")) {
                String mode = attr(attrs, "date1904");
                date1904 = mode.equals("1") || mode.equals("true");
            }
            if (name.equals("sheet")) {
                for (int index = 0; index < attrs.getLength(); index++) {
                    if (attrs.getLocalName(index).equals("id")) ids.add(attrs.getValue(index));
                }
            }
        }
    }

    private static List<String> sharedStrings(ZipFile zip) throws Exception {
        List<String> result = new ArrayList<>();
        if (zip.getEntry("xl/sharedStrings.xml") == null) return result;
        parse(zip, "xl/sharedStrings.xml", new DefaultHandler2() {
            final StringBuilder value = new StringBuilder();
            boolean text;
            boolean phonetic;

            @Override public void startElement(String uri, String name, String tag, Attributes attrs) {
                if (name.equals("si")) value.setLength(0);
                if (name.equals("rPh")) phonetic = true;
                if (name.equals("t") && !phonetic) text = true;
            }

            @Override public void characters(char[] ch, int start, int length) throws SAXException {
                if (text) append(value, ch, start, length);
            }

            @Override public void endElement(String uri, String name, String tag) throws SAXException {
                if (name.equals("t")) text = false;
                if (name.equals("rPh")) phonetic = false;
                if (name.equals("si")) {
                    if (result.size() >= MAX_ROWS * 6) throw new SAXException("Quá nhiều ô văn bản.");
                    result.add(value.toString());
                }
            }
        });
        return result;
    }

    private static List<String> zeroFormats(ZipFile zip) throws Exception {
        List<String> result = new ArrayList<>();
        if (zip.getEntry("xl/styles.xml") == null) return result;
        parse(zip, "xl/styles.xml", new DefaultHandler2() {
            final Map<String, String> custom = new HashMap<>();
            boolean cellStyles;

            @Override public void startElement(String uri, String name, String tag, Attributes attrs) {
                if (name.equals("numFmt")) {
                    String format = attr(attrs, "formatCode");
                    if (format.matches("0{2,96}")) custom.put(attr(attrs, "numFmtId"), format);
                }
                if (name.equals("cellXfs")) cellStyles = true;
                if (name.equals("xf") && cellStyles) result.add(custom.get(attr(attrs, "numFmtId")));
            }

            @Override public void endElement(String uri, String name, String tag) {
                if (name.equals("cellXfs")) cellStyles = false;
            }
        });
        return result;
    }

    private static final class Sheet extends DefaultHandler2 {
        final List<String> strings;
        final List<String> formats;
        final Map<Key, Draft> bills;
        final Map<Integer, Cell> cells = new HashMap<>();
        final Map<String, Integer> columns = new HashMap<>();
        final StringBuilder value = new StringBuilder();
        final int sheetNo;
        final boolean date1904;
        boolean foundHeader;
        boolean readingValue;
        boolean phonetic;
        String type = "";
        int style;
        int column;
        int row;
        int totalRows;
        Key previous;

        Sheet(int sheetNo, List<String> strings, List<String> formats, boolean date1904,
              Map<Key, Draft> bills, int totalRows) {
            this.sheetNo = sheetNo;
            this.strings = strings;
            this.formats = formats;
            this.date1904 = date1904;
            this.bills = bills;
            this.totalRows = totalRows;
        }

        @Override public void startElement(String uri, String name, String tag, Attributes attrs) {
            if (name.equals("row")) {
                String ref = attr(attrs, "r");
                row = ref.isEmpty() ? row + 1 : Integer.parseInt(ref);
                column = 0;
                cells.clear();
            }
            if (name.equals("c")) {
                String ref = attr(attrs, "r");
                column = ref.isEmpty() ? column + 1 : columnIndex(ref);
                type = attr(attrs, "t");
                String styleId = attr(attrs, "s");
                style = styleId.isEmpty() ? 0 : Integer.parseInt(styleId);
                value.setLength(0);
            }
            if (name.equals("rPh")) phonetic = true;
            if (name.equals("v") || (name.equals("t") && type.equals("inlineStr") && !phonetic)) {
                readingValue = true;
            }
        }

        @Override public void characters(char[] ch, int start, int length) throws SAXException {
            if (readingValue) append(value, ch, start, length);
        }

        @Override public void endElement(String uri, String name, String tag) throws SAXException {
            if (name.equals("v") || name.equals("t")) readingValue = false;
            if (name.equals("rPh")) phonetic = false;
            if (name.equals("c") && value.length() > 0) {
                String raw = value.toString();
                if (type.equals("s")) raw = strings.get(Integer.parseInt(raw));
                if (!raw.trim().isEmpty()) cells.put(column, new Cell(raw.trim(), type, style));
            }
            if (name.equals("row")) {
                try {
                    if (++totalRows > MAX_ROWS) throw new IllegalArgumentException("File vượt quá 100.000 dòng.");
                    if (!cells.isEmpty()) readRow();
                } catch (IllegalArgumentException | java.time.DateTimeException e) {
                    throw new SAXException(new IOException("Sheet " + sheetNo + ", dòng " + row + ". " + e.getMessage()));
                }
            }
        }

        private void readRow() {
            if (!foundHeader) {
                Map<String, Integer> candidate = new HashMap<>();
                cells.forEach((index, cell) -> {
                    String field = HEADERS.get(normalize(cell.value));
                    if (field != null) candidate.merge(field, index, Math::min);
                });
                if (candidate.keySet().containsAll(Arrays.asList("date", "name", "qty"))
                        && (candidate.containsKey("ct") || candidate.containsKey("legacy"))) {
                    if (!candidate.containsKey("original") && !candidate.containsKey("price")
                            && !candidate.containsKey("promo")) {
                        throw new IllegalArgumentException("Thiếu cột Đơn giá gốc hoặc Đơn giá.");
                    }
                    columns.putAll(candidate);
                    foundHeader = true;
                }
                return;
            }
            Cell current = cell("ct");
            Cell legacy = cell("legacy");
            Cell ct = current == null ? legacy : current;
            Cell date = cell("date");
            Cell name = cell("name");
            Cell qty = cell("qty");
            Cell original = cell("original");
            Cell price = cell("price");
            Cell promo = cell("promo");
            if (ct == null && date == null && name == null && qty == null
                    && original == null && price == null && promo == null) return;
            if (ct == null && date == null && qty == null && name != null
                    && Arrays.asList("tong", "tong cong", "tong tien").contains(normalize(name.value))) {
                previous = null;
                return;
            }
            if (name == null || name.value.length() > 300) {
                throw new IllegalArgumentException("Tên hàng phải có từ 1 đến 300 ký tự.");
            }
            String number = ct == null && previous != null ? previous.number : billNumber(ct);
            Issue issue;
            if (date != null) {
                issue = readDate(date, date1904);
            } else if (previous != null && previous.number.equals(number)) {
                issue = new Issue(previous.date, bills.get(previous).time);
            } else {
                throw new IllegalArgumentException("Thiếu hoặc sai Ngày xuất.");
            }
            if (ct == null && (previous == null || !previous.date.equals(issue.date))) {
                throw new IllegalArgumentException("Thiếu Số CT cho ngày này.");
            }
            BigDecimal quantity = number(qty, "Số lượng");
            if (quantity.signum() <= 0) throw new IllegalArgumentException("Số lượng phải lớn hơn 0.");
            Cell paid = promo == null ? price : promo;
            BigDecimal unitPrice = paid == null ? number(original, "Đơn giá gốc") : number(paid, "Đơn giá");
            Cell baseline = original == null && promo != null ? price : original;
            BigDecimal originalPrice = baseline == null ? unitPrice : number(baseline, "Đơn giá gốc");
            if (originalPrice.signum() == 0) originalPrice = unitPrice;
            Cell vatCell = cell("vat");
            BigDecimal vat = vatCell == null ? null : number(vatCell, "Thuế suất");
            String legacyNumber = current != null && legacy != null ? billNumber(legacy) : "";
            String store = cell("store") == null ? "" : cell("store").value;
            previous = new Key(number, issue.date);
            Draft bill = bills.computeIfAbsent(previous,
                    key -> new Draft(legacyNumber, issue.time, store, new ArrayList<>()));
            bill.items.add(new Bill.Item(name.value, quantity, originalPrice, unitPrice, vat));
        }

        private String billNumber(Cell cell) {
            if (cell == null || cell.type.equals("e") || cell.type.equals("b")) {
                throw new IllegalArgumentException("Thiếu hoặc sai Số CT.");
            }
            String number = cell.value;
            if (cell.numeric()) {
                number = number(cell, "Số CT").stripTrailingZeros().toPlainString();
                String format = cell.style >= 0 && cell.style < formats.size() ? formats.get(cell.style) : null;
                if (format != null && number.matches("[0-9]+") && number.length() < format.length()) {
                    number = format.substring(number.length()) + number;
                }
            }
            if (number.isEmpty() || number.length() > MAX_NUMBER_LENGTH
                    || number.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Số CT phải có từ 1 đến 96 ký tự và nằm trên một dòng.");
            }
            return number;
        }

        private Cell cell(String field) {
            return cells.get(columns.get(field));
        }
    }

    private static Issue readDate(Cell cell, boolean date1904) {
        try {
            if (cell.numeric()) {
                BigDecimal value = number(cell, "Ngày xuất");
                long days = value.longValue();
                if (value.signum() < 0 || (!date1904 && (days == 0 || days == 60))) {
                    throw new IllegalArgumentException();
                }
                LocalDate origin = date1904 ? LocalDate.of(1904, 1, 1) : LocalDate.of(1899, 12, 31);
                LocalDate date = origin.plusDays(!date1904 && days > 60 ? days - 1 : days);
                if (date.getYear() > 9999) throw new IllegalArgumentException();
                long seconds = value.remainder(BigDecimal.ONE).multiply(BigDecimal.valueOf(86_400))
                        .setScale(0, RoundingMode.HALF_UP).longValueExact();
                if (seconds == 86_400) return new Issue(date.plusDays(1), "00:00");
                return new Issue(date, timeText(LocalTime.ofSecondOfDay(seconds)));
            }
            String[] parts = cell.value.split("[ T]+", 2);
            String value = parts[0];
            LocalDate date = value.contains("/") ? LocalDate.parse(value, VI_DATE) : LocalDate.parse(value);
            if (date.getYear() < 1900 || date.getYear() > 9999) throw new IllegalArgumentException();
            String time = parts.length == 1 ? "" : timeText(LocalTime.parse(parts[1],
                    DateTimeFormatter.ofPattern("H:mm[:ss]")));
            return new Issue(date, time);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Ngày xuất không hợp lệ. Dùng ngày Excel, dd/MM/yyyy hoặc yyyy-MM-dd.");
        }
    }

    private static String timeText(LocalTime time) {
        return time.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT));
    }

    private static BigDecimal number(Cell cell, String label) {
        try {
            if (cell == null || cell.type.equals("e") || cell.type.equals("b")) throw new NumberFormatException();
            String value = cell.value;
            if (!cell.numeric()) {
                value = value.replaceAll("[\\s\\u00a0]", "").replaceAll("(?i)(vnđ|vnd|đ|₫|%)$", "");
                if (value.matches("[0-9]{1,3}(\\.[0-9]{3})+(,[0-9]+)?")) value = value.replace(".", "");
                value = value.replace(',', '.');
            }
            BigDecimal decimal = new BigDecimal(value);
            if (decimal.signum() < 0 || decimal.scale() < -16 || decimal.scale() > 16
                    || decimal.precision() - decimal.scale() > 16) throw new NumberFormatException();
            return decimal;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + " thiếu hoặc không hợp lệ. Dùng ô số Excel.");
        }
    }

    private static Map<String, String> headers() {
        Map<String, String> values = new HashMap<>();
        aliases(values, "ct", "so ct", "so chung tu", "ma ct", "so bill", "ma bill", "ma phieu xuat moi");
        aliases(values, "legacy", "ma phieu xuat", "so phieu xuat");
        aliases(values, "date", "ngay xuat", "ngay chung tu", "ngay ct", "ngay bill", "ngay hoa don", "ngay");
        aliases(values, "name", "ten hang", "ten hang hoa", "ten san pham", "ten sp", "mat hang", "san pham");
        aliases(values, "qty", "sl", "so luong", "sl xuat", "so luong xuat");
        aliases(values, "original", "don gia goc", "gia goc", "gia niem yet", "gia truoc km", "gia ban le",
                "gia ban niem yet cua san pham duoc khuyen mai sau vat");
        aliases(values, "price", "don gia", "gia ban", "gia");
        aliases(values, "promo", "don gia km", "gia km", "gia khuyen mai", "don gia khuyen mai",
                "don gia sau km", "gia sau km");
        aliases(values, "vat", "thue suat", "vat");
        aliases(values, "store", "ten sieu thi");
        return values;
    }

    private static void aliases(Map<String, String> values, String key, String... names) {
        for (String name : names) values.put(name, key);
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replace("đ", "d").replaceAll("\\p{M}+", "")
                .replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static String attr(Attributes attributes, String name) {
        String value = attributes.getValue(name);
        return value == null ? "" : value;
    }

    private static int columnIndex(String ref) {
        int column = 0;
        for (int i = 0; i < ref.length(); i++) {
            char ch = ref.charAt(i);
            if (ch < 'A' || ch > 'Z') break;
            column = column * 26 + ch - 'A' + 1;
            if (column > 16_384) throw new IllegalArgumentException();
        }
        return column;
    }

    private static void append(StringBuilder out, char[] data, int start, int length) throws SAXException {
        if (out.length() + length > 32_767) throw new SAXException("Ô Excel vượt giới hạn.");
        out.append(data, start, length);
    }

    private static void parse(ZipFile zip, String path, DefaultHandler2 handler) throws Exception {
        ZipEntry entry = zip.getEntry(path);
        if (entry == null || entry.getSize() > MAX_XML_BYTES) {
            throw new IOException("XLSX thiếu thành phần bắt buộc hoặc sheet quá lớn.");
        }
        SAXParserFactory factory = SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        var reader = factory.newSAXParser().getXMLReader();
        reader.setFeature("http://xml.org/sax/features/external-general-entities", false);
        reader.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        reader.setProperty("http://xml.org/sax/properties/lexical-handler", new DefaultHandler2() {
            @Override public void startDTD(String name, String publicId, String systemId) throws SAXException {
                throw new SAXException("DTD không được hỗ trợ trong XLSX.");
            }
        });
        reader.setContentHandler(handler);
        try (InputStream input = new FilterInputStream(zip.getInputStream(entry)) {
            int consumed;
            @Override public int read() throws IOException {
                int result = super.read();
                if (result >= 0) limit(1);
                return result;
            }
            @Override public int read(byte[] buffer, int start, int length) throws IOException {
                int result = super.read(buffer, start, length);
                if (result > 0) limit(result);
                return result;
            }
            private void limit(int length) throws IOException {
                consumed += length;
                if (consumed > MAX_XML_BYTES) throw new IOException("Sheet vượt giới hạn dung lượng.");
            }
        }) {
            reader.parse(new InputSource(input));
        } catch (SAXException e) {
            if (e.getException() instanceof IOException detail) throw detail;
            throw e;
        }
    }
}
