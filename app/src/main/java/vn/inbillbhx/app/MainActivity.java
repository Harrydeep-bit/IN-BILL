package vn.inbillbhx.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private static final int PICK_XLSX = 41;
    private static final int PAGE_SIZE = 50;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int GREEN = 0xff087b49;
    private static final int DARK = 0xff0a4831;
    private static final int INK = 0xff172b23;
    private static final int MUTED = 0xff4d655b;
    private static final int BACKGROUND = 0xfff3f7f3;
    private static final int TINT = 0xffe3f0e8;
    private static final int ERROR = 0xff9a3025;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<BillStore.Entry> entries = new ArrayList<>();
    private BillStore store;
    private WifiPrinter printer;
    private LinearLayout home;
    private EditText number;
    private TextView results;
    private TextView printerLabel;
    private Button fromButton;
    private Button toButton;
    private Button moreButton;
    private Button selectPrinterButton;
    private BaseAdapter rows;
    private ListView list;
    private LocalDate from;
    private LocalDate to;
    private String query = "";
    private boolean exact;
    private boolean previewOpen;
    private long previewId;
    private ProgressDialog progress;

    private record Preview(BillStore.Detail detail, List<Bitmap> images, int width) {}

    @FunctionalInterface
    private interface Job<T> {
        T run() throws Exception;
    }

    @Override public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        store = new BillStore(this);
        printer = new WifiPrinter(this);
        drawHome();
        if (savedState != null) {
            query = savedState.getString("number", "");
            number.setText(query);
            exact = savedState.getBoolean("exact");
            from = savedDate(savedState, "from");
            to = savedDate(savedState, "to");
            refreshDates();
        }
        long reopen = savedState == null ? 0L : savedState.getLong("preview");
        if (reopen > 0L) {
            openPreview(reopen, "");
        } else {
            search(false, false, "");
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("number", number.getText().toString());
        out.putBoolean("exact", exact && query.contentEquals(number.getText()));
        if (from != null) out.putString("from", from.toString());
        if (to != null) out.putString("to", to.toString());
        if (previewOpen) out.putLong("preview", previewId);
    }

    @Override protected void onDestroy() {
        if (progress != null) progress.dismiss();
        worker.execute(store::close);
        worker.shutdown();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (previewOpen) {
            previewOpen = false;
            setContentView(home);
            updatePrinterLabel();
            search(false, false, "");
        } else {
            super.onBackPressed();
        }
    }

    private void drawHome() {
        home = vertical();
        home.setBackgroundColor(BACKGROUND);
        home.setFocusableInTouchMode(true);
        LinearLayout banner = banner("IN BILL BHX");
        Button settings = button("Máy in", false, this::printerSettings);
        banner.addView(settings, new LinearLayout.LayoutParams(WRAP, dp(44)));
        home.addView(banner);

        LinearLayout controls = panel();
        LinearLayout.LayoutParams controlsParams = new LinearLayout.LayoutParams(MATCH, WRAP);
        controlsParams.setMargins(dp(12), dp(12), dp(12), dp(8));
        home.addView(controls, controlsParams);

        printerLabel = text("", 13, MUTED, false);
        updatePrinterLabel();
        controls.addView(printerLabel);
        LinearLayout numberRow = horizontal();
        number = new EditText(this);
        number.setTextColor(INK);
        number.setTextSize(16);
        number.setSingleLine(true);
        number.setHint("Số CT hoặc mã phiếu xuất");
        number.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        number.setFilters(new InputFilter[]{new InputFilter.LengthFilter(XlsxBills.MAX_NUMBER_LENGTH)});
        number.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        number.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            startSearch();
            return true;
        });
        numberRow.addView(number, weighted());
        numberRow.addView(button("Quét QR", false, this::scan), new LinearLayout.LayoutParams(WRAP, dp(48)));
        controls.addView(numberRow, withTop(8));

        LinearLayout dates = horizontal();
        fromButton = button("", false, () -> pickDate(true));
        toButton = button("", false, () -> pickDate(false));
        dates.addView(fromButton, weighted());
        addSecond(dates, toButton);
        controls.addView(dates, withTop(8));
        refreshDates();

        LinearLayout actions = horizontal();
        actions.addView(button("Import XLSX", false, this::openFile), weighted());
        addSecond(actions, button("Tìm bill", true, this::startSearch));
        controls.addView(actions, withTop(8));

        results = text("", 13, MUTED, true);
        results.setPadding(dp(16), dp(4), dp(16), dp(6));
        results.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        home.addView(results);

        list = new ListView(this);
        list.setDivider(null);
        list.setPadding(dp(12), 0, dp(12), 0);
        list.setClipToPadding(false);
        list.setSelector(android.R.color.transparent);
        rows = new BaseAdapter() {
            @Override public int getCount() { return entries.size(); }
            @Override public BillStore.Entry getItem(int position) { return entries.get(position); }
            @Override public long getItemId(int position) { return getItem(position).id(); }
            @Override public View getView(int position, View previous, ViewGroup parent) {
                return billRow(getItem(position));
            }
        };
        list.setAdapter(rows);
        home.addView(list, new LinearLayout.LayoutParams(MATCH, 0, 1));
        moreButton = button("Xem thêm", false, () -> search(true, false, ""));
        moreButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(MATCH, WRAP);
        moreParams.setMargins(dp(12), dp(4), dp(12), dp(10));
        home.addView(moreButton, moreParams);
        setContentView(home);
        home.requestFocus();
    }

    private View billRow(BillStore.Entry entry) {
        LinearLayout wrapper = vertical();
        wrapper.setPadding(0, 0, 0, dp(8));
        LinearLayout card = panel();
        wrapper.addView(card, new LinearLayout.LayoutParams(MATCH, WRAP));
        card.addView(text(entry.number(), 17, INK, true));
        String issue = Receipt.DATE.format(entry.date());
        if (!entry.time().isEmpty()) issue += " • " + entry.time();
        card.addView(text(issue, 13, MUTED, false), withTop(3));
        if (!entry.store().isEmpty()) card.addView(text(entry.store(), 13, MUTED, false), withTop(3));

        LinearLayout actions = horizontal();
        TextView status = text(entry.attempts() > entry.sent() ? "CẦN KIỂM TRA IN"
                : entry.sent() > 0 ? "ĐÃ GỬI IN" : "Chưa in", 12, entry.attempts() > entry.sent() ? ERROR : MUTED, true);
        actions.addView(status, new LinearLayout.LayoutParams(0, WRAP, 1));
        actions.addView(button("Xem bill", false, () -> openPreview(entry.id(), "")),
                new LinearLayout.LayoutParams(WRAP, dp(44)));
        card.addView(actions, withTop(4));
        card.setOnClickListener(view -> openPreview(entry.id(), ""));
        return wrapper;
    }

    private void startSearch() {
        hideKeyboard();
        query = number.getText().toString().trim();
        exact = false;
        search(false, false, "");
    }

    private void search(boolean append, boolean openSingle, String notice) {
        if (from != null && to != null && from.isAfter(to)) {
            message("Ngày xuất", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.");
            return;
        }
        String value = query;
        LocalDate start = from;
        LocalDate end = to;
        boolean matchExact = exact;
        int offset = append ? entries.size() : 0;
        perform("Đang tìm bill…", () -> store.search(value, start, end, matchExact, offset, PAGE_SIZE), page -> {
            if (!append) entries.clear();
            entries.addAll(page.entries());
            rows.notifyDataSetChanged();
            if (!append) list.setSelection(0);
            moreButton.setVisibility(page.hasMore() ? View.VISIBLE : View.GONE);
            String count = entries.isEmpty() ? "Không có bill phù hợp."
                    : entries.size() + (page.hasMore() ? "+" : "") + " bill";
            if (entries.isEmpty() && value.isEmpty() && start == null && end == null) {
                count = "Chưa có bill. Chọn Import XLSX để nhập dữ liệu.";
            }
            results.setText(notice.isEmpty() ? count : notice + "\n" + count);
            if (openSingle && entries.size() == 1) openPreview(entries.get(0).id(), "");
        }, e -> message("Tìm bill", "Không đọc được dữ liệu bill."));
    }

    private void pickDate(boolean first) {
        LocalDate current = first ? from : to;
        if (current == null) current = first ? to : from;
        if (current == null) current = LocalDate.now();
        DatePickerDialog dialog = new DatePickerDialog(this, (picker, year, month, day) -> {
            if (first) from = LocalDate.of(year, month + 1, day);
            else to = LocalDate.of(year, month + 1, day);
            refreshDates();
        }, current.getYear(), current.getMonthValue() - 1, current.getDayOfMonth());
        dialog.setButton(AlertDialog.BUTTON_NEUTRAL, "Bỏ ngày", (ignored, which) -> {
            if (first) from = null;
            else to = null;
            refreshDates();
        });
        dialog.setTitle(first ? "Ngày xuất từ" : "Ngày xuất đến");
        dialog.show();
    }

    private void refreshDates() {
        fromButton.setText(from == null ? "Từ ngày" : Receipt.DATE.format(from));
        toButton.setText(to == null ? "Đến ngày" : Receipt.DATE.format(to));
        fromButton.setContentDescription(from == null ? "Từ ngày" : "Từ ngày " + Receipt.DATE.format(from));
        toButton.setContentDescription(to == null ? "Đến ngày" : "Đến ngày " + Receipt.DATE.format(to));
    }

    private void openFile() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        try {
            startActivityForResult(picker, PICK_XLSX);
        } catch (android.content.ActivityNotFoundException e) {
            message("Import XLSX", "Điện thoại chưa có trình chọn tệp.");
        }
    }

    private void scan() {
        hideKeyboard();
        new IntentIntegrator(this)
                .setDesiredBarcodeFormats(Collections.singletonList(IntentIntegrator.QR_CODE))
                .setPrompt("Đưa mã QR trên bill vào khung")
                .setBeepEnabled(false)
                .setOrientationLocked(false)
                .initiateScan();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request == PICK_XLSX) {
            if (result == RESULT_OK && data != null && data.getData() != null) importFile(data.getData());
            return;
        }
        IntentResult scanned = IntentIntegrator.parseActivityResult(request, result, data);
        if (scanned != null) {
            if (scanned.getContents() != null) {
                String value = scanned.getContents().trim();
                if (value.isEmpty() || value.length() > XlsxBills.MAX_NUMBER_LENGTH
                        || value.codePoints().anyMatch(Character::isISOControl)) {
                    message("Quét QR", "QR không chứa số CT hợp lệ.");
                    return;
                }
                number.setText(value);
                query = value;
                exact = true;
                from = null;
                to = null;
                refreshDates();
                search(false, true, "");
            }
            return;
        }
        super.onActivityResult(request, result, data);
    }

    private void importFile(Uri uri) {
        perform("Đang nhập bill vào SQLite…", () -> {
            File cache = File.createTempFile("import-bills-", ".xlsx", getCacheDir());
            try {
                copyToCache(uri, cache);
                List<Bill> bills = XlsxBills.read(cache.toPath());
                store.save(bills);
                int items = bills.stream().mapToInt(bill -> bill.items().size()).sum();
                return "Đã nhập " + bills.size() + " bill • " + items + " dòng hàng.";
            } finally {
                cache.delete();
            }
        }, notice -> {
            number.setText("");
            query = "";
            exact = false;
            from = null;
            to = null;
            refreshDates();
            search(false, false, notice);
        }, e -> message("Không nhập được XLSX", e instanceof IOException
                ? e.getMessage() : "Không lưu được dữ liệu. Kiểm tra bộ nhớ còn trống rồi nhập lại."));
    }

    private void copyToCache(Uri source, File cache) throws IOException {
        try (InputStream input = getContentResolver().openInputStream(source);
             OutputStream output = Files.newOutputStream(cache.toPath())) {
            if (input == null) throw new IOException("Không mở được tệp đã chọn.");
            byte[] buffer = new byte[64 * 1024];
            long size = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                size += read;
                if (size > XlsxBills.MAX_FILE_BYTES) throw new IOException("Tệp XLSX vượt quá 32 MB.");
                output.write(buffer, 0, read);
            }
        }
    }

    private void openPreview(long id, String notice) {
        hideKeyboard();
        int width = printer.width();
        perform("Đang tạo ảnh bill…", () -> {
            BillStore.Detail detail = store.detail(id);
            return new Preview(detail, Receipt.render(this, detail.bill(), width, detail.entry().attempts() > 0), width);
        }, preview -> drawPreview(preview, notice), e -> message("Xem trước", e instanceof IllegalArgumentException
                ? e.getMessage() : "Không tạo được ảnh bill."));
    }

    private void drawPreview(Preview preview, String notice) {
        previewOpen = true;
        previewId = preview.detail().entry().id();
        LinearLayout root = vertical();
        root.setBackgroundColor(BACKGROUND);
        LinearLayout toolbar = banner("Xem trước bill");
        toolbar.addView(button("Quay lại", false, this::onBackPressed), new LinearLayout.LayoutParams(WRAP, dp(44)));
        root.addView(toolbar);
        TextView info = text("Giấy 80 mm • " + preview.width() + " dots  ·  " + printer.selected(), 13, MUTED, false);
        info.setPadding(dp(16), dp(10), dp(16), dp(4));
        root.addView(info);
        BillStore.Entry entry = preview.detail().entry();
        if (!notice.isEmpty() || entry.attempts() > entry.sent()) {
            String status = notice.isEmpty() ? "Lần gửi trước chưa xác định. Vui lòng kiểm tra giấy." : notice;
            TextView state = text(status, 14, entry.attempts() > entry.sent() ? ERROR : DARK, true);
            state.setPadding(dp(16), dp(3), dp(16), dp(6));
            root.addView(state);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        LinearLayout paper = vertical();
        paper.setPadding(dp(10), dp(7), dp(10), dp(7));
        scroll.addView(paper, new ScrollView.LayoutParams(MATCH, WRAP));
        for (Bitmap strip : preview.images()) {
            ImageView image = new ImageView(this);
            image.setImageBitmap(strip);
            image.setAdjustViewBounds(true);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            paper.addView(image, new LinearLayout.LayoutParams(MATCH, WRAP));
        }
        scroll.setContentDescription("Ảnh phiếu thanh toán, số CT " + entry.number() + " · Tổng tiền "
                + Bill.money(preview.detail().bill().total()));
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));

        LinearLayout actions = horizontal();
        actions.setPadding(dp(12), dp(6), dp(12), dp(12));
        actions.addView(button("Đổi IP", false, () -> choosePrinter(() -> info.setText(
                "Giấy 80 mm • " + preview.width() + " dots  ·  " + printer.selected()))), weighted());
        addSecond(actions, button(entry.attempts() > 0 ? "In bản sao" : "In bill", true, () -> confirmPrint(preview)));
        root.addView(actions);
        setContentView(root);
    }

    private void confirmPrint(Preview preview) {
        String ip = printer.selected();
        boolean copy = preview.detail().entry().attempts() > 0;
        new AlertDialog.Builder(this)
                .setTitle(copy ? "In bản sao?" : "In bill?")
                .setMessage((copy ? "Gửi bill có nhãn BẢN SAO tới " : "Gửi bill tới ") + ip + "?")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Gửi in", (dialog, which) -> print(preview, ip))
                .show();
    }

    private void print(Preview preview, String ip) {
        long id = preview.detail().entry().id();
        long[] attempt = {-1};
        boolean cut = printer.cut();
        perform("Đang gửi bill tới máy in…", () -> {
            WifiPrinter.print(ip, preview.images(), cut,
                    () -> attempt[0] = store.startPrint(id, preview.detail().entry().attempts()));
            store.markSent(attempt[0]);
            return id;
        }, printedId -> openPreview(printedId, "Đã gửi lệnh in. Kiểm tra giấy đã ra."),
                e -> {
                    if (e instanceof BillStore.PrintHistoryChanged) {
                        openPreview(id, "Lịch sử in đã thay đổi. Kiểm tra lại bill trước khi gửi.");
                    } else if (attempt[0] >= 0) {
                        openPreview(id, "Kết nối gián đoạn khi gửi bill. Kiểm tra giấy trước khi in bản sao.");
                    } else {
                        message("Chưa gửi bill", "Không kết nối được tới " + ip
                                + ". Kiểm tra máy in và Wi-Fi rồi thử lại.");
                    }
                });
    }

    private void printerSettings() {
        LinearLayout settings = vertical();
        settings.setPadding(dp(22), dp(8), dp(22), dp(8));
        selectPrinterButton = button(printer.selected(), false, () -> choosePrinter(() -> {
            selectPrinterButton.setText(printer.selected());
            updatePrinterLabel();
        }));
        settings.addView(text("Địa chỉ IP", 14, MUTED, true));
        settings.addView(selectPrinterButton, withTop(4));
        settings.addView(button("Kiểm tra kết nối", false, () -> {
            String ip = printer.selected();
            perform("Đang kết nối tới máy in…", () -> {
                WifiPrinter.ping(ip);
                return ip;
            }, connected -> message("Máy in", "Đã kết nối tới " + connected + " qua cổng 9100."),
                    e -> message("Máy in", "Không kết nối được tới " + ip
                            + ". Kiểm tra máy in và Wi-Fi rồi thử lại."));
        }), withTop(8));
        settings.addView(text("Chiều rộng bản in", 14, MUTED, true), withTop(12));
        Button width = button(getString(R.string.print_width, printer.width()), false, () -> {});
        width.setOnClickListener(view -> new AlertDialog.Builder(this).setTitle("Giấy nhiệt 80 mm")
                .setSingleChoiceItems(new String[]{"576 dots (mặc định)", "512 dots"},
                        printer.width() == 576 ? 0 : 1, (dialog, index) -> {
                            printer.setWidth(index == 0 ? 576 : 512);
                            width.setText(getString(R.string.print_width, printer.width()));
                            updatePrinterLabel();
                            dialog.dismiss();
                        }).setNegativeButton("Hủy", null).show());
        settings.addView(width, withTop(4));
        CheckBox cut = new CheckBox(this);
        cut.setText(R.string.auto_cut);
        cut.setChecked(printer.cut());
        cut.setOnCheckedChangeListener((view, checked) -> printer.setCut(checked));
        settings.addView(cut, withTop(8));
        new AlertDialog.Builder(this).setTitle("Máy in Wi-Fi").setView(settings)
                .setPositiveButton("Xong", null).show();
    }

    private void choosePrinter(Runnable updated) {
        List<String> addresses = printer.addresses();
        new AlertDialog.Builder(this).setTitle("Chọn IP máy in")
                .setSingleChoiceItems(addresses.toArray(new String[0]), addresses.indexOf(printer.selected()),
                        (dialog, index) -> {
                            printer.select(addresses.get(index));
                            updated.run();
                            dialog.dismiss();
                        })
                .setNeutralButton("Thêm IP", (dialog, which) -> addPrinter(updated))
                .setNegativeButton("Hủy", null).show();
    }

    private void addPrinter(Runnable updated) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setHint("Ví dụ 10.100.100.42");
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(15)});
        LinearLayout content = vertical();
        content.setPadding(dp(22), 0, dp(22), 0);
        content.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Thêm máy in Wi-Fi")
                .setView(content).setNegativeButton("Hủy", null).setPositiveButton("Lưu", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                printer.add(input.getText().toString());
                updated.run();
                dialog.dismiss();
            } catch (IllegalArgumentException e) {
                input.setError(e.getMessage());
            }
        }));
        dialog.show();
    }

    private void updatePrinterLabel() {
        printerLabel.setText(getString(R.string.printer_status, printer.selected(), printer.width()));
    }

    private void hideKeyboard() {
        View focused = getCurrentFocus();
        if (focused != null) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focused.getWindowToken(), 0);
        }
    }

    private <T> void perform(String status, Job<T> work, Consumer<T> done, Consumer<Exception> failed) {
        if (progress != null) return;
        progress = new ProgressDialog(this);
        progress.setMessage(status);
        progress.setCancelable(false);
        progress.show();
        worker.execute(() -> {
            try {
                T value = work.run();
                runOnUiThread(() -> finishWork(() -> done.accept(value)));
            } catch (Exception e) {
                runOnUiThread(() -> finishWork(() -> failed.accept(e)));
            }
        });
    }

    private void finishWork(Runnable next) {
        if (isFinishing() || isDestroyed()) return;
        progress.dismiss();
        progress = null;
        next.run();
    }

    private void message(String title, String detail) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(detail).setPositiveButton("Đóng", null).show();
    }

    private LinearLayout banner(String title) {
        LinearLayout bar = horizontal();
        bar.setBackgroundColor(DARK);
        bar.setPadding(dp(16), dp(9), dp(12), dp(9));
        bar.addView(text(title, 22, Color.WHITE, true), new LinearLayout.LayoutParams(0, WRAP, 1));
        return bar;
    }

    private LinearLayout panel() {
        LinearLayout view = vertical();
        view.setBackground(background(Color.WHITE, 14));
        view.setPadding(dp(12), dp(10), dp(12), dp(10));
        return view;
    }

    private LinearLayout vertical() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout horizontal() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private Button button(String value, boolean primary, Runnable action) {
        Button view = new Button(this);
        view.setText(value);
        view.setTextSize(14);
        view.setAllCaps(false);
        view.setTextColor(primary ? Color.WHITE : DARK);
        view.setMinHeight(dp(44));
        view.setMinimumHeight(dp(44));
        view.setPadding(dp(12), dp(7), dp(12), dp(7));
        view.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x260a4831),
                background(primary ? GREEN : TINT, 10), null));
        view.setOnClickListener(clicked -> action.run());
        return view;
    }

    private GradientDrawable background(int color, int cornerDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(cornerDp));
        return shape;
    }

    private void addSecond(LinearLayout row, View view) {
        LinearLayout.LayoutParams params = weighted();
        params.setMarginStart(dp(8));
        row.addView(view, params);
    }

    private LinearLayout.LayoutParams withTop(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.topMargin = dp(top);
        return params;
    }

    private LinearLayout.LayoutParams weighted() {
        return new LinearLayout.LayoutParams(0, WRAP, 1);
    }

    private int dp(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private static LocalDate savedDate(Bundle state, String key) {
        String value = state.getString(key);
        return value == null ? null : LocalDate.parse(value);
    }
}
