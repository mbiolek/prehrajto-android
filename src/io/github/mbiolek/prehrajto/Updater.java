package io.github.mbiolek.prehrajto;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Hledá novou verzi mezi vydáními na GitHubu a předá ji Androidu k instalaci.
 * Android přijme jen soubor se stejným podpisem a uživatel instalaci pokaždé potvrdí.
 */
class Updater {
    interface Listener { void on(String state, String text); }

    private static final String LATEST = "https://api.github.com/repos/mbiolek/prehrajto-android/releases/latest";
    private static final String FILES = "https://github.com/mbiolek/prehrajto-android/releases/download/";
    private static final long INTERVAL = 6 * 3600_000L;

    /** Odpověď instalátoru. V manifestu není přístupný jiným aplikacím, aby ji nemohly podvrhnout. */
    public static class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (active != null) active.result(intent);
        }
    }

    private static Updater active;
    private final Activity activity;
    private final Log log;
    private final Listener listener;
    private final String latest, files;
    private long checked;
    private String version, url;
    private boolean busy, waitingForPermission;

    /** testSource nahrazuje GitHub jen ve zkušební verzi. */
    Updater(Activity activity, Log log, String testSource, Listener listener) {
        this.activity = activity;
        this.log = log;
        this.listener = listener;
        active = this;
        latest = testSource == null ? LATEST : testSource + "latest.json";
        files = testSource == null ? FILES : testSource;
    }

    /** now = uživatel stiskl tlačítko a čeká odpověď. */
    void check(boolean now) {
        if (busy) return;
        if (!now && System.currentTimeMillis() - checked < INTERVAL) {
            if (version != null) offer();
            return;
        }
        busy = true;
        new Thread(() -> {
            try {
                JSONObject release = new JSONObject(new String(download(latest, null), "UTF-8"));
                String found = release.getString("tag_name").replaceFirst("^v", ""), link = null;
                JSONArray assets = release.getJSONArray("assets");
                for (int i = 0; i < assets.length(); i++) {
                    String address = assets.getJSONObject(i).getString("browser_download_url");
                    if (address.startsWith(files) && address.endsWith(".apk")) link = address;
                }
                checked = System.currentTimeMillis();
                if (link != null && newer(found, installed())) {
                    log.add("nalezena nová verze " + found);
                    version = found;
                    url = link;
                    offer();
                } else {
                    listener.on("aktualni", "Máte nejnovější verzi " + installed() + ".");
                }
            } catch (FileNotFoundException e) {
                checked = System.currentTimeMillis();
                listener.on("aktualni", "Žádná novější verze zatím není vydaná.");
            } catch (Exception e) {
                log.add("CHYBA hledání aktualizace: " + e);
                if (now) listener.on("chyba", "Novou verzi teď nejde ověřit, zkuste to později.");
            } finally {
                busy = false;
            }
        }).start();
    }

    private void offer() { listener.on("nova", "Je k dispozici nová verze " + version + "."); }

    private String installed() throws Exception {
        return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
    }

    private static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int difference = (i < x.length ? Integer.parseInt(x[i]) : 0) - (i < y.length ? Integer.parseInt(y[i]) : 0);
            if (difference != 0) return difference > 0;
        }
        return false;
    }

    void install() {
        if (busy || url == null) return;
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            waitingForPermission = true;
            log.add("aktualizace čeká na povolení instalace v nastavení");
            listener.on("nova", "V nastavení povolte aplikaci přehraj-to instalaci a vraťte se zpět.");
            Uri app = Uri.parse("package:" + activity.getPackageName());
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, app));
            } catch (ActivityNotFoundException e) {
                // Některé televize mají jen společný seznam aplikací.
                try {
                    activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES));
                } catch (ActivityNotFoundException e2) {
                    waitingForPermission = false;
                    listener.on("chyba", "V nastavení povolte aplikaci přehraj-to instalaci neznámých aplikací a zkuste to znovu.");
                }
            }
            return;
        }
        busy = true;
        new Thread(() -> {
            try {
                byte[] apk = download(url, "Stahuji verzi " + version);
                PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(activity.getPackageName());
                try (PackageInstaller.Session session = installer.openSession(installer.createSession(params))) {
                    try (OutputStream out = session.openWrite("prehraj-to", 0, apk.length)) {
                        out.write(apk);
                        session.fsync(out);
                    }
                    Intent result = new Intent(activity, Receiver.class);
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                    session.commit(PendingIntent.getBroadcast(activity, 0, result, flags).getIntentSender());
                }
                log.add("nová verze stažena, čeká na potvrzení");
                listener.on("nova", "Verze " + version + " je stažená, potvrďte prosím instalaci.");
            } catch (Exception e) {
                log.add("CHYBA stažení aktualizace: " + e);
                listener.on("chyba", "Novou verzi se nepodařilo stáhnout, zkuste to později.");
            } finally {
                busy = false;
            }
        }).start();
    }

    /** Po návratu z nastavení, kde uživatel povolil instalaci. */
    void resume() {
        if (!waitingForPermission) return;
        waitingForPermission = false;
        if (activity.getPackageManager().canRequestPackageInstalls()) { install(); return; }
        log.add("instalace v nastavení není povolená");
        listener.on("nova", "Instalace není povolená. Zvolte Aktualizovat a v nastavení zapněte přehraj-to.");
    }

    void close() { if (active == this) active = null; }

    private void result(Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm == null) return;
            try {
                activity.startActivity(confirm);
            } catch (RuntimeException e) {
                log.add("CHYBA potvrzení instalace: " + e);
                listener.on("chyba", "Televize neotevřela potvrzení instalace. Zkuste aplikaci zavřít a otevřít znovu.");
            }
        } else if (status != PackageInstaller.STATUS_SUCCESS) {
            log.add("instalace neproběhla: " + status + " " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
            if (status == PackageInstaller.STATUS_FAILURE_ABORTED) offer();
            else if (status == PackageInstaller.STATUS_FAILURE_BLOCKED || String.valueOf(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)).contains("VERIFICATION"))
                listener.on("nova", "Instalaci zastavila bezpečnostní kontrola zařízení. Zkuste to prosím znovu.");
            else listener.on("chyba", "Instalace se nepodařila, podrobnosti jsou v záznamu.");
        }
    }

    private byte[] download(String address, String label) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(20000);
        try (InputStream in = connection.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int size = connection.getContentLength(), shown = -1;
            for (int n; (n = in.read(buffer)) > 0; ) {
                out.write(buffer, 0, n);
                int percent = size > 0 ? out.size() * 100 / size : 0;
                if (label != null && percent / 10 != shown) {
                    shown = percent / 10;
                    listener.on("stahuji", label + "… " + percent + " %");
                }
            }
            return out.toByteArray();
        } finally {
            connection.disconnect();
        }
    }
}
