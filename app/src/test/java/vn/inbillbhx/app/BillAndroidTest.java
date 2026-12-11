package vn.inbillbhx.app;

import android.content.Context;
import android.graphics.Bitmap;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class BillAndroidTest {
    private static final LocalDate DAY = LocalDate.of(2026, 1, 23);
    private static final Bill BILL = new Bill("OV-DEMO-02", "00000122", DAY, "14:20",
            "Cửa hàng mẫu", List.of(new Bill.Item("Sữa tươi ít đường", new BigDecimal("1.125"),
            new BigDecimal("26000"), new BigDecimal("24150.3"), new BigDecimal("8"))));

    @Test public void sqliteSearchAndReimportKeepPrintAttempts() {
        Context context = RuntimeEnvironment.getApplication();
        context.deleteDatabase("bills.db");
        try (BillStore store = new BillStore(context)) {
            store.save(List.of(BILL));
            var page = store.search("00000122", DAY, DAY, true, 0, 10);
            assertFalse(page.hasMore());
            assertEquals(1, page.entries().size());
            var entry = page.entries().get(0);
            assertEquals(BILL, store.detail(entry.id()).bill());
            assertEquals(0, store.search("OV-DEMO", DAY.plusDays(1), null, false, 0, 10).entries().size());
            assertEquals(1, store.search("DEMO", null, DAY, false, 0, 10).entries().size());
            assertEquals(0, store.search("%", null, null, false, 0, 10).entries().size());
            long attempt = store.startPrint(entry.id(), 0);
            assertThrows(BillStore.PrintHistoryChanged.class, () -> store.startPrint(entry.id(), 0));
            assertEquals(0, store.detail(entry.id()).entry().sent());
            store.markSent(attempt);
            store.save(List.of(BILL));
            assertEquals(1, store.detail(entry.id()).entry().attempts());
            assertEquals(1, store.detail(entry.id()).entry().sent());
            assertEquals(BILL, store.detail(entry.id()).bill());
        }
    }

    @Test public void receiptQrAndEscPosUseThePreviewBitmap() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        var original = Receipt.render(context, BILL, WifiPrinter.DEFAULT_WIDTH, false);
        var copy = Receipt.render(context, BILL, WifiPrinter.DEFAULT_WIDTH, true);
        var narrow = Receipt.render(context, BILL, 512, false);
        assertEquals(576, original.get(0).getWidth());
        assertTrue(height(copy) > height(original));
        assertEquals(512, narrow.get(0).getWidth());
        assertEquals(BILL.number(), readHeaderQr(original.get(0)));
        assertEquals(BILL.number(), readHeaderQr(copy.get(0)));
        assertEquals(BILL.number(), readHeaderQr(narrow.get(0)));

        byte[] normal = escpos(original);
        byte[] duplicate = escpos(copy);
        assertNotEquals(normal.length, duplicate.length);
        assertArrayEquals(new byte[]{0x1b, 0x40, 0x1b, 0x61, 0, 0x1d, 0x76, 0x30, 0, 72, 0, (byte) 128, 0},
                Arrays.copyOf(normal, 13));
        assertArrayEquals(new byte[]{0x1d, 0x56, 0x42, 0},
                Arrays.copyOfRange(normal, normal.length - 4, normal.length));
        var manual = new ByteArrayOutputStream();
        WifiPrinter.writeReceipt(manual, original, false);
        byte[] manualBytes = manual.toByteArray();
        assertArrayEquals(new byte[]{0x1b, 0x64, 2},
                Arrays.copyOfRange(manualBytes, manualBytes.length - 3, manualBytes.length));
    }

    @Test public void keepsOriginalIpsAndPersistsNewSelection() {
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("printers", Context.MODE_PRIVATE).edit().clear().commit();
        WifiPrinter printer = new WifiPrinter(context);
        assertTrue(printer.addresses().containsAll(List.of(WifiPrinter.FIRST_IP, WifiPrinter.SECOND_IP)));
        assertEquals(576, printer.width());
        assertEquals("10.1.2.42", printer.add("10.1.2.042"));
        assertEquals("10.1.2.42", new WifiPrinter(context).selected());
    }

    private static int height(List<Bitmap> bitmaps) {
        return bitmaps.stream().mapToInt(Bitmap::getHeight).sum();
    }

    private static String readHeaderQr(Bitmap image) throws Exception {
        int width = 116;
        int height = 125;
        int[] qr = new int[width * height];
        image.getPixels(qr, 0, width, image.getWidth() - width, 0, width, height);
        var input = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(width, height, qr)));
        return new QRCodeReader().decode(input).getText();
    }

    private static byte[] escpos(List<Bitmap> bitmaps) throws Exception {
        var output = new ByteArrayOutputStream();
        WifiPrinter.writeReceipt(output, bitmaps, true);
        return output.toByteArray();
    }
}
