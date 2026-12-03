package com.builtbydeep.sovra;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public final class FishRemoteConfig {
    private static final String CONFIG_URL =
            "https://raw.githubusercontent.com/builtby-deep/Sovra/main/fish_remote_config.json";
    private static final String WALLET_URL = "https://api.fish.audio/wallet/self/api-credit";
    private static final String PREF_NAME = "sp1";
    private static final String KEY_MODEL = "fish_remote_free_model";
    private static final String KEY_DISPLAY = "fish_remote_display_name";
    private static final String KEY_LANGS = "fish_remote_languages_label";

    private static volatile String activeModel = CloudTtsClients.FISH_FREE;
    private static volatile String displayName = "S3 Pro Free";
    private static volatile String languagesLabel = "68 languages • English, Hindi";

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build();

    private FishRemoteConfig() {}

    public static void init(Context context) {
        if (context == null) return;
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String savedModel = sp.getString(KEY_MODEL, "").trim();
        if (savedModel.endsWith("-free")) {
            activeModel = savedModel;
        }
        String savedDisplay = sp.getString(KEY_DISPLAY, "").trim();
        if (!savedDisplay.isEmpty()) displayName = savedDisplay;
        String savedLangs = sp.getString(KEY_LANGS, "").trim();
        if (!savedLangs.isEmpty()) languagesLabel = savedLangs;
    }

    public static String getActiveModel() {
        return (activeModel != null && activeModel.endsWith("-free"))
                ? activeModel : CloudTtsClients.FISH_FREE;
    }

    public static String getDisplayName() {
        return displayName;
    }

    public static String getLanguagesLabel() {
        return languagesLabel;
    }

    public static void syncAsync(Context context) {
        if (context == null) return;
        final Context appCtx = context.getApplicationContext();
        init(appCtx);
        new Thread(() -> {
            Request req = new Request.Builder().url(CONFIG_URL).get().build();
            try (Response res = HTTP.newCall(req).execute()) {
                if (!res.isSuccessful() || res.body() == null) return;
                JSONObject json = new JSONObject(res.body().string());
                String remoteModel = json.optString("active_free_model", "").trim();
                String remoteDisplay = json.optString("display_name", "").trim();
                String remoteLangs = json.optString("languages_label", "").trim();
                SharedPreferences.Editor ed = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit();
                if (remoteModel.endsWith("-free")) {
                    activeModel = remoteModel;
                    ed.putString(KEY_MODEL, remoteModel);
                }
                if (!remoteDisplay.isEmpty()) {
                    displayName = remoteDisplay;
                    ed.putString(KEY_DISPLAY, remoteDisplay);
                }
                if (!remoteLangs.isEmpty()) {
                    languagesLabel = remoteLangs;
                    ed.putString(KEY_LANGS, remoteLangs);
                }
                ed.apply();
            } catch (Exception ignored) {}
        }, "fish-remote-config-sync").start();
    }

    public static String fetchWalletCreditBadge(String apiKey) {
        if (apiKey == null || apiKey.trim().isEmpty()) return "";
        Request req = new Request.Builder()
                .url(WALLET_URL)
                .header("Authorization", "Bearer " + apiKey.trim())
                .header("Accept", "application/json")
                .get()
                .build();
        try (Response res = HTTP.newCall(req).execute()) {
            if (!res.isSuccessful() || res.body() == null) return "";
            JSONObject obj = new JSONObject(res.body().string());
            String creditStr = obj.optString("credit", "");
            if (!creditStr.isEmpty()) {
                double val = Double.parseDouble(creditStr);
                return String.format(Locale.US, "$%.2f Safe", val);
            }
        } catch (Exception ignored) {}
        return "";
    }
}
