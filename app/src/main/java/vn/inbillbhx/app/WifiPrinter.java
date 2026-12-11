package vn.inbillbhx.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class WifiPrinter {
    static final int PORT = 9100;
    static final int DEFAULT_WIDTH = 576;
    static final String FIRST_IP = "10.100.100.40";
    static final String SECOND_IP = "10.100.100.41";
    private static final int MAX_WRITE_SECONDS = 45;
    private static final ScheduledExecutorService SOCKET_TIMEOUT = Executors.newSingleThreadScheduledExecutor();

    private final SharedPreferences prefs;

    WifiPrinter(Context context) {
        prefs = context.getSharedPreferences("printers", Context.MODE_PRIVATE);
    }

    List<String> addresses() {
        TreeSet<String> added = new TreeSet<>(prefs.getStringSet("added", new TreeSet<>()));
        added.add(FIRST_IP);
        added.add(SECOND_IP);
        return new ArrayList<>(added);
    }

    String selected() {
        return prefs.getString("selected", FIRST_IP);
    }

    void select(String ip) {
        prefs.edit().putString("selected", validate(ip)).apply();
    }

    String add(String input) {
        String ip = validate(input);
        Set<String> updated = new TreeSet<>(prefs.getStringSet("added", new TreeSet<>()));
        if (!ip.equals(FIRST_IP) && !ip.equals(SECOND_IP)) updated.add(ip);
        prefs.edit().putStringSet("added", updated).putString("selected", ip).apply();
        return ip;
    }

    int width() {
        return prefs.getInt("width", DEFAULT_WIDTH);
    }

    void setWidth(int width) {
        prefs.edit().putInt("width", width).apply();
    }

    boolean cut() {
        return prefs.getBoolean("cut", true);
    }

    void setCut(boolean value) {
        prefs.edit().putBoolean("cut", value).apply();
    }

    static void ping(String ip) throws IOException {
        try (Socket socket = new Socket()) {
            connect(socket, ip);
        }
    }

    static void print(String ip, List<Bitmap> strips, boolean cut, Runnable onConnected) throws IOException {
        try (Socket socket = new Socket()) {
            connect(socket, ip);
            var timeout = SOCKET_TIMEOUT.schedule(() -> {
                try {
                    socket.close();
                } catch (IOException ignored) {}
            }, MAX_WRITE_SECONDS, TimeUnit.SECONDS);
            try {
                OutputStream output = socket.getOutputStream();
                onConnected.run();
                writeReceipt(output, strips, cut);
                output.flush();
                socket.shutdownOutput();
            } finally {
                timeout.cancel(false);
            }
        }
    }

    static void writeReceipt(OutputStream output, List<Bitmap> strips, boolean cut) throws IOException {
        output.write(new byte[]{0x1b, 0x40, 0x1b, 0x61, 0});
        for (Bitmap strip : strips) writeRaster(output, strip);
        if (cut) {
            output.write(new byte[]{0x1d, 0x56, 0x42, 0});
        } else {
            output.write(new byte[]{0x1b, 0x64, 2});
        }
    }

    private static void writeRaster(OutputStream output, Bitmap strip) throws IOException {
        int width = strip.getWidth();
        int bytesPerRow = width / 8;
        int[] row = new int[width];
        for (int top = 0; top < strip.getHeight(); top += 128) {
            int height = Math.min(128, strip.getHeight() - top);
            byte[] block = new byte[8 + height * bytesPerRow];
            block[0] = 0x1d;
            block[1] = 0x76;
            block[2] = 0x30;
            block[4] = (byte) bytesPerRow;
            block[5] = (byte) (bytesPerRow >>> 8);
            block[6] = (byte) height;
            block[7] = (byte) (height >>> 8);
            for (int y = 0; y < height; y++) {
                strip.getPixels(row, 0, width, 0, top + y, width, 1);
                for (int x = 0; x < width; x++) {
                    if ((row[x] & 255) < 160) {
                        block[8 + y * bytesPerRow + x / 8] |= (byte) (0x80 >>> (x % 8));
                    }
                }
            }
            output.write(block);
        }
    }

    private static void connect(Socket socket, String ip) throws IOException {
        socket.connect(new InetSocketAddress(validate(ip), PORT), 5000);
    }

    static String validate(String input) {
        String ip = input.trim();
        String[] parts = ip.split("\\.", -1);
        if (parts.length == 4) {
            StringBuilder normalized = new StringBuilder();
            for (String part : parts) {
                if (!part.matches("[0-9]{1,3}") || Integer.parseInt(part) > 255) break;
                if (normalized.length() > 0) normalized.append('.');
                normalized.append(Integer.parseInt(part));
            }
            if (normalized.toString().split("\\.").length == 4) return normalized.toString();
        }
        throw new IllegalArgumentException("Nhập địa chỉ IPv4, ví dụ 10.100.100.42.");
    }
}
