package vn.inbillbhx.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.StrikethroughSpan;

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
    private static final int STRIP_HEIGHT = 768;
    private static final int MAX_HEIGHT = 36_000;
    private static final float BODY_SIZE = 22.7f;
    private static final float SMALL_SIZE = 17f;

    @FunctionalInterface
    private interface Draw {
        void on(Canvas canvas);
    }

    private record Element(int top, int height, Draw draw) {}

    private final List<Element> elements = new ArrayList<>();
    private final Typeface typeface;
    private final int width;
    private final int margin;
    private final int inner;
    private final float scale;
    private int y;

    private Receipt(Context context, int width) {
        this.width = width;
        scale = width / (float) WifiPrinter.DEFAULT_WIDTH;
        margin = dots(20);
        inner = width - 2 * margin;
        y = dots(7);
        typeface = Typeface.createFromAsset(context.getAssets(), "receipt/LiberationMono-Regular.ttf");
    }

    static List<Bitmap> render(Context context, Bill bill, int width, boolean copy) throws WriterException {
        Receipt page = new Receipt(context, width);
        page.header(bill, copy);
        page.rule();
        page.columns("SL", "Giá bán(VAT)", "Thành tiền");
        for (Bill.PrintLine line : bill.printLines()) {
            page.item(line);
            page.checkHeight();
        }
        page.rule();
        String total = Bill.format(bill.total());
        page.summary("Tổng tiền:", total, BODY_SIZE, true);
        String payment = "Thanh toán";
        if (bill.savings().signum() > 0) payment += " (Tiết kiệm: " + Bill.format(bill.savings()) + "đ)";
        page.summary(payment, total, SMALL_SIZE, false);
        page.rule();
        page.line("CẢM ƠN QUÝ KHÁCH ĐÃ CHỌN BÁCH HÓA XANH",
                SMALL_SIZE, true, Layout.Alignment.ALIGN_CENTER);
        page.line("MUA SẮM TIẾT KIỆM MỖI NGÀY!",
                SMALL_SIZE, true, Layout.Alignment.ALIGN_CENTER);
        page.y += page.dots(6);
        return page.bitmaps();
    }

    private void header(Bill bill, boolean copy) throws WriterException {
        if (copy) {
            line("BẢN SAO", BODY_SIZE, true, Layout.Alignment.ALIGN_CENTER);
        }
        int top = y;
        int target = dots(88);
        BitMatrix qr = new QRCodeWriter().encode(bill.number(), BarcodeFormat.QR_CODE, target, target,
                Collections.singletonMap(EncodeHintType.CHARACTER_SET, "UTF-8"));
        int qrLeft = width - margin - qr.getWidth();
        Paint black = new Paint();
        elements.add(new Element(top, qr.getHeight(), canvas -> {
            for (int row = 0; row < qr.getHeight(); row++) {
                for (int col = 0; col < qr.getWidth(); col++) {
                    if (qr.get(col, row)) canvas.drawRect(qrLeft + col, top + row,
                            qrLeft + col + 1, top + row + 1, black);
                }
            }
        }));
        int headerWidth = qrLeft - margin - dots(8);
        y = text("PHIẾU THANH TOÁN BÁCH HÓA XANH", margin, headerWidth, y,
                BODY_SIZE, false, Layout.Alignment.ALIGN_NORMAL);
        y = text("số CT: " + bill.number(), margin, headerWidth, y,
                19f, false, Layout.Alignment.ALIGN_NORMAL);
        String issue = DATE.format(bill.date()) + (bill.time().isEmpty() ? "" : " " + bill.time());
        y = text(issue, margin, headerWidth, y, SMALL_SIZE, false, Layout.Alignment.ALIGN_NORMAL);
        y = Math.max(y, top + qr.getHeight());
    }

    private void item(Bill.PrintLine line) {
        Bill.Item item = line.item();
        y = text(line.name(), margin, inner - dots(18), y,
                BODY_SIZE, false, Layout.Alignment.ALIGN_NORMAL);
        String qty = Bill.format(item.quantity());
        String price = Bill.format(item.paidPrice());
        String amount = Bill.format(item.amount());
        String vat = item.vat() != null && item.paidPrice().signum() != 0
                ? "(VAT:" + Bill.format(item.vat()) + "%)" : "";
        if (item.discounted() && item.paidPrice().signum() != 0) {
            String original = Bill.format(item.originalPrice());
            SpannableString prices = new SpannableString(original + " " + price);
            prices.setSpan(new StrikethroughSpan(), 0, original.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (vat.isEmpty()) {
                columns(qty, prices, amount);
            } else {
                columns("", prices, "");
                columns(qty, vat, amount);
            }
        } else {
            columns(qty, vat.isEmpty() ? price : price + " " + vat, amount);
        }
        y += dots(2);
    }

    private void columns(String quantity, CharSequence price, String amount) {
        int qtyWidth = inner * 20 / 100;
        int priceWidth = inner * 52 / 100;
        int amountLeft = margin + qtyWidth + priceWidth + dots(10);
        int bottom = text(quantity, margin, qtyWidth, y,
                BODY_SIZE, false, Layout.Alignment.ALIGN_CENTER);
        bottom = Math.max(bottom, text(price, margin + qtyWidth, priceWidth, y,
                BODY_SIZE, false, Layout.Alignment.ALIGN_OPPOSITE));
        y = Math.max(bottom, text(amount, amountLeft, width - margin - amountLeft, y,
                BODY_SIZE, false, Layout.Alignment.ALIGN_OPPOSITE));
    }

    private void summary(String label, String amount, float size, boolean bold) {
        int amountWidth = inner * 31 / 100;
        int amountLeft = width - margin - amountWidth;
        int bottom = text(label, margin, inner - amountWidth - dots(8), y,
                size, bold, Layout.Alignment.ALIGN_NORMAL);
        y = Math.max(bottom, text(amount, amountLeft, amountWidth, y,
                BODY_SIZE, false, Layout.Alignment.ALIGN_OPPOSITE));
    }

    private void rule() {
        int top = y + dots(4);
        Paint paint = new Paint();
        paint.setStrokeWidth(Math.max(1, dots(1)));
        elements.add(new Element(top - 1, 3, canvas -> {
            for (int x = margin; x < width - margin; x += dots(9)) {
                canvas.drawLine(x, top, Math.min(x + dots(5), width - margin), top, paint);
            }
        }));
        y += dots(9);
    }

    private void line(String value, float size, boolean bold, Layout.Alignment alignment) {
        y = text(value, margin, inner, y, size, bold, alignment);
    }

    private int text(CharSequence value, int left, int available, int top, float size, boolean bold,
                     Layout.Alignment alignment) {
        if (value.length() == 0) return top;
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(typeface);
        paint.setTextSize(size * scale);
        paint.setColor(Color.BLACK);
        paint.setFakeBoldText(bold);
        StaticLayout layout = StaticLayout.Builder.obtain(value, 0, value.length(), paint, available)
                .setIncludePad(true).setAlignment(alignment).build();
        elements.add(new Element(top, layout.getHeight(), canvas -> {
            canvas.save();
            canvas.translate(left, top);
            layout.draw(canvas);
            canvas.restore();
        }));
        return top + layout.getHeight();
    }

    private int dots(int standard) {
        return Math.round(standard * scale);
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
