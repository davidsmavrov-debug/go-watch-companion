package org.gowatch.recovery;

import android.app.Notification;
import android.content.Context;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

public final class WatchNotifications extends NotificationListenerService {
    static final int MODULE = 81, POSTED = 128, REMOVED = 129, STATUS = 131;
    static final String CHATGPT = "com.openai.chatgpt";
    static final String SETTINGS = "watch_notification_apps";
    private static final int GENERIC_ICON = 6;
    // Array positions correspond to firmware icon IDs, starting at 1.
    private static final String[] BUILTIN_PACKAGES = {
        "com.android.phone", "com.tencent.mm", "com.sina.weibo",
        "com.facebook.katana", "com.twitter.android", "com.android.email",
        "com.android.mms", null, "com.whatsapp",
        "com.vkontakte.android", "com.glavmedia.odnoklassniki", "com.kaye.vibercalls",
        "com.skype.rover", "com.google.android.talk", "com.instagram.android",
        "com.facebook.orca", "com.mobiletecnoapps.linkedintwo", "com.tencent.mobileqq",
        "com.google.android.gm", "com.gettaxi.android", "org.telegram.messenger",
        "com.joelapenna.foursquared", "com.google.android.keep", "com.endomondo.android",
        "co.vine.android", "com.google.android.apps.messaging", "jp.naver.line.android",
        "com.snapchat.android", "com.kakao.talk", "com.pinterest",
        "com.tumblr", "com.microsoft.office.lync", "com.cisco.im",
        "ch.threema.app", "com.ebay.mobile", "com.bbm",
        "de.web.mobile.android.mail", "com.moviuscorp.siwirelessvvm", null,
        "com.nhn.android.band", "com.yahoo.mobile.client.android.mail", "com.path",
        "tv.periscope.android", "com.google.android.apps.maps", "com.kakao.story",
        "com.google.android.apps.alerts", "com.waze", "com.stt.android",
        "com.phyora.apps.reddit_now", "com.venmo", "com.yahoo.mobile.client.android.flickr",
        "com.meetup", "com.aol.mobile.engadget", "com.pandora.android",
        "com.amazon.mShop.android.shopping", "com.ubercab", "com.yelp.android",
        "com.chase.sig.android", "com.infonow.bofa", "com.citi.citimobile",
        "com.wf.wellsfargomobile", "com.goodreads", null,
        "cir.ca", "com.yahoo.mobile.client.android.atom", "com.diggreader",
        "com.codelixir.newsify", "me.lyft.android", "com.google.android.youtube",
        "com.spotify.music", "com.mcdonalds.app", "com.weather.Weather",
        "com.dropbox.android", "com.groupon", "com.att.myWireless",
        "com.starbucks.mobilecard", "com.walmart.android", "com.google.android.apps.docs",
        "com.aberu.popularscience", null, "com.otrgroupinc.twentyfour",
        "com.lafitness.lafitness", "com.tencent.mobileqqi", "com.google.android.calendar",
        "com.microsoft.office.outlook",
    };

    private static final String MAPS = "com.google.android.apps.maps";
    private static WatchNotifications listener;
    private final java.util.Map<String, byte[]> forwarded = new java.util.LinkedHashMap<String, byte[]>() {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, byte[]> entry) {
            return size() > 256;
        }
    };
    private final java.util.Map<String, String> navigationMessages = new java.util.LinkedHashMap<String, String>() {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, String> entry) {
            return size() > 16;
        }
    };

    @Override public void onListenerConnected() {
        listener = this;
        reloadSelection();
    }

    private void reloadSelection() {
        forwarded.clear();
        navigationMessages.clear();
        WatchConnectionService.forwardNotification(STATUS, notificationStatus());
        WatchConnectionService.forwardNotification(REMOVED, new byte[0]);
        StatusBarNotification[] active = getActiveNotifications();
        if (active != null) for (StatusBarNotification notification : active) onNotificationPosted(notification);
    }

    @Override public void onListenerDisconnected() {
        if (listener == this) listener = null;
        forwarded.clear();
        navigationMessages.clear();
    }

    static void refreshWatch() {
        if (listener == null) return;
        WatchConnectionService.forwardNotification(STATUS, listener.notificationStatus());
        WatchConnectionService.forwardNotification(REMOVED, new byte[0]);
        for (byte[] packet : listener.forwarded.values())
            WatchConnectionService.forwardNotification(POSTED, packet);
    }

    static void selectionChanged() {
        if (listener != null) listener.reloadSelection();
    }

    private byte[] notificationStatus() {
        android.content.SharedPreferences settings = getSharedPreferences(SETTINGS, MODE_PRIVATE);
        java.util.Map<Integer, Boolean> categories = new java.util.TreeMap<>();
        for (String app : BUILTIN_PACKAGES) {
            if (app != null) addNotificationCategory(categories, settings, app);
        }
        for (String app : settings.getAll().keySet()) {
            addNotificationCategory(categories, settings, app);
        }
        android.telecom.TelecomManager phone = getSystemService(android.telecom.TelecomManager.class);
        if (phone != null && phone.getDefaultDialerPackage() != null)
            addNotificationCategory(categories, settings, phone.getDefaultDialerPackage());
        String sms = android.provider.Telephony.Sms.getDefaultSmsPackage(this);
        if (sms != null) addNotificationCategory(categories, settings, sms);
        ByteBuffer payload = ByteBuffer.allocate(3 + 2 * categories.size());
        payload.put((byte) 85).put((byte) categories.size()).put((byte) categories.size());
        categories.forEach((icon, selected) -> payload.put(icon.byteValue()).put((byte) (selected ? 1 : 0)));
        return payload.array();
    }

    private void addNotificationCategory(java.util.Map<Integer, Boolean> categories,
            android.content.SharedPreferences settings, String app) {
        int icon = builtInIcon(app);
        boolean enabled = settings.getBoolean(app, enabledByDefault(this, app));
        categories.merge(icon == 0 ? GENERIC_ICON : icon, enabled, (first, second) -> first || second);
    }

    private static boolean incomingCall(Notification note) {
        String channel = note.getChannelId();
        int callType = note.extras.getInt("android.callType", 0);
        if (callType != 0) return callType == 1;
        if (channel != null && channel.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z]", "").contains("incomingcall")) return true;
        return Notification.CATEGORY_CALL.equals(note.category) && note.fullScreenIntent != null;
    }

    @Override public void onNotificationPosted(StatusBarNotification posted) {
        String app = posted.getPackageName();
        Notification note = posted.getNotification();
        boolean phoneApp = isPhoneApp(this, app);
        String channel = note.getChannelId();
        boolean missedCall = phoneApp && (Notification.CATEGORY_MISSED_CALL.equals(note.category)
                || (channel != null && channel.toLowerCase(java.util.Locale.ROOT)
                        .replaceAll("[^a-z]", "").contains("missedcall")));
        boolean ringing = incomingCall(note);
        if (phoneApp && !missedCall && (ringing || Notification.CATEGORY_CALL.equals(note.category))) {
            android.app.Person person = note.extras.getParcelable(Notification.EXTRA_CALL_PERSON);
            if (person == null) {
                java.util.ArrayList<android.app.Person> people = note.extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST);
                if (people != null && !people.isEmpty()) person = people.get(0);
            }
            CharSequence title = note.extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence caller = person == null || android.text.TextUtils.isEmpty(person.getName()) ? title : person.getName();
            String number = person != null && person.getUri() != null && person.getUri().startsWith("tel:")
                    ? android.net.Uri.parse(person.getUri()).getSchemeSpecificPart() : null;
            if (number == null && caller != null && caller.toString().matches("[+0-9(). -]{3,30}"))
                number = caller.toString();
            String contact = WatchConnectionService.contactName(this, number);
            if (contact != null) caller = contact;
            else if (android.text.TextUtils.isEmpty(caller) && number != null) caller = number;
            if (caller != null && "Incoming call".equalsIgnoreCase(caller.toString().trim())) caller = null;
            android.util.Log.d("GoWatchCalls", "Incoming notification from " + app
                    + ", caller label present: " + (caller != null && caller.length() > 0));
            WatchConnectionService.reportCaller(posted.getKey(), caller == null ? "" : caller.toString(), ringing);
            return;
        }
        if (app.equals(getPackageName()) || !getSharedPreferences(SETTINGS, MODE_PRIVATE)
                .getBoolean(app, enabledByDefault(this, app))) return;
        boolean navigation = MAPS.equals(app) && (Notification.CATEGORY_NAVIGATION.equals(note.category)
                || (note.flags & Notification.FLAG_ONGOING_EVENT) != 0);
        if ((note.flags & Notification.FLAG_GROUP_SUMMARY) != 0
                || (!navigation && !missedCall && (note.flags & Notification.FLAG_ONGOING_EVENT) != 0)) return;
        CharSequence title = note.extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = note.extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (android.text.TextUtils.isEmpty(text)) text = note.extras.getCharSequence(Notification.EXTRA_TEXT);
        if (navigation && text == null) text = note.extras.getCharSequence(Notification.EXTRA_SUB_TEXT);
        if (missedCall && title == null) title = "Missed call";
        if (title == null && text == null) return;
        if (navigation) {
            String message = String.valueOf(title) + "\n" + text;
            if (message.equals(navigationMessages.put(posted.getKey(), message))) return;
        }
        byte[] packet = encode(missedCall ? "com.android.phone" : app, appLabel(this, app), title, text, posted.getPostTime());
        byte[] previous = forwarded.put(posted.getKey(), packet);
        if (java.util.Arrays.equals(previous, packet)) return;
        if (previous != null) WatchConnectionService.forwardNotification(REMOVED, previous);
        WatchConnectionService.forwardNotification(POSTED, packet);
    }

    @Override public void onNotificationRemoved(StatusBarNotification posted) {
        if (incomingCall(posted.getNotification())
                && isPhoneApp(this, posted.getPackageName())) WatchConnectionService.removeCaller(posted.getKey());
        if (MAPS.equals(posted.getPackageName())) navigationMessages.remove(posted.getKey());
        byte[] packet = forwarded.remove(posted.getKey());
        if (packet != null) WatchConnectionService.forwardNotification(REMOVED, forwarded.isEmpty() ? new byte[0] : packet);
    }
    static String appLabel(Context context, String app) {
        if (CHATGPT.equals(app)) return "ChatGPT";
        android.content.pm.PackageManager manager = context.getPackageManager();
        try {
            return manager.getApplicationLabel(manager.getApplicationInfo(app, 0)).toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException unavailable) {
            return app;
        }
    }

    private static boolean isPhoneApp(Context context, String app) {
        android.telecom.TelecomManager phone = context.getSystemService(android.telecom.TelecomManager.class);
        return builtInIcon(app) == 1 || (phone != null
                && (app.equals(phone.getDefaultDialerPackage()) || app.equals(phone.getSystemDialerPackage())));
    }

    static boolean enabledByDefault(Context context, String app) {
        if (isPhoneApp(context, app)) return true;
        if (app.equals(android.provider.Telephony.Sms.getDefaultSmsPackage(context))
                || app.equals("com.samsung.android.messaging") || app.equals("com.android.mms")) return true;
        if (builtInIcon(app) == 0) return false;
        return app.startsWith("com.google.android.") || app.equals("com.android.email")
                || app.equals("com.facebook.katana") || app.equals("com.facebook.orca")
                || app.equals("com.whatsapp") || app.equals("com.whatsapp.w4b")
                || app.equals("com.linkedin.android") || app.equals("com.mobiletecnoapps.linkedintwo");
    }

    private static int builtInIcon(String app) {
        switch (app) {
            case "com.samsung.android.dialer":
            case "com.samsung.android.incallui":
            case "com.android.incallui":
            case "com.google.android.dialer":
            case "com.android.dialer":
            case "com.android.server.telecom": return 1;
            case "com.samsung.android.messaging": return 7;
            case "com.linkedin.android": return 17;
            case "com.whatsapp.w4b": return 9;
            case "com.viber.voip": return 12;
            case "com.google.android.email": return 6;
            default:
                for (int index = 0; index < BUILTIN_PACKAGES.length; index++) {
                    if (app.equals(BUILTIN_PACKAGES[index])) return index + 1;
                }
                return 0;
        }
    }

    private static byte[] encode(String app, String name, CharSequence title, CharSequence text, long timestamp) {
        int builtIn = builtInIcon(app);
        int icon = builtIn == 0 ? GENERIC_ICON : builtIn;
        if (builtIn == 0 && android.text.TextUtils.isEmpty(text) && !android.text.TextUtils.isEmpty(title)) {
            text = title;
            title = null;
        }
        String heading = title == null || title.length() == 0 ? name
                : builtIn == 0 ? name + " · " + title : title.toString();
        byte[] header = utf8(heading, 45);
        byte[] body = utf8(text == null ? "" : text.toString(), 95);
        ZonedDateTime date = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault());
        return ByteBuffer.allocate(14 + header.length + body.length).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte) 1).put((byte) icon).putShort((short) 0).put((byte) 6)
                .put((byte) (date.getYear() - 2000)).put((byte) date.getMonthValue()).put((byte) date.getDayOfMonth())
                .put((byte) date.getHour()).put((byte) date.getMinute()).put((byte) date.getSecond())
                .put((byte) header.length).put(header).putShort((short) body.length).put(body).array();
    }

    private static byte[] utf8(String text, int limit) {
        int end = 0;
        int length = 0;
        while (end < text.length()) {
            int codePoint = text.codePointAt(end);
            length += codePoint < 128 ? 1 : codePoint < 2048 ? 2 : codePoint < 65536 ? 3 : 4;
            if (length > limit) break;
            end += Character.charCount(codePoint);
        }
        return text.substring(0, end).getBytes(StandardCharsets.UTF_8);
    }
}
