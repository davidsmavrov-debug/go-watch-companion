package org.gowatch.recovery;

import android.content.Context;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.json.JSONObject;

final class AppLanguage {
    private final JSONObject messages;

    AppLanguage(Context context, Locale locale) {
        String language = locale.getLanguage();
        if (language.equals("zh")) {
            language = "Hant".equals(locale.getScript()) || locale.getCountry().matches("HK|MO|TW")
                    ? "zh_tw" : "zh_cn";
        } else if (language.equals("nb")) {
            language = "no";
        }
        int id = context.getResources().getIdentifier("ui_" + language, "raw", context.getPackageName());
        JSONObject loaded = new JSONObject();
        if (id != 0) {
            try (InputStream input = context.getResources().openRawResource(id)) {
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                for (int count; (count = input.read(buffer)) != -1;) bytes.write(buffer, 0, count);
                loaded = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            } catch (java.io.IOException | org.json.JSONException problem) {
                android.util.Log.w("GoWatchLanguage", "Could not load the app translation", problem);
            }
        }
        messages = loaded;
    }

    String text(CharSequence source) {
        if (source == null) return null;
        String key = source.toString();
        return messages.optString(key, key);
    }
}
