package org.gowatch.recovery;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

final class WatchLanguage {
    static final int SET = 1, LIST = 13;
    private static final String[] CODES = (
            "0355:sq 0966:ar 0359:bg 0086:zh-Hans-CN 0852:zh-Hant-HK 0886:zh-Hant-TW "
            + "0385:hr 0420:cs 0045:da 0031:nl 0044:en-GB 0001:en-US 0358:fi 0033:fr-FR "
            + "0011:fr-CA 0049:de 0030:el 0036:hu 0062:id 0039:it 0081:ja 0855:km 0856:lo "
            + "0389:mk 0060:ms 0095:my 0047:nb 0048:pl 0351:pt-PT 0055:pt-BR 0040:ro "
            + "0007:ru 0381:sr-Latn 0421:sk 0386:sl 0034:es-ES 0054:es-419 0046:sv "
            + "9144:ta 0066:th 0090:tr 0380:uk 0084:vi 0972:he").split(" ");

    static Map<String, Locale> available(byte[] packet, int offset, int size) {
        Map<String, Locale> languages = new LinkedHashMap<>();
        if (size % 7 != 0) return languages;
        for (int index = offset; index < offset + size; index += 7) {
            String code = new String(packet, index, 7, StandardCharsets.US_ASCII);
            Locale locale = locale(code);
            if (locale != null) languages.put(code, locale);
        }
        return languages;
    }

    static Locale locale(String code) {
        for (String entry : CODES) {
            if (code.equals("*#" + entry.substring(0, 4) + "#"))
                return Locale.forLanguageTag(entry.substring(5));
        }
        return null;
    }

    static Locale defaultLocale(Locale phone) {
        String language = phone.getLanguage();
        return language.equals("ca") || language.equals("eu") ? Locale.forLanguageTag("es-ES") : phone;
    }

    static String match(Locale phone, Map<String, Locale> available) {
        String best = null;
        int bestScore = 0;
        for (Map.Entry<String, Locale> option : available.entrySet()) {
            Locale candidate = option.getValue();
            String language = phone.getLanguage();
            if (language.equals("no")) language = "nb";
            if (!language.equals(candidate.getLanguage())) continue;
            String script = phone.getScript();
            String region = phone.getCountry();
            if (language.equals("zh") && script.isEmpty() && !region.isEmpty())
                script = region.matches("TW|HK|MO") ? "Hant" : "Hans";
            if (!script.isEmpty() && !candidate.getScript().isEmpty()
                    && !script.equals(candidate.getScript())) continue;
            int score = 1;
            if (!region.isEmpty() && region.equals(candidate.getCountry())) score += 4;
            else if (language.equals("es") && region.matches("AR|BO|BR|CL|CO|CR|CU|DO|EC|GT|HN|MX|NI|PA|PE|PR|PY|SV|US|UY|VE|419")
                    && candidate.getCountry().equals("419")) score += 3;
            if (score > bestScore) {
                best = option.getKey();
                bestScore = score;
            }
        }
        return best;
    }
}
