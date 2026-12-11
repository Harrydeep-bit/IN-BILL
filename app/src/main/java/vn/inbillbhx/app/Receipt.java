package vn.inbillbhx.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class Receipt {
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private static final int MARGIN = 18;
    private static final int STRIP_HEIGHT = 768;
    private static final int MAX_HEIGHT = 36_000;

    @FunctionalInterface
    private interface Draw {
        void on(Canvas canvas);
    }

    private record Element(int top, int height, Draw draw) {}

    private final List<Element> elements = new ArrayList<>();
    private final int width;
    private final int inner;
    private int y = MARGIN;

    private Receipt(int width) {
        this.width = width;
        inner = width - 2 * MARGIN;
    }

    static List<Bitmap> render(Bill bill, int width, boolean copy) throws WriterException {
        Receipt page = new Receipt(width);
        page.header(bill, copy);
        page.rule();
        page.columns("SL", "Giá bán", "Thành tiền", true);
        page.y += 7;
        for (Bill.Item item : bill.items()) {
            page.item(item);
            page.checkHeight();
        }
        page.rule();
        page.summary("Tổng tiền", Bill.money(bill.total()), true);
        page.summary("Tiết kiệm", Bill.money(bill.savings()), false);
        page.rule();
        page.text("Cảm ơn quý khách đã chọn Bách Hóa Xanh", MARGIN, page.inner,
                21, true, false, Layout.Alignment.ALIGN_CENTER);
        page.y += MARGIN;
        return page.bitmaps();
    }

    private void header(Bill bill, boolean copy) throws WriterException {
        if (copy) {
            text("BẢN SAO", MARGIN, inner, 28, true, false, Layout.Alignment.ALIGN_CENTER);
            y += 8;
        }
        int top = y;
        int qrSize = 128;
        int headerWidth = inner - qrSize - 12;
        int qrLeft = width - MARGIN - qrSize;
        BitMatrix qr = new QRCodeWriter().encode(bill.number(), BarcodeFormat.QR_CODE, qrSize, qrSize,
                Collections.singletonMap(EncodeHintType.CHARACTER_SET, "UTF-8"));
        Paint black = new Paint();
        elements.add(new Element(top, qrSize, canvas -> {
            for (int row = 0; row < qrSize; row++) {
                for (int col = 0; col < qrSize; col++) {
                    if (qr.get(col, row)) canvas.drawRect(qrLeft + col, top + row,
                            qrLeft + col + 1, top + row + 1, black);
                }
            }
        }));
        text("PHIẾU THANH TOÁN", MARGIN, headerWidth, 27, true, false, Layout.Alignment.ALIGN_NORMAL);
        text("BÁCH HÓA XANH", MARGIN, headerWidth, 26, true, false, Layout.Alignment.ALIGN_NORMAL);
        y += 4;
        text("Số CT " + bill.number(), MARGIN, headerWidth, 22, true, false, Layout.Alignment.ALIGN_NORMAL);
        text(DATE.format(bill.date()) + (bill.time().isEmpty() ? "" : "  " + bill.time()),
                MARGIN, headerWidth, 21, false, false, Layout.Alignment.ALIGN_NORMAL);
        y = Math.max(y, top + qrSize);
        if (!bill.store().isEmpty()) {
            text(bill.store(), MARGIN, inner, 20, false, false, Layout.Alignment.ALIGN_NORMAL);
        }
    }

    private void item(Bill.Item item) {
        String name = item.name();
        if (item.paidPrice().signum() == 0 && !name.toLowerCase(java.util.Locale.ROOT).startsWith("quà tặng")) {
            name = "Quà tặng: " + name;
        }
        text(name, MARGIN, inner, 25, true, false, Layout.Alignment.ALIGN_NORMAL);
        int priceLeft = MARGIN + inner * 20 / 100;
        int priceWidth = inner * 40 / 100;
        if (item.discounted()) {
            text(Bill.format(item.originalPrice()), priceLeft, priceWidth, 21, false, true,
                    Layout.Alignment.ALIGN_OPPOSITE);
        }
        columns(Bill.format(item.quantity()), Bill.format(item.paidPrice()), Bill.format(item.amount()), false);
        if (item.vat() != null) {
            text("VAT " + Bill.format(item.vat()) + "%", priceLeft, priceWidth, 18, false, false,
                    Layout.Alignment.ALIGN_OPPOSITE);
        }
        y += 9;
    }

    private void columns(String quantity, String price, String amount, boolean heading) {
        int qtyWidth = inner * 20 / 100;
        int priceWidth = inner * 40 / 100;
        int top = y;
        int size = heading ? 21 : 23;
        text(quantity, MARGIN, qtyWidth - 6, size, heading, false, Layout.Alignment.ALIGN_CENTER);
        int bottom = y;
        y = top;
        text(price, MARGIN + qtyWidth, priceWidth, size, heading, false, Layout.Alignment.ALIGN_OPPOSITE);
        bottom = Math.max(bottom, y);
        y = top;
        text(amount, MARGIN + qtyWidth + priceWidth + 8, inner - qtyWidth - priceWidth - 8,
                size, true, false, Layout.Alignment.ALIGN_OPPOSITE);
        y = Math.max(bottom, y);
    }

    private void summary(String label, String amount, boolean bold) {
        int labelWidth = inner * 42 / 100;
        int top = y;
        int size = bold ? 27 : 23;
        text(label, MARGIN, labelWidth, size, bold, false, Layout.Alignment.ALIGN_NORMAL);
        int bottom = y;
        y = top;
        text(amount, MARGIN + labelWidth, inner - labelWidth, size, bold, false, Layout.Alignment.ALIGN_OPPOSITE);
        y = Math.max(bottom, y) + 4;
    }

    private void rule() {
        int top = y + 8;
        Paint paint = new Paint();
        paint.setStrokeWidth(2);
        elements.add(new Element(top - 1, 3, canvas -> {
            for (int x = MARGIN; x < width - MARGIN; x += 13) {
                canvas.drawLine(x, top, Math.min(x + 7, width - MARGIN), top, paint);
            }
        }));
        y += 20;
    }

    private void text(String value, int left, int available, int size, boolean bold, boolean strike,
                      Layout.Alignment alignment) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        paint.setColor(Color.BLACK);
        paint.setTextSize(size);
        paint.setStrikeThruText(strike);
        StaticLayout layout = StaticLayout.Builder.obtain(value, 0, value.length(), paint, available)
                .setIncludePad(true).setAlignment(alignment).build();
        int top = y;
        elements.add(new Element(top, layout.getHeight(), canvas -> {
            canvas.save();
            canvas.translate(left, top);
            layout.draw(canvas);
            canvas.restore();
        }));
        y += layout.getHeight();
    }

    private List<Bitmap> bitmaps() {
        checkHeight();
        List<Bitmap> images = new ArrayList<>();
        for (int top = 0; top < y; top += STRIP_HEIGHT) {
            int height = Math.min(STRIP_HEIGHT, y - top);
            Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565);
            Canvas canvas = new Canvas(image);
            canvas.drawColor(Color.WHITE);
            canvas.translate(0, -top);
            for (Element element : elements) {
                if (element.top < top + height && element.top + element.height > top) {
                    element.draw.on(canvas);
                }
            }
            images.add(image);
        }
        return images;
    }

    private void checkHeight() {
        if (y > MAX_HEIGHT) throw new IllegalArgumentException("Bill vượt chiều dài giấy hỗ trợ.");
    }
}
