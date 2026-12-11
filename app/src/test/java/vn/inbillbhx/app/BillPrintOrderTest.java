package vn.inbillbhx.app;

import org.junit.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class BillPrintOrderTest {
    @Test public void movesPairedDiscountAndGiftsAfterTheOtherItems() {
        Bill.Item regular = item("NƯỚC MẮM", "80", "80.0");
        Bill.Item addOn = item("Nước mắm", "80.00", "40");
        Bill.Item gift = item("Mì chua cay", "10", "0");
        Bill.Item discounted = item("Nước ngọt", "25", "20");
        Bill.Item other = item("Sữa tươi", "60", "60");
        Bill bill = new Bill("OV-DEMO", "", LocalDate.of(2026, 1, 23), "", "",
                List.of(regular, addOn, gift, discounted, other));
        assertEquals(List.of(
                new Bill.PrintLine("nước mắm", regular),
                new Bill.PrintLine("nước ngọt", discounted),
                new Bill.PrintLine("sữa tươi", other),
                new Bill.PrintLine("bán kèm: nước mắm", addOn),
                new Bill.PrintLine("quà tặng: mì chua cay", gift)), bill.printLines());
        assertEquals("200", Bill.format(bill.total()));
        assertEquals("55", Bill.format(bill.savings()));
    }

    private static Bill.Item item(String name, String original, String paid) {
        return new Bill.Item(name, BigDecimal.ONE, new BigDecimal(original),
                new BigDecimal(paid), new BigDecimal("8"));
    }
}
