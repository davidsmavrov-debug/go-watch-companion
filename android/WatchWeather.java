package org.gowatch.recovery;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;

final class WatchWeather {
    static final int MODULE = 96;
    static final int LOCATION = 1, CURRENT = 2, HOURLY = 3, DAILY = 4, OVERVIEW = 5, ERROR = 6;

    private WatchWeather() {}

    static JSONObject forecast(JSONObject city) throws Exception {
        return fetch("https://api.open-meteo.com/v1/forecast?latitude=" + city.getDouble("latitude")
                + "&longitude=" + city.getDouble("longitude")
                + "&timezone=auto&timeformat=unixtime&forecast_days=5"
                + "&current=temperature_2m,weather_code,is_day,pressure_msl"
                + "&hourly=temperature_2m,weather_code,is_day"
                + "&daily=weather_code,temperature_2m_min,temperature_2m_max,sunrise,sunset");
    }

    static byte[] altimeterReference(JSONObject forecast) {
        JSONObject current = forecast.optJSONObject("current");
        JSONObject units = forecast.optJSONObject("current_units");
        if (current == null || units == null || !"hPa".equals(units.optString("pressure_msl"))) return null;
        double pressure = current.optDouble("pressure_msl");
        if (!Double.isFinite(pressure) || pressure < 800 || pressure > 1100) return null;
        // The watch expects sea-level pressure in pascals as a little-endian integer.
        return buffer(4).putInt((int) Math.round(pressure * 100)).array();
    }

    private static JSONObject fetch(String endpoint) throws Exception {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(endpoint).openConnection();
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);
        connection.setInstanceFollowRedirects(false);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("Weather provider unavailable");
            try (java.io.InputStream stream = connection.getInputStream()) {
                ByteArrayOutputStream result = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                for (int count; (count = stream.read(chunk)) != -1;) {
                    if (result.size() + count > 128 * 1024) throw new IOException("Weather response too large");
                    result.write(chunk, 0, count);
                }
                return new JSONObject(result.toString("UTF-8"));
            }
        } finally {
            connection.disconnect();
        }
    }

    static byte[] encode(int command, JSONObject city, JSONObject forecast) throws Exception {
        if (command == LOCATION) {
            String name = city.getString("name");
            byte[] text = name.getBytes(StandardCharsets.UTF_8);
            while (text.length > 40) {
                name = name.substring(0, name.offsetByCodePoints(name.length(), -1));
                text = name.getBytes(StandardCharsets.UTF_8);
            }
            return buffer(text.length + 1).put((byte) text.length).put(text).array();
        }
        ZoneId zone = ZoneId.of(forecast.getString("timezone"));
        JSONObject current = forecast.getJSONObject("current");
        if (command == HOURLY) {
            JSONObject hourly = forecast.getJSONObject("hourly");
            JSONArray times = hourly.getJSONArray("time");
            List<Integer> upcoming = new ArrayList<>();
            long cutoff = current.getLong("time") / 3600 * 3600;
            for (int i = 0; i < times.length() && upcoming.size() < 12; i++) {
                if (times.getLong(i) >= cutoff) upcoming.add(i);
            }
            if (upcoming.isEmpty()) throw new IOException("No hourly forecast");
            ByteBuffer packet = buffer(4 + 6 * upcoming.size());
            packet.put((byte) upcoming.size());
            putDate(packet, at(times.getLong(upcoming.get(0)), zone).toLocalDate());
            for (int index : upcoming) {
                packet.put((byte) at(times.getLong(index), zone).getHour());
                packet.put(icon(hourly.getJSONArray("weather_code").getInt(index),
                        hourly.getJSONArray("is_day").getInt(index) == 1));
                packet.putFloat((float) hourly.getJSONArray("temperature_2m").getDouble(index));
            }
            return packet.array();
        }
        JSONObject daily = forecast.getJSONObject("daily");
        JSONArray days = daily.getJSONArray("time");
        int count = Math.min(5, days.length());
        ByteBuffer packet = buffer((command == DAILY ? 0 : 16) + (command == CURRENT ? 0 : 1 + count * 19));
        if (command != DAILY) {
            ZonedDateTime time = at(current.getLong("time"), zone);
            putDate(packet, time.toLocalDate());
            putTime(packet, time);
            boolean daylight = current.getInt("is_day") == 1;
            float celsius = (float) current.getDouble("temperature_2m");
            packet.put(icon(current.getInt("weather_code"), daylight)).put((byte) (daylight ? 1 : 0));
            packet.putFloat(celsius).putFloat(celsius * 1.8f + 32);
        }
        if (command != CURRENT) {
            packet.put((byte) count);
            for (int day = 0; day < count; day++) {
                putDate(packet, at(days.getLong(day), zone).toLocalDate());
                int code = daily.getJSONArray("weather_code").getInt(day);
                packet.put(icon(code, true)).put(icon(code, false));
                packet.putFloat((float) daily.getJSONArray("temperature_2m_min").getDouble(day));
                packet.putFloat((float) daily.getJSONArray("temperature_2m_max").getDouble(day));
                JSONArray sunrise = daily.getJSONArray("sunrise");
                JSONArray sunset = daily.getJSONArray("sunset");
                if (sunrise.isNull(day)) packet.put(new byte[3]);
                else putTime(packet, at(sunrise.getLong(day), zone));
                if (sunset.isNull(day)) packet.put(new byte[3]);
                else putTime(packet, at(sunset.getLong(day), zone));
            }
        }
        return packet.array();
    }

    private static ZonedDateTime at(long seconds, ZoneId zone) {
        return Instant.ofEpochSecond(seconds).atZone(zone);
    }

    private static ByteBuffer buffer(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static void putDate(ByteBuffer packet, LocalDate date) {
        packet.put((byte) (date.getYear() - 2000)).put((byte) date.getMonthValue()).put((byte) date.getDayOfMonth());
    }

    private static void putTime(ByteBuffer packet, ZonedDateTime time) {
        packet.put((byte) time.getHour()).put((byte) time.getMinute()).put((byte) time.getSecond());
    }

    private static byte icon(int code, boolean daylight) {
        if (code == 0) return (byte) (daylight ? 1 : 33);
        if (code <= 2) return (byte) (daylight ? 3 : 35);
        if (code == 3) return 7;
        if (code <= 48) return 11;
        if (code >= 95) return 15;
        if (code >= 85 || (code >= 71 && code <= 77)) return 22;
        if (code == 56 || code == 57 || code == 66 || code == 67) return 26;
        if (code >= 80) return 12;
        return 18;
    }
}
