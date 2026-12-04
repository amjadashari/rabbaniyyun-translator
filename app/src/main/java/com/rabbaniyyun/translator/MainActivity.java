package com.rabbaniyyun.translator;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public class MainActivity extends Activity {
    static final String URL = "https://rabbaniyyun.com/translate/";
    static final String HOST = "rabbaniyyun.com";
    WebView web;
    String polyfill;
    final Handler ui = new Handler(Looper.getMainLooper());
    SpeechRecognizer sr;
    AudioManager audio;
    final Set<Integer> muted = new HashSet<>();
    boolean active = false, continuous = false, interim = true, stopping = false;
    String lang = "en-US";
    int quickFails = 0;
    long lastBegin = 0;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(0xFF0F0F10);
        setContentView(web);
        immersive();
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        polyfill = readAsset("sr-polyfill.js");
        web.addJavascriptInterface(new Bridge(), "AndroidSpeech");
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, polyfill, Collections.singleton("https://" + HOST));
        }
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost()) && u.getPath() != null && u.getPath().startsWith("/translate")) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
                return true;
            }
            @Override public void onPageStarted(WebView v, String url, android.graphics.Bitmap f) {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) v.evaluateJavascript(polyfill, null);
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest r) { r.grant(r.getResources()); }
        });
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        if (b != null) web.restoreState(b); else web.loadUrl(URL);
    }

    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); }

    void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) immersive(); }

    String readAsset(String n) {
        try (InputStream in = getAssets().open(n)) { byte[] d = new byte[in.available()]; int r = in.read(d); return new String(d, 0, r, "UTF-8"); }
        catch (Exception e) { return ""; }
    }

    void js(String type, String text) {
        String t = text == null ? "null" : org.json.JSONObject.quote(text);
        ui.post(() -> web.evaluateJavascript("window.__rtEvent&&window.__rtEvent('" + type + "'," + t + ")", null));
    }

    // ---- beep muting: Google's recogniser plays a tone on every (re)start ----
    void mute() {
        for (int st : new int[]{AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_NOTIFICATION}) {
            if (muted.contains(st)) continue;
            try { audio.adjustStreamVolume(st, AudioManager.ADJUST_MUTE, 0); muted.add(st); } catch (Exception ignored) {}
        }
    }
    void unmute() {
        for (int st : muted) { try { audio.adjustStreamVolume(st, AudioManager.ADJUST_UNMUTE, 0); } catch (Exception ignored) {} }
        muted.clear();
    }

    class Bridge {
        @JavascriptInterface public void start(String l, boolean cont, boolean inter) {
            ui.post(() -> { lang = l; continuous = cont; interim = inter; stopping = false; active = true; quickFails = 0; mute(); begin(true); });
        }
        @JavascriptInterface public void stop() { ui.post(() -> { stopping = true; if (sr != null) { try { sr.stopListening(); } catch (Exception ignored) {} ui.postDelayed(() -> { if (stopping) finishSession(); }, 1500); } else finishSession(); }); }
        @JavascriptInterface public void abort() { ui.post(() -> { active = false; destroyRec(); ui.postDelayed(() -> { if (!active) unmute(); }, 400); }); }
        @JavascriptInterface public boolean available() { return true; }
    }

    void destroyRec() { if (sr != null) { try { sr.cancel(); sr.destroy(); } catch (Exception ignored) {} sr = null; } }

    void finishSession() { boolean was = active; active = false; destroyRec(); unmute(); if (was) js("end", null); }

    void begin(boolean first) {
        if (!active) return;
        if (stopping) { finishSession(); return; }
        destroyRec();
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { js("error", "service-not-allowed"); finishSession(); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { js("error", "not-allowed"); finishSession(); return; }
        sr = SpeechRecognizer.createSpeechRecognizer(this);
        sr.setRecognitionListener(new Listener(first));
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500);
        lastBegin = System.currentTimeMillis();
        mute();
        try { sr.startListening(i); } catch (Exception e) { ui.postDelayed(() -> begin(false), 300); }
    }

    void again(int delay) {
        if (!active) return;
        if (stopping || !continuous) { finishSession(); return; }
        ui.postDelayed(() -> begin(false), delay);
    }

    class Listener implements RecognitionListener {
        final boolean first;
        Listener(boolean f) { first = f; }
        public void onReadyForSpeech(Bundle p) { if (first) js("start", null); }
        public void onBeginningOfSpeech() { js("speechstart", null); }
        public void onRmsChanged(float v) {}
        public void onBufferReceived(byte[] b) {}
        public void onEndOfSpeech() { js("speechend", null); }
        public void onEvent(int t, Bundle p) {}
        public void onPartialResults(Bundle r) {
            ArrayList<String> a = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (a != null && !a.isEmpty() && !a.get(0).trim().isEmpty()) js("partial", a.get(0));
        }
        public void onResults(Bundle r) {
            ArrayList<String> a = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (a != null && !a.isEmpty() && !a.get(0).trim().isEmpty()) js("final", a.get(0));
            quickFails = 0;
            again(0);
        }
        public void onError(int e) {
            if (!active) return;
            switch (e) {
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    js("error", "not-allowed"); finishSession(); return;
                case SpeechRecognizer.ERROR_NETWORK:
                case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                case SpeechRecognizer.ERROR_SERVER:
                    js("error", "network"); again(1000); return;
                default: // no match, speech timeout, busy, client: just listen again
                    boolean quick = System.currentTimeMillis() - lastBegin < 600;
                    quickFails = quick ? quickFails + 1 : 0;
                    again(quickFails > 3 ? 500 : 50);
            }
        }
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] g) { web.reload(); }

    boolean pausedWhileActive = false;
    @Override protected void onResume() { super.onResume(); web.onResume(); if (pausedWhileActive && active) { pausedWhileActive = false; mute(); begin(false); } }
    @Override protected void onPause() { super.onPause(); if (active) { pausedWhileActive = true; ui.removeCallbacksAndMessages(null); destroyRec(); } unmute(); }
    @Override protected void onDestroy() { active = false; destroyRec(); unmute(); web.destroy(); super.onDestroy(); }
    @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else super.onBackPressed(); }
}
