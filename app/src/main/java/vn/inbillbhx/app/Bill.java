package vn.inbillbhx.app;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

record Bill(String number, String legacyNumber, LocalDate date, String time, String store, List<Item> items) {
    record PrintLine(String name, Item item) {}

    private record Product(String name, BigDecimal unitPrice, BigDecimal vat) {
        Product(String name, Item item) {
            this(name, item.originalPrice().stripTrailingZeros(),
                    item.vat() == null ? null : item.vat().stripTrailingZeros());
        }
    }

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

    List<PrintLine> printLines() {
        Set<Product> regularPrices = new HashSet<>();
        for (Item item : items) {
            String name = printName(item);
            if (item.paidPrice().signum() > 0 && item.paidPrice().compareTo(item.originalPrice()) == 0
                    && !name.startsWith("bán kèm:") && !name.startsWith("quà tặng:")) {
                regularPrices.add(new Product(name, item));
            }
        }
        List<PrintLine> paid = new ArrayList<>();
        List<PrintLine> extras = new ArrayList<>();
        for (Item item : items) {
            String name = printName(item);
            if (name.startsWith("quà tặng:") || name.startsWith("bán kèm:")) {
                extras.add(new PrintLine(name, item));
            } else if (item.paidPrice().signum() == 0) {
                extras.add(new PrintLine("quà tặng: " + name, item));
            } else if (item.discounted() && regularPrices.contains(new Product(name, item))) {
                extras.add(new PrintLine("bán kèm: " + name, item));
            } else {
                paid.add(new PrintLine(name, item));
            }
        }
        paid.addAll(extras);
        return paid;
    }

    private static String printName(Item item) {
        return Normalizer.normalize(item.name(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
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
