package vn.inbillbhx.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

final class BillStore extends SQLiteOpenHelper {
    record Entry(long id, String number, LocalDate date, String time, String store,
                 long attempts, long sent) {}
    record Detail(Entry entry, Bill bill) {}
    record Page(List<Entry> entries, boolean hasMore) {}
    static final class PrintHistoryChanged extends IllegalStateException {}

    BillStore(Context context) {
        super(context, "bills.db", null, 1);
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE bills (id INTEGER PRIMARY KEY, number TEXT NOT NULL, "
                + "issued_on TEXT NOT NULL, issued_time TEXT NOT NULL, store TEXT NOT NULL, "
                + "legacy_number TEXT NOT NULL, UNIQUE(issued_on, number))");
        db.execSQL("CREATE INDEX bills_number ON bills(number)");
        db.execSQL("CREATE INDEX bills_legacy_number ON bills(legacy_number)");
        db.execSQL("CREATE TABLE items (bill_id INTEGER NOT NULL REFERENCES bills(id), "
                + "position INTEGER NOT NULL, name TEXT NOT NULL, quantity TEXT NOT NULL, "
                + "original_price TEXT NOT NULL, paid_price TEXT NOT NULL, vat TEXT, PRIMARY KEY(bill_id, position))");
        db.execSQL("CREATE TABLE print_attempts (id INTEGER PRIMARY KEY, "
                + "bill_id INTEGER NOT NULL REFERENCES bills(id), started_at INTEGER NOT NULL, "
                + "sent INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX print_attempts_bill ON print_attempts(bill_id)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        throw new IllegalStateException("Chưa có nâng cấp cơ sở dữ liệu cho phiên bản " + to);
    }

    void save(List<Bill> bills) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Bill bill : bills) {
                ContentValues values = new ContentValues();
                values.put("number", bill.number());
                values.put("issued_on", bill.date().toString());
                values.put("issued_time", bill.time());
                values.put("store", bill.store());
                values.put("legacy_number", bill.legacyNumber());
                long id = db.insertWithOnConflict("bills", null, values, SQLiteDatabase.CONFLICT_IGNORE);
                if (id < 0) {
                    try (Cursor cursor = db.rawQuery("SELECT id FROM bills WHERE issued_on=? AND number=?",
                            new String[]{bill.date().toString(), bill.number()})) {
                        if (!cursor.moveToFirst()) throw new IllegalStateException("Không lưu được bill.");
                        id = cursor.getLong(0);
                    }
                    String[] idArg = {Long.toString(id)};
                    db.update("bills", values, "id=?", idArg);
                    db.delete("items", "bill_id=?", idArg);
                }
                int position = 0;
                for (Bill.Item item : bill.items()) {
                    ContentValues line = new ContentValues();
                    line.put("bill_id", id);
                    line.put("position", position++);
                    line.put("name", item.name());
                    line.put("quantity", item.quantity().toPlainString());
                    line.put("original_price", item.originalPrice().toPlainString());
                    line.put("paid_price", item.paidPrice().toPlainString());
                    if (item.vat() != null) line.put("vat", item.vat().toPlainString());
                    db.insertOrThrow("items", null, line);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static final String SELECT_ENTRY = "SELECT b.id, b.number, b.issued_on, b.issued_time, b.store, "
            + "(SELECT COUNT(*) FROM print_attempts WHERE bill_id=b.id), "
            + "(SELECT COUNT(*) FROM print_attempts WHERE bill_id=b.id AND sent=1), b.legacy_number FROM bills b";

    Page search(String number, LocalDate from, LocalDate to, boolean exact, int offset, int limit) {
        List<String> conditions = new ArrayList<>();
        List<String> args = new ArrayList<>();
        if (!number.isEmpty()) {
            conditions.add(exact ? "(b.number=? OR b.legacy_number=?)"
                    : "(b.number LIKE ? ESCAPE '!' OR b.legacy_number LIKE ? ESCAPE '!')");
            String pattern = exact ? number : "%" + number.replace("!", "!!").replace("%", "!%")
                    .replace("_", "!_") + "%";
            args.add(pattern);
            args.add(pattern);
        }
        if (from != null) {
            conditions.add("b.issued_on>=?");
            args.add(from.toString());
        }
        if (to != null) {
            conditions.add("b.issued_on<=?");
            args.add(to.toString());
        }
        String filter = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        List<Entry> entries = new ArrayList<>();
        boolean more;
        try (Cursor cursor = getReadableDatabase().rawQuery(SELECT_ENTRY + filter
                + " ORDER BY b.issued_on DESC, b.issued_time DESC, b.id DESC LIMIT " + (limit + 1) + " OFFSET " + offset,
                args.toArray(new String[0]))) {
            while (entries.size() < limit && cursor.moveToNext()) entries.add(entry(cursor));
            more = entries.size() == limit && cursor.moveToNext();
        }
        return new Page(entries, more);
    }

    Detail detail(long id) {
        String[] args = {Long.toString(id)};
        Entry entry;
        String legacy;
        var db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery(SELECT_ENTRY + " WHERE b.id=?", args)) {
            if (!cursor.moveToFirst()) throw new IllegalArgumentException("Không tìm thấy bill.");
            legacy = cursor.getString(7);
            entry = entry(cursor);
        }
        List<Bill.Item> items = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("SELECT name, quantity, original_price, "
                + "paid_price, vat FROM items WHERE bill_id=? ORDER BY position", args)) {
            while (cursor.moveToNext()) {
                items.add(new Bill.Item(cursor.getString(0), new BigDecimal(cursor.getString(1)),
                        new BigDecimal(cursor.getString(2)), new BigDecimal(cursor.getString(3)),
                        cursor.isNull(4) ? null : new BigDecimal(cursor.getString(4))));
            }
        }
        return new Detail(entry, new Bill(entry.number(), legacy, entry.date(), entry.time(), entry.store(), items));
    }

    long startPrint(long billId, long expectedAttempts) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM print_attempts WHERE bill_id=?",
                new String[]{Long.toString(billId)})) {
            if (!cursor.moveToFirst() || cursor.getLong(0) != expectedAttempts) throw new PrintHistoryChanged();
            ContentValues values = new ContentValues();
            values.put("bill_id", billId);
            values.put("started_at", System.currentTimeMillis());
            long id = db.insertOrThrow("print_attempts", null, values);
            db.setTransactionSuccessful();
            return id;
        } finally {
            db.endTransaction();
        }
    }

    void markSent(long attemptId) {
        ContentValues values = new ContentValues();
        values.put("sent", 1);
        getWritableDatabase().update("print_attempts", values, "id=?", new String[]{Long.toString(attemptId)});
    }

    private static Entry entry(Cursor cursor) {
        return new Entry(cursor.getLong(0), cursor.getString(1), LocalDate.parse(cursor.getString(2)),
                cursor.getString(3), cursor.getString(4), cursor.getLong(5), cursor.getLong(6));
    }
}
