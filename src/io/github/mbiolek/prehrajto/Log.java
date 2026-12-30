package io.github.mbiolek.prehrajto;

import android.content.Context;
import android.os.Build;
import android.webkit.WebView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Záznam činnosti. Zůstává v zařízení, dokud ho uživatel sám neodešle. */
class Log {
    private static final int LIMIT = 200_000;
    private final File file, older;
    private final String device;

    Log(Context context) {
        file = new File(context.getFilesDir(), "zaznam.txt");
        older = new File(context.getFilesDir(), "zaznam-starsi.txt");
        String version = "?", engine = "?";
        try {
            version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
            if (Build.VERSION.SDK_INT >= 26 && WebView.getCurrentWebViewPackage() != null) engine = WebView.getCurrentWebViewPackage().versionName;
        } catch (Exception e) { /* jen doplňující údaj */ }
        device = "přehraj-to " + version + ", " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + ", WebView " + engine;
        add("start: " + device);
        Thread.UncaughtExceptionHandler system = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            StringWriter text = new StringWriter();
            error.printStackTrace(new PrintWriter(text));
            add("PÁD APLIKACE: " + text);
            if (system != null) system.uncaughtException(thread, error);
        });
    }

    void add(String text) {
        addLine(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()) + "  " + text);
    }

    synchronized void addLine(String line) {
        android.util.Log.i("prehrajto", line);
        if (file.length() > LIMIT) file.renameTo(older);
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            android.util.Log.w("prehrajto", "záznam nejde uložit", e);
        }
    }

    /** Údaje o zařízení a konec záznamu. */
    synchronized String read(int limit) {
        return device + "\n" + (file.length() < limit ? tail(older, limit - (int) file.length()) : "") + tail(file, limit);
    }

    private static String tail(File file, int limit) {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            byte[] data = new byte[(int) Math.min(limit, in.length())];
            in.seek(in.length() - data.length);
            in.readFully(data);
            String text = new String(data, StandardCharsets.UTF_8);
            return data.length < limit ? text : text.substring(text.indexOf('\n') + 1);
        } catch (IOException e) {
            return "";
        }
    }
}
