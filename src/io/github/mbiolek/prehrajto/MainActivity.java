package io.github.mbiolek.prehrajto;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.UiModeManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognizerIntent;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Otevře web Přehraj.to a vloží do něj ovládání pro televizi (assets/app.js). */
public class MainActivity extends Activity {
    private static final String HOME = "https://prehrajto.cz/";
    private static final int VOICE = 1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable uncover = this::hideCover;
    // Reklamy v rámcích stránky vidí most taky, bez tohoto hesla je ale neposlechne.
    private final String token = UUID.randomUUID().toString();
    private final Runnable volumeNote = this::logVolume;
    private final BroadcastReceiver volume = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            sendVolume();
            // Při držení tlačítka stačí jeden řádek na konci.
            handler.removeCallbacks(volumeNote);
            handler.postDelayed(volumeNote, 800);
        }
    };
    private WebView web;
    private View cover;
    private TextView error;
    private String script;
    private boolean phone;
    private boolean film;
    private Log log;
    private Updater updater;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        if (Build.VERSION.SDK_INT >= 28) {
            getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        log = new Log(this);
        phone = ((UiModeManager) getSystemService(UI_MODE_SERVICE)).getCurrentModeType() != Configuration.UI_MODE_TYPE_TELEVISION;
        boolean debug = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (debug && getIntent().hasExtra("telefon")) phone = true;
        updater = new Updater(this, log, debug ? getIntent().getStringExtra("zdroj") : null, this::sendUpdate);
        script = readAsset("app.js").replace("__TOKEN__", token).replace("__PHONE__", phone ? "ano" : "ne");
        setRotation();

        FrameLayout root = new FrameLayout(this);
        if (phone) root.setOnApplyWindowInsetsListener(this::makeRoom);
        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.pozadi));
        root.addView(web);

        FrameLayout logo = new FrameLayout(this);
        logo.setBackgroundColor(getColor(R.color.pozadi));
        ImageView image = new ImageView(this);
        image.setImageResource(R.drawable.logo);
        int size = Math.round(200 * getResources().getDisplayMetrics().density);
        logo.addView(image, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        cover = logo;
        root.addView(cover);

        error = new TextView(this);
        error.setBackgroundColor(getColor(R.color.pozadi));
        error.setTextColor(Color.WHITE);
        error.setTextSize(24);
        error.setGravity(Gravity.CENTER);
        error.setText("Přehraj.to se nepodařilo načíst.\nZkontrolujte připojení k internetu a stiskněte OK.");
        error.setVisibility(View.GONE);
        error.setOnClickListener(v -> retry());
        root.addView(error);
        setContentView(root);
        hideBars();

        if (debug) WebView.setWebContentsDebuggingEnabled(true);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        // Systémové zvětšení písma by rozhodilo rozložení obrazovky.
        settings.setTextZoom(100);
        // Jinak Android při každém requestFocus() vybere první odkaz webu a sebere výběr poli pro psaní.
        settings.setNeedInitialFocus(false);
        settings.setUserAgentString(desktopAgent(settings.getUserAgentString()));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "PrehrajtoApp");
        web.setWebViewClient(new Client());
        web.requestFocus();
        if (state == null || web.restoreState(state) == null) web.loadUrl(HOME);
    }

    /** Ovládání počítá s běžnou verzí webu, ne s mobilní. */
    private static String desktopAgent(String agent) {
        Matcher version = Pattern.compile("Chrome/([\\d.]+)").matcher(agent);
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                + (version.find() ? version.group(1) : "120.0.0.0") + " Safari/537.36";
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toString("UTF-8");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isOurs(String url) {
        String host = url == null ? null : Uri.parse(url).getHost();
        return host != null && (host.equals("prehrajto.cz") || host.endsWith(".prehrajto.cz") || host.equals("prehraj.to") || host.endsWith(".prehraj.to"));
    }

    private void showCover() {
        cover.setVisibility(View.VISIBLE);
        handler.removeCallbacks(uncover);
        // Pojistka, kdyby se stránka nenačetla celá.
        handler.postDelayed(uncover, 15000);
    }

    private void hideCover() {
        handler.removeCallbacks(uncover);
        cover.setVisibility(View.GONE);
    }

    private void retry() {
        error.setVisibility(View.GONE);
        showCover();
        if (web.getUrl() == null) web.loadUrl(HOME); else web.reload();
        web.requestFocus();
    }

    /** Film je na šířku, jinak rozhoduje otočení telefonu. */
    private void setRotation() {
        setRequestedOrientation(!phone || film ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
    }

    /** Uvolní místo klávesnici a výřezu pro kameru, film smí být i pod ním. */
    private WindowInsets makeRoom(View root, WindowInsets insets) {
        int bottom;
        if (Build.VERSION.SDK_INT >= 30) {
            bottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
        } else {
            bottom = insets.getSystemWindowInsetBottom();
            if (bottom <= insets.getStableInsetBottom()) bottom = 0;
        }
        if (Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null && !film) {
            root.setPadding(insets.getDisplayCutout().getSafeInsetLeft(), insets.getDisplayCutout().getSafeInsetTop(),
                    insets.getDisplayCutout().getSafeInsetRight(), bottom);
        } else {
            root.setPadding(0, 0, 0, bottom);
        }
        return insets;
    }

    private void sendUpdate(String state, String text) {
        runOnUiThread(() -> web.evaluateJavascript("window.__ptvUpdate&&window.__ptvUpdate(" + JSONObject.quote(state) + "," + JSONObject.quote(text) + ")", null));
    }

    private void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    /* ---------- dálkový ovladač ---------- */

    /** Tlačítka, která web sám nezná, pod čísly, jaká používá app.js. */
    private static int appKey(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_BACK: return 10009;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_HEADSETHOOK: return 10252;
            case KeyEvent.KEYCODE_MEDIA_PLAY: return 415;
            case KeyEvent.KEYCODE_MEDIA_PAUSE: return 19;
            case KeyEvent.KEYCODE_MEDIA_STOP: return 413;
            case KeyEvent.KEYCODE_MEDIA_REWIND: return 412;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: return 417;
            default: return 0;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BUTTON_A;
        if (error.getVisibility() == View.VISIBLE) {
            if (ok) { if (!down) retry(); return true; }
            return super.dispatchKeyEvent(event);
        }
        int key = appKey(code);
        if (key != 0) {
            // Dokud se stránka načítá, další stisk Zpět by omylem ukončil aplikaci.
            if (code == KeyEvent.KEYCODE_BACK && cover.getVisibility() == View.VISIBLE) return true;
            if (down && (code != KeyEvent.KEYCODE_BACK || event.getRepeatCount() == 0)) {
                web.evaluateJavascript("!!(window.__ptvKey&&window.__ptvKey(" + key + "))", handled -> {
                    if (code == KeyEvent.KEYCODE_BACK && !"true".equals(handled)) {
                        if (web.canGoBack()) web.goBack(); else finish();
                    }
                });
            }
            return true;
        }
        if (ok && code != KeyEvent.KEYCODE_ENTER) {
            event = new KeyEvent(event.getDownTime(), event.getEventTime(), event.getAction(), KeyEvent.KEYCODE_ENTER, event.getRepeatCount());
        }
        return super.dispatchKeyEvent(event);
    }

    /** Hlasitost řídí Android. Záznam ukáže, jestli ji opravdu mění a kam zvuk odchází. */
    private void logVolume() {
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        StringBuilder outputs = new StringBuilder();
        for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) outputs.append(' ').append(device.getType());
        log.add("hlasitost " + audio.getStreamVolume(AudioManager.STREAM_MUSIC) + "/" + audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                + (audio.isVolumeFixed() ? ", pevná" : "") + ", výstupy" + outputs);
    }

    /** Pošle ovládání filmu hlasitost zařízení od 0 do 1. */
    private void sendVolume() {
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        float level = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        web.evaluateJavascript("window.__ptvVolume&&window.__ptvVolume(" + level + ")", null);
    }

    /* ---------- hlas ---------- */

    private void startVoice() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "cs-CZ")
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Řekněte název filmu");
        try {
            startActivityForResult(intent, VOICE);
        } catch (ActivityNotFoundException | SecurityException e) {
            sendVoice(null);
        }
    }

    private void sendVoice(String text) {
        web.evaluateJavascript("window.__ptvVoice&&window.__ptvVoice(" + (text == null ? "null" : JSONObject.quote(text)) + ")", null);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != VOICE || result != RESULT_OK || data == null) return;
        ArrayList<String> texts = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (texts != null && !texts.isEmpty()) sendVoice(texts.get(0));
    }

    /* ---------- životní cyklus ---------- */

    @Override
    protected void onPause() {
        unregisterReceiver(volume);
        web.evaluateJavascript("window.__ptvPause&&window.__ptvPause()", null);
        web.onPause();
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter changed = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(volume, changed, RECEIVER_NOT_EXPORTED); else registerReceiver(volume, changed);
        web.onResume();
        sendVolume();
        updater.resume();
        hideBars();
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) hideBars();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        web.saveState(state);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        updater.close();
        ((FrameLayout) web.getParent()).removeView(web);
        web.destroy();
        super.onDestroy();
    }

    /* ---------- web ---------- */

    private class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            String scheme = request.getUrl().getScheme();
            return !"https".equals(scheme) && !"http".equals(scheme) && !"about".equals(scheme) && !"blob".equals(scheme) && !"data".equals(scheme);
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap icon) {
            if (!isOurs(url)) { hideCover(); return; }
            showCover();
            view.evaluateJavascript(script, null);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            // Pojistka, podruhé na stejné stránce se nic nespustí.
            if (isOurs(url)) view.evaluateJavascript(script, null);
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError problem) {
            if (!request.isForMainFrame()) return;
            log.add("stránka se nenačetla: " + problem.getDescription());
            hideCover();
            error.setVisibility(View.VISIBLE);
            error.bringToFront();
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            log.add("prohlížeč spadl, spouštím znovu");
            recreate();
            return true;
        }
    }

    /** Co smí ovládání po Androidu chtít. */
    private class Bridge {
        private void run(String key, Runnable action) {
            if (token.equals(key)) runOnUiThread(action);
        }

        @JavascriptInterface
        public void ready(String key) { run(key, MainActivity.this::hideCover); }

        @JavascriptInterface
        public void exit(String key) { run(key, MainActivity.this::finish); }

        @JavascriptInterface
        public void voice(String key) { run(key, MainActivity.this::startVoice); }

        @JavascriptInterface
        public void keyboard(String key) {
            run(key, () -> ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(web, 0));
        }

        @JavascriptInterface
        public void film(String key, String on) {
            run(key, () -> {
                film = !on.isEmpty();
                setRotation();
                ((View) web.getParent()).requestApplyInsets();
            });
        }

        @JavascriptInterface
        public void volume(String key) { run(key, MainActivity.this::sendVolume); }

        @JavascriptInterface
        public void log(String key, String line) { if (token.equals(key)) log.addLine(line); }

        @JavascriptInterface
        public String readLog(String key) { return token.equals(key) ? log.read(6000) : ""; }

        @JavascriptInterface
        public void shareLog(String key) {
            run(key, () -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Záznam přehraj-to").putExtra(Intent.EXTRA_TEXT, log.read(60000)), "Odeslat záznam")));
        }

        @JavascriptInterface
        public void checkUpdate(String key, String now) { run(key, () -> updater.check(!now.isEmpty())); }

        @JavascriptInterface
        public void install(String key) { run(key, updater::install); }
    }
}
