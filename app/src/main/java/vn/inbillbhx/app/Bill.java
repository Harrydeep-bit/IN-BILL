package vn.inbillbhx.app;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

record Bill(String number, String legacyNumber, LocalDate date, String time, String store, List<Item> items) {
    record Item(String name, BigDecimal quantity, BigDecimal originalPrice, BigDecimal paidPrice, BigDecimal vat) {
        boolean discounted() {
            return originalPrice.compareTo(paidPrice) > 0;
        }

        BigDecimal savings() {
            return originalPrice.subtract(paidPrice).max(BigDecimal.ZERO).multiply(quantity);
        }

        BigDecimal amount() {
            return quantity.multiply(paidPrice);
        }
    }

    BigDecimal total() {
        return items.stream().map(Item::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    BigDecimal savings() {
        return items.stream().map(Item::savings).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static String money(BigDecimal value) {
        return format(value) + " đ";
    }

    static String format(BigDecimal value) {
        DecimalFormat format = new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(
                new Locale("vi", "VN")));
        format.setMaximumFractionDigits(Math.max(0, value.stripTrailingZeros().scale()));
        return format.format(value);
    }
}
