package org.gowatch.recovery;

import android.Manifest;
import android.app.Activity;
import android.graphics.Bitmap;
import android.widget.ImageView;
import android.bluetooth.*;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.Build;
import android.os.Bundle;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.widget.EditText;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.ScrollView;
import android.os.Handler;
import android.os.Looper;
import java.util.UUID;

public final class MainActivity extends Activity {
    private static final UUID BATTERY = uuid("180f");
    private static final UUID LEVEL = uuid("2a19");
    private static final UUID HEART = uuid("180d");
    private static final UUID MEASUREMENT = uuid("2a37");
    private static final UUID CLIENT_CONFIG = uuid("2902");

    static final UUID WATCH_SERVICE = UUID.fromString("bfcce9a0-e479-11e3-ac10-0800200c9a66");
    static final UUID WATCH_WRITE = UUID.fromString("bfcce9a1-e479-11e3-ac10-0800200c9a66");
    static final UUID WATCH_NOTIFY = UUID.fromString("bfcce9a2-e479-11e3-ac10-0800200c9a66");
    private static final int PROTOCOL_MODULE = 64;
    private static final int PROTOCOL_VERSION_COMMAND = 2;
    private static final int PAIRING_MODULE = 86;
    private static final int PAIR_COMMAND = 1;
    private static final int RESUME_COMMAND = 2;
    private static final int SETTINGS_MODULE = 87;
    private static final int SCREEN_TIMEOUT_COMMAND = 12;
    private static final int GOALS_COMMAND = 10;
    private static final String QUEUED_GOALS = "queuedWatchGoals";
    private static final int BATTERY_COMMAND = 8;
    private static final int CLOCK_COMMAND = 4;
    private static final int ACTIVITY_MODULE = 77;
    private static final java.time.Instant WATCH_EPOCH = java.time.Instant.parse("2000-01-01T00:00:00Z");
    private static final int HISTORY_DAYS = 31;
    private static final int STEP_SUMMARY = 1;
    private static final int LIVE_ACTIVITY = 2;
    private static final int START_ACTIVITY_SYNC = 3;
    private static final int BEGIN_ACTIVITY_HISTORY = 32;
    private static final int ACTIVITY_HISTORY_PAGE = 33;
    private static final int END_ACTIVITY_HISTORY = 34;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean connectRequested = true;
    private boolean visible;
    private boolean askedBluetooth;
    private boolean bound;
    private WatchConnectionService.ConnectionBinder watchService;
    private TextView watchLanguageStatus;
    private Button chooseWatchLanguage;
    private Button screenTimeout;
    private boolean waitingForScreenTimeoutReply;
    private AppLanguage appLanguage;
    private static final int WATCH_FACE = 152, WATCH_FACE_LIST = 153, FACE_IMAGE_DATA = 145, FACE_IMAGE_END = 146;
    private TextView watchFaceStatus;
    private LinearLayout watchFaceChoices;
    private static final int PICK_FACE_BACKGROUND = 40, PERSONAL_FACE_ARTWORK = 1500;
    private static final String PERSONAL_FACE_FILE = "personal-watch-background.png";
    private int activeFaceId = -1;
    private Button customFaceBackground;
    private byte[] faceImage;
    private boolean sendingSolidFace;
    private final java.util.Map<Integer, byte[]> watchFaceSettings = new java.util.TreeMap<>();
    private byte[] requestedWatchFace;
    private int requestedFaceArtwork;
    private int faceImageOffset;
    private java.util.function.Consumer<Boolean> accessoryResult;
    private java.util.Locale displayLocale;
    private java.util.Map<String, java.util.Locale> watchLanguages = java.util.Collections.emptyMap();

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            watchService = (WatchConnectionService.ConnectionBinder) binder;
            watchService.observe(MainActivity.this::onWatchLink, callback,
                    (command, payload) -> queueAccessoryReply(WatchNotifications.MODULE, command, payload),
                    (command, payload) -> queueAccessoryReply(WatchConnectionService.CALL_MODULE, command, payload));
            if (visible) stopPhoneFinder();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            watchService = null;
            onWatchLink(null, false);
        }
    };

    private BluetoothGatt gatt;
    private TextView services;
    private String batteryDiagnostic = "unavailable";
    private Button showServices;
    private TextView status, stepGoal, watchBattery;
    private boolean batteryRequestPending;
    private int batterySequence;
    private boolean protocolPending;
    private boolean protocolConfirmed;
    private boolean automaticPairingAttempted;
    private boolean automaticClockAttempted;
    private final Runnable automaticClockSync = () -> requestClockSync();
    private boolean pairingPending;
    private boolean clockPending;
    private Button syncClock;
    private TextView clockStatus;
    private final Runnable clockTimeout = () -> finishClock("The watch did not confirm the time.");
    private boolean resumePending;
    private boolean pairedThisConnection;
    private boolean pairSelectedWatch;
    private final Runnable sendBatteryAfterNegotiation = () -> {
        if (batteryRequestPending && gatt != null) {
            protocolPending = false;
            String identity = getPreferences(MODE_PRIVATE).getString("localWatchIdentity", null);
            if (pairSelectedWatch && !pairedThisConnection && !automaticPairingAttempted) {
                automaticPairingAttempted = true;
                finishWatchBattery("Pair on your watch to read its battery.");
                requestWatchPairing();
            } else if (identity != null && !pairedThisConnection) {
                byte[] payload = new byte[33];
                byte[] id = identity.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                System.arraycopy(id, 0, payload, 0, id.length);
                payload[32] = 1;
                resumePending = true;
                sendWatchRequest(gatt, PAIRING_MODULE, RESUME_COMMAND, payload);
            } else if (pairedThisConnection) {
                sendWatchRequest(gatt, SETTINGS_MODULE, BATTERY_COMMAND, new byte[0]);
            } else if (protocolConfirmed && identity == null && !automaticPairingAttempted) {
                automaticPairingAttempted = true;
                finishWatchBattery("Pair on your watch to read its battery.");
                requestWatchPairing();
            } else {
                finishWatchBattery("Pair on your watch to read its battery.");
            }
        }
    };
    private byte[] batteryPacket = new byte[0];
    private final Runnable batteryTimeout = () -> {
        android.util.Log.i("GoWatchBattery", "Battery read timed out");
        finishWatchBattery(pairingPending ? "Pairing timed out" : "Watch battery unavailable");
    };
    private MeterView pulseMeter, stepMeter;
    private TextView stepsStatus, liveStepsStatus, savedHeart;
    private long savedHeartSeconds = -1;
    private int savedHeartBpm;
    private boolean stepsPending;
    private boolean weatherSending;
    private boolean cameraSending;
    private final java.util.ArrayDeque<java.util.function.Consumer<BluetoothGatt>> cameraReplies = new java.util.ArrayDeque<>();
    private String sendingGoals;
    private final Runnable retryGoals = () -> requestGoalSync();
    private final Runnable goalsTimeout = () -> finishGoalSync(false);
    private boolean historyPending;
    private final java.util.Map<Long, Integer> dailySegments = new java.util.HashMap<>();
    private final java.util.Map<Long, Integer> dailyCalorieSegments = new java.util.HashMap<>();
    private final java.util.Map<Long, Float> dailyDistanceSegments = new java.util.HashMap<>();
    private final java.util.Map<Long, Integer> dailyActiveSegments = new java.util.HashMap<>();
    private long lastCalorieSummaryAt = -1;
    private long lastDistanceSummaryAt = -1;
    private long lastActiveSummaryAt = -1;
    private final Runnable historyTimeout = () -> endHistory(false);
    private final Runnable stepsTimeout = () -> {
        String today = java.time.LocalDate.now().toString();
        finishSteps(today.equals(getPreferences(MODE_PRIVATE).getString("stepDate", ""))
                ? "Steps from records this app has synced." : "Daily steps unavailable. Live activity appears when received.");
    };
    private final Runnable startLiveSteps = () -> {
        if (gatt != null && pairedThisConnection && !clockPending && !batteryRequestPending
                && sendingGoals == null && !weatherSending && !cameraSending && cameraReplies.isEmpty()) {
            stepsPending = true;
            main.postDelayed(stepsTimeout, 8500);
            sendWatchRequest(gatt, ACTIVITY_MODULE, START_ACTIVITY_SYNC, new byte[]{1});
        }
    };
    private final Runnable automaticStepSync = () -> requestSteps();
    private final Runnable refreshWatchHistory = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            requestSteps();
            main.postDelayed(this, 10000);
        }
    };
    private BatteryBars batteryBars;
    private Button connect, refresh, pairWatch;

    private static UUID uuid(String value) {
        return UUID.fromString("0000" + value + "-0000-1000-8000-00805f9b34fb");
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        java.util.Locale selected = WatchLanguage.locale(
                getPreferences(MODE_PRIVATE).getString("manualWatchLanguage", ""));
        if (selected == null) selected = WatchLanguage.defaultLocale(android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0));
        displayLocale = selected;
        appLanguage = new AppLanguage(this, selected);
        LinearLayout shell = column();
        shell.setLayoutDirection(android.text.TextUtils.getLayoutDirectionFromLocale(selected));
        shell.setBackgroundColor(0xfff4f8fb);
        shell.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        setContentView(shell);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(10), dp(20), dp(10));
        header.addView(watchMark(), new LinearLayout.LayoutParams(dp(44), dp(52)));
        TextView title = new TextView(this);
        title.setText(tr("GO Watch Companion"));
        title.setTextColor(0xff133049);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(dp(12), 0, 0, 0);
        header.addView(title);
        shell.addView(header);

        LinearLayout navigation = new LinearLayout(this);
        navigation.setPadding(dp(8), 0, dp(8), 0);
        shell.addView(navigation);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        shell.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout body = column();
        body.setPadding(dp(20), dp(16), dp(20), dp(24));
        scroll.addView(body);
        LinearLayout activity = column();
        LinearLayout timeline = column();
        LinearLayout help = column();
        LinearLayout layout = column();
        LinearLayout controls = column();
        LinearLayout faces = column();
        body.addView(activity);
        body.addView(timeline);
        body.addView(layout);
        body.addView(faces);
        body.addView(help);
        bindNavigation(navigation, scroll, new LinearLayout[]{activity, timeline, layout, faces, help});
        addEmotionPulse(activity);
        section(faces, "Dials");
        watchFaceStatus = label(faces, "Connect your watch first.", 14);
        watchFaceChoices = column();
        faces.addView(watchFaceChoices);
        customFaceBackground = new Button(this);
        customFaceBackground.setAllCaps(false);
        customFaceBackground.setText(tr("Custom background"));
        customFaceBackground.setEnabled(false);
        customFaceBackground.setOnClickListener(v -> {
            if (activeCustomFace() == null) return;
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
            try {
                startActivityForResult(picker, PICK_FACE_BACKGROUND);
            } catch (android.content.ActivityNotFoundException unavailable) {
                showBackgroundImageError();
            }
        });
        faces.addView(customFaceBackground);

        section(activity, "Today");
        LinearLayout goalsPanel = card(activity, Color.WHITE);
        section(goalsPanel, "Daily goals");
        dailyGoalsMeter = new MeterView(false, "of daily goals", 0xff32834b, 0xffdbefde,
                () -> 100, value -> value + "%");
        goalsPanel.addView(dailyGoalsMeter, new LinearLayout.LayoutParams(-1, dp(194)));
        LinearLayout hero = card(activity, Color.WHITE);
        section(hero, "Steps");
        stepMeter = new MeterView(false);
        hero.addView(stepMeter, new LinearLayout.LayoutParams(-1, dp(194)));
        addHourlyChart(hero, 0, "Steps", 0xff08769d);
        stepGoal = label(hero, "", 14);
        stepGoal.setGravity(android.view.Gravity.CENTER);
        updateGoalDisplay();
        stepsStatus = label(hero, "Connect your watch to sync steps.", 14);
        Button goal = new Button(this);
        goal.setText(tr("Edit daily step goal"));
        goal.setAllCaps(false);
        goal.setOnClickListener(v -> editGoal());
        hero.addView(goal);
        liveStepsStatus = label(hero, "", 14);
        showSteps();

        caloriesPanel(activity);
        distancePanel(activity);
        activeTimePanel(activity);
        sleepPanel(activity);

        LinearLayout health = card(activity, Color.WHITE);
        section(health, "Heart rate");
        pulseMeter = new MeterView(true);
        health.addView(pulseMeter, new LinearLayout.LayoutParams(-1, dp(194)));
        savedHeart = label(health, "No saved watch measurement yet.", 14);
        savedHeart.setGravity(android.view.Gravity.CENTER);
        showSavedHeart();
        addHistoryViews(timeline);

        LinearLayout device = card(layout, 0xffdff6ff);
        LinearLayout deviceHeader = new LinearLayout(this);
        deviceHeader.setGravity(android.view.Gravity.CENTER_VERTICAL);
        deviceHeader.addView(watchMark(), new LinearLayout.LayoutParams(dp(68), dp(80)));
        LinearLayout deviceText = column();
        deviceText.setPadding(dp(12), 0, 0, 0);
        deviceHeader.addView(deviceText, new LinearLayout.LayoutParams(0, -2, 1));
        label(deviceText, "Your watch", 22).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        status = label(deviceText, "Pair your watch in Android first.", 14);
        watchBattery = label(deviceText, lastBatteryText(), 14);
        batteryBars = new BatteryBars();
        deviceText.addView(batteryBars, new LinearLayout.LayoutParams(dp(68), dp(14)));
        batteryBars.update(storedBatteryLevel());
        device.addView(deviceHeader);
        connect = new Button(this);
        connect.setText(tr("Connect"));
        connect.setOnClickListener(v -> {
            if (bound) {
                connectRequested = false;
                detachWatchService();
                stopService(new Intent(this, WatchConnectionService.class));
                disconnect("Disconnected");
            } else {
                connectRequested = true;
                askedBluetooth = false;
                askedWatchScan = false;
                connectWatch();
            }
        });
        device.addView(connect);
        Button addWatch = new Button(this);
        addWatch.setAllCaps(false);
        addWatch.setText(tr("Add another watch"));
        addWatch.setOnClickListener(v -> {
            choosingAnotherWatch = true;
            connectRequested = true;
            askedBluetooth = false;
            askedWatchScan = false;
            connectWatch();
        });
        device.addView(addWatch);
        pairWatch = new Button(this);
        pairWatch.setText(tr("Pair on watch"));
        pairWatch.setAllCaps(false);
        pairWatch.setEnabled(false);
        pairWatch.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle(tr("Pair this app with your watch"))
                .setMessage(tr("This may replace the pairing used by your other watch app. Approve the request on your watch when it appears."))
                .setNegativeButton(tr("Cancel"), null)
                .setPositiveButton(tr("Request pairing"), (dialog, which) -> requestWatchPairing())
                .show());
        device.addView(pairWatch);
        refresh = new Button(this);
        refresh.setText(tr("Refresh battery diagnostic"));
        refresh.setAllCaps(false);
        refresh.setEnabled(false);
        refresh.setOnClickListener(v -> {
            if (gatt != null) readBattery(gatt);
        });
        device.addView(refresh);
        layout.addView(controls);
        section(controls, "Watch features");
        LinearLayout clockCard = card(controls, Color.WHITE);
        label(clockCard, "Clock", 17).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        clockStatus = label(clockCard, lastClockSyncText(), 14);
        syncClock = new Button(this);
        syncClock.setText(tr("Sync time from phone"));
        syncClock.setAllCaps(false);
        syncClock.setEnabled(false);
        syncClock.setOnClickListener(v -> requestClockSync());
        clockCard.addView(syncClock);
        addAlarmControls(controls);
        LinearLayout displayCard = card(controls, Color.WHITE);
        screenTimeout = new Button(this);
        screenTimeout.setText(tr("Screen timeout"));
        screenTimeout.setAllCaps(false);
        screenTimeout.setEnabled(false);
        screenTimeout.setOnClickListener(v -> chooseScreenTimeout());
        displayCard.addView(screenTimeout);
        LinearLayout languageCard = card(controls, Color.WHITE);
        section(languageCard, "Language");
        watchLanguageStatus = label(languageCard, "Connect the watch to read its languages.", 14);
        chooseWatchLanguage = new Button(this);
        chooseWatchLanguage.setText(tr("Choose language"));
        chooseWatchLanguage.setAllCaps(false);
        chooseWatchLanguage.setVisibility(View.GONE);
        chooseWatchLanguage.setOnClickListener(v -> chooseWatchLanguage());
        languageCard.addView(chooseWatchLanguage);
        addWeatherControls(controls);
        addNotificationControls(controls);
        LinearLayout permissions = card(controls, Color.WHITE);
        section(permissions, "Permissions");
        Button permissionSetup = new Button(this);
        permissionSetup.setAllCaps(false);
        permissionSetup.setText(tr("Set up phone permissions"));
        permissionSetup.setOnClickListener(v -> requestWatchPermissions());
        permissions.addView(permissionSetup);
        addCameraControls(controls);
        helpCard(controls, "Playback controls", "Use Music on the watch to control the active player on your phone.");
        LinearLayout finder = card(controls, Color.WHITE);
        section(finder, "Find My Phone");
        Button stopFinder = new Button(this);
        stopFinder.setAllCaps(false);
        stopFinder.setText(tr("Stop phone vibration"));
        stopFinder.setOnClickListener(v -> stopPhoneFinder());
        finder.addView(stopFinder);
        findWatchButton = new Button(this);
        findWatchButton.setAllCaps(false);
        findWatchButton.setText(tr("Find my watch"));
        findWatchButton.setOnClickListener(v -> toggleFindWatch());
        finder.addView(findWatchButton);
        section(layout, "Bluetooth diagnostics");
        showServices = new Button(this);
        showServices.setText(tr("Show Bluetooth services"));
        showServices.setEnabled(false);
        layout.addView(showServices);
        services = label(layout, "", 14);
        services.setTextIsSelectable(true);
        services.setVisibility(TextView.GONE);
        showServices.setOnClickListener(v -> {
            boolean show = services.getVisibility() != TextView.VISIBLE;
            services.setVisibility(show ? TextView.VISIBLE : TextView.GONE);
            showServices.setText(tr(show ? "Hide Bluetooth services" : "Show Bluetooth services"));
        });
        Button resetWatch = new Button(this);
        resetWatch.setAllCaps(false);
        resetWatch.setText("Factory reset watch");
        resetWatch.setOnClickListener(v -> confirmFactoryReset());
        layout.addView(resetWatch);
        section(help, "Help");
        helpCard(help, "Pairing and connection",
                "Pair the watch in Android Bluetooth settings, then open the companion app. "
                        + "If the watch asks for approval, swipe the green button left. "
                        + "To try again, open Watch and tap Pair on watch.");
        helpCard(help, "Troubleshooting",
                "Wake the watch and keep it near the phone. Check that Bluetooth is on and Nearby devices access is allowed. "
                        + "If another companion is connected, disconnect it before trying again.");
        addAbout(help);
        int section = state == null ? 0 : state.getInt("selectedSectionWithoutProfile", 0);
        navigation.getChildAt(section).performClick();
    }

    private int selectedSection;

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("selectedSectionWithoutProfile", selectedSection);
    }

    private void bindNavigation(LinearLayout navigation, ScrollView scroll, LinearLayout[] panels) {
        navigation.setGravity(android.view.Gravity.CENTER_VERTICAL);
        String[] names = {"Home", "Timeline", "Watch", "Dials", "Help"};
        for (int index = 0; index < names.length; index++) {
            Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
            button.setText(tr(names[index]));
            button.setAllCaps(false);
            button.setSingleLine(false);
            button.setEllipsize(null);
            button.setMinHeight(dp(48));
            button.setPadding(dp(2), dp(6), dp(2), dp(6));
            navigation.addView(button, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            final int section = index;
            button.setOnClickListener(v -> {
                selectedSection = section;
                for (int entry = 0; entry < panels.length; entry++) {
                    boolean active = entry == section;
                    panels[entry].setVisibility(active ? View.VISIBLE : View.GONE);
                    Button tab = (Button) navigation.getChildAt(entry);
                    tab.setSelected(active);
                    tab.setTextColor(active ? 0xff123049 : 0xff294b63);
                    tab.setBackgroundColor(active ? 0xffb9ecfb : Color.TRANSPARENT);
                }
                scroll.scrollTo(0, 0);
            });
        }
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void section(LinearLayout layout, String text) {
        TextView heading = label(layout, text, 18);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setTextColor(0xff17658b);
        heading.setPadding(0, dp(12), 0, dp(8));
        heading.setAccessibilityHeading(true);
    }

    private final class MeterView extends View {
        private final boolean pulse;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String caption;
        private final int accent, track;
        private final java.util.function.IntSupplier goal;
        private final java.util.function.IntFunction<String> formatValue;
        private int value;

        MeterView(boolean pulse) {
            this(pulse, pulse ? "bpm" : "steps synced today",
                    pulse ? 0xffad3567 : 0xff08769d, pulse ? 0xfff4dce7 : 0xffcbeaf5);
            update(pulse ? 0 : -1);
        }

        MeterView(boolean pulse, String caption, int accent, int track) {
            this(pulse, caption, accent, track, MainActivity.this::dailyStepGoal);
        }

        MeterView(boolean pulse, String caption, int accent, int track, java.util.function.IntSupplier goal) {
            this(pulse, caption, accent, track, goal, MainActivity::formatSteps);
        }

        MeterView(boolean pulse, String caption, int accent, int track, java.util.function.IntSupplier goal,
                  java.util.function.IntFunction<String> formatValue) {
            super(MainActivity.this);
            this.pulse = pulse;
            this.caption = caption;
            this.accent = accent;
            this.track = track;
            this.goal = goal;
            this.formatValue = formatValue;
            value = -1;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        }

        void update(int value) {
            this.value = value;
            if (pulse) {
                setContentDescription(value > 0 ? value + " beats per minute, saved watch measurement" : "No saved watch measurement");
            } else {
                setContentDescription(value < 0 ? caption + " unavailable" : formatValue.apply(value) + " " + caption);
            }
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f;
            float y = getHeight() / 2f;
            float radius = Math.min(x, y) - dp(14);
            if (radius <= 0) return;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(12));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(track);
            canvas.drawArc(x-radius, y-radius, x+radius, y+radius, 145, 250, false, paint);
            if (pulse) {
                drawPulseScale(canvas, x, y, radius);
            } else if (value > 0) {
                float position = Math.min(1, value / (float) goal.getAsInt());
                paint.setColor(accent);
                canvas.drawArc(x-radius, y-radius, x+radius, y+radius, 145, 250 * position, false, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            paint.setColor(accent);
            paint.setTextSize(Math.min(dp(42), radius * 0.78f));
            canvas.drawText(pulse ? (value > 0 ? Integer.toString(value) : "—")
                    : (value >= 0 ? formatValue.apply(value) : "—"), x, y + dp(10), paint);
            paint.setTextSize(dp(13));
            paint.setColor(0xff415b6e);
            while (paint.measureText(caption) > getWidth() - dp(8) && paint.getTextSize() > dp(9)) {
                paint.setTextSize(paint.getTextSize() - dp(1));
            }
            canvas.drawText(caption, x, y + dp(33), paint);
        }

        private void drawPulseScale(Canvas canvas, float x, float y, float radius) {
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.DEFAULT);
            paint.setTextSize(dp(10));
            paint.setColor(0xff526476);
            for (int bpm = 0; bpm <= 200; bpm += 20) {
                double angle = Math.toRadians(145 + 250 * bpm / 200f);
                float dx = (float) Math.cos(angle);
                float dy = (float) Math.sin(angle);
                canvas.drawCircle(x + radius * dx, y + radius * dy, dp(1), paint);
                float labelRadius = radius - dp(16);
                canvas.drawText(Integer.toString(bpm), x + labelRadius * dx,
                        y + labelRadius * dy - (paint.ascent() + paint.descent()) / 2, paint);
            }
            if (value <= 0) return;
            double angle = Math.toRadians(145 + 250 * Math.min(value, 200) / 200f);
            float markerX = x + radius * (float) Math.cos(angle);
            float markerY = y + radius * (float) Math.sin(angle);
            paint.setColor(Color.WHITE);
            canvas.drawCircle(markerX, markerY, dp(8), paint);
            paint.setColor(accent);
            canvas.drawCircle(markerX, markerY, dp(6), paint);
        }
    }

    private LinearLayout card(LinearLayout parent, int color) {
        LinearLayout layout = column();
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(16));
        background.setStroke(dp(1), 0xffdce8f1);
        layout.setBackground(background);
        layout.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(10);
        parent.addView(layout, params);
        return layout;
    }

    private String formatGoalDuration(double hours) {
        long minutes = Math.round(hours * 60);
        return String.format(java.util.Locale.ROOT, "%d:%02d", minutes / 60, minutes % 60);
    }

    private int dailyStepGoal() {
        return getPreferences(MODE_PRIVATE).getInt("dailyStepGoal", 6000);
    }

    private void updateGoalDisplay() {
        String status = getPreferences(MODE_PRIVATE).contains(QUEUED_GOALS) ? "\nWaiting to sync to watch" : "";
        stepGoal.setText(tr(getStringGoal(dailyStepGoal()) + status));
        stepMeter.invalidate();
        if (calorieMeter != null) {
            calorieGoalLabel.setText(tr(tr("Daily goal: ") + formatSteps(dailyCalorieGoal()) + " kcal" + status));
            calorieMeter.invalidate();
        }
        if (distanceMeter != null) {
            distanceGoalLabel.setText(tr(tr("Daily goal: ") + formatDistance(dailyDistanceGoalMeters()) + " km" + status));
            distanceMeter.invalidate();
        }
        if (activeTimeMeter != null) {
            activeTimeGoalLabel.setText(tr(tr("Daily goal: ") + formatActiveSeconds(activeTimeGoalSeconds()) + status));
            activeTimeMeter.invalidate();
        }
        showDailyGoals();
    }

    private void showDailyGoals() {
        android.content.SharedPreferences settings = getPreferences(MODE_PRIVATE);
        String today = java.time.LocalDate.now().toString();
        int steps = today.equals(settings.getString("stepDate", "")) ? settings.getInt("todayStepTotal", -1) : -1;
        int calories = today.equals(settings.getString("calorieDate", "")) ? settings.getInt("todayCaloriesKcal", -1) : -1;
        int meters = today.equals(settings.getString("distanceDate", "")) ? settings.getInt("todayDistanceMeters", -1) : -1;
        int seconds = today.equals(settings.getString("activeTimeDate", "")) ? settings.getInt("todayActiveSeconds", -1) : -1;
        if (steps < 0 || calories < 0 || meters < 0 || seconds < 0) {
            dailyGoalsMeter.update(-1);
            return;
        }
        double progress = goalFraction(steps, dailyStepGoal()) + goalFraction(calories, dailyCalorieGoal())
                + goalFraction(meters, dailyDistanceGoalMeters()) + goalFraction(seconds, activeTimeGoalSeconds());
        dailyGoalsMeter.update((int) Math.round(progress * 25));
    }

    private double goalFraction(int value, int goal) {
        return Math.min(1.0, value / (double) Math.max(1, goal));
    }

    private String getStringGoal(int goal) {
        return tr("Daily goal: ") + formatSteps(goal) + " " + tr("Steps").toLowerCase(displayLocale);
    }

    private MeterView calorieMeter;
    private TextView calorieGoalLabel;
    private MeterView distanceMeter;
    private TextView distanceGoalLabel;
    private MeterView activeTimeMeter;
    private TextView activeTimeGoalLabel;
    private final HourlyChart[] hourlyCharts = new HourlyChart[4];
    private final java.util.Map<Long, long[]> chartSegments = new java.util.HashMap<>();
    private MeterView dailyGoalsMeter, sleepMeter;
    private SleepChart sleepChart;
    private byte[] sleepStates = new byte[0];
    private long sleepStart;

    private void addHourlyChart(LinearLayout panel, int metric, String name, int color) {
        HourlyChart chart = new HourlyChart(name, color);
        hourlyCharts[metric] = chart;
        panel.addView(chart, new LinearLayout.LayoutParams(-1, dp(68)));
    }

    private void sleepPanel(LinearLayout parent) {
        LinearLayout panel = card(parent, Color.WHITE);
        section(panel, "Sleep");
        sleepMeter = new MeterView(false, "asleep", 0xff7944ac, 0xffeddeff,
                () -> sleepStates.length, this::formatActiveSeconds);
        sleepMeter.update(-1);
        panel.addView(sleepMeter, new LinearLayout.LayoutParams(-1, dp(194)));
        sleepChart = new SleepChart();
        panel.addView(sleepChart, new LinearLayout.LayoutParams(-1, dp(68)));
        TextView legend = label(panel, "Deep sleep · Light sleep · Awake", 13);
        legend.setGravity(android.view.Gravity.CENTER);
    }

    private void drawTimeAxis(Canvas canvas, Paint paint, int width, int height, String[] labels) {
        paint.setColor(0xff415b6e);
        paint.setTextSize(dp(12));
        for (int i = 0; i < labels.length; i++) {
            float spacing = (width - dp(24)) / (float) (labels.length - 1);
            float center = dp(12) + i * spacing;
            float x = Math.max(0, Math.min(width - paint.measureText(labels[i]),
                    center - paint.measureText(labels[i]) / 2));
            canvas.drawText(labels[i], x, height - dp(4), paint);
        }
    }

    private final class HourlyChart extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String name;
        private final int color;
        private double[] values = new double[24];

        HourlyChart(String name, int color) {
            super(MainActivity.this);
            this.name = name;
            this.color = color;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            update(values);
        }

        void update(double[] values) {
            this.values = values;
            StringBuilder hours = new StringBuilder();
            for (int hour = 0; hour < values.length; hour++) {
                if (values[hour] > 0) {
                    if (hours.length() > 0) hours.append(", ");
                    hours.append(String.format(java.util.Locale.ROOT, "%02d:00", hour));
                }
            }
            setContentDescription(name + (hours.length() == 0 ? ", no hourly activity recorded" : ", activity at " + hours));
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            int baseline = getHeight() - dp(22);
            float cell = (getWidth() - dp(24)) / 24f;
            if (baseline <= 0 || cell <= 0) return;
            paint.setColor(0xffdce8f1);
            canvas.drawRect(dp(12), baseline - dp(1), getWidth() - dp(12), baseline, paint);
            double peak = 0;
            for (double value : values) peak = Math.max(peak, value);
            paint.setColor(color);
            for (int i = 0; i < values.length; i++) {
                if (values[i] <= 0) continue;
                float left = dp(12) + (i + 0.15f) * cell;
                float height = (float) (values[i] / peak) * (baseline - dp(4));
                canvas.drawRect(left, baseline - Math.max(dp(2), height), left + cell * 0.7f, baseline, paint);
            }
            drawTimeAxis(canvas, paint, getWidth(), getHeight(), new String[]{"0", "6", "12", "18", "24"});
        }
    }

    private final class SleepChart extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] colors = {0xfff2edf7, 0xff7944ac, 0xffb489d7, 0xffe0c8ee};

        SleepChart() {
            super(MainActivity.this);
            setContentDescription(tr("Sleep timeline from noon to noon"));
        }

        @Override protected void onDraw(Canvas canvas) {
            float width = getWidth() - dp(24);
            if (width <= 0) return;
            paint.setColor(colors[0]);
            canvas.drawRect(dp(12), dp(15), dp(12) + width, dp(36), paint);
            for (int first = 0; first < sleepStates.length;) {
                int stage = sleepStates[first];
                int next = first + 1;
                while (next < sleepStates.length && sleepStates[next] == stage) next++;
                if (stage != 0) {
                    paint.setColor(colors[stage]);
                    canvas.drawRect(dp(12) + width * first / sleepStates.length, dp(15),
                            dp(12) + width * next / sleepStates.length, dp(36), paint);
                }
                first = next;
            }
            drawTimeAxis(canvas, paint, getWidth(), getHeight(), new String[]{"12", "18", "0", "6", "12"});
        }
    }

    private void activeTimePanel(LinearLayout parent) {
        LinearLayout panel = card(parent, Color.WHITE);
        section(panel, "Active time");
        activeTimeMeter = new MeterView(false, "active time today", 0xffa24c0e, 0xfffae4c9,
                this::activeTimeGoalSeconds, this::formatActiveSeconds);
        panel.addView(activeTimeMeter, new LinearLayout.LayoutParams(-1, dp(194)));
        addHourlyChart(panel, 3, "Active time", 0xffa24c0e);
        activeTimeGoalLabel = label(panel, "", 14);
        activeTimeGoalLabel.setGravity(android.view.Gravity.CENTER);
        Button edit = new Button(this);
        edit.setText(tr("Edit active time goal"));
        edit.setAllCaps(false);
        edit.setOnClickListener(v -> editGoal(ActivityGoal.ACTIVE_TIME));
        panel.addView(edit);
        updateGoalDisplay();
        showActiveTime();
    }

    private String formatActiveSeconds(int seconds) {
        // The watch counts a partial active minute on its H:MM display.
        int minutes = (seconds + 59) / 60;
        return String.format(java.util.Locale.ROOT, "%d:%02d", minutes / 60, minutes % 60);
    }

    private int activeTimeGoalSeconds() {
        return (int) Math.round(watchGoal("activeTimeGoal", 1.5) * 3600);
    }

    private void showActiveTime() {
        android.content.SharedPreferences settings = getPreferences(MODE_PRIVATE);
        boolean today = java.time.LocalDate.now().toString().equals(settings.getString("activeTimeDate", ""));
        activeTimeMeter.update(today ? settings.getInt("todayActiveSeconds", -1) : -1);
        showDailyGoals();
    }

    private void saveActiveTime(long seconds) {
        if (seconds < 0 || seconds > 25 * 3600) return;
        getPreferences(MODE_PRIVATE).edit().putInt("todayActiveSeconds", (int) seconds)
                .putString("activeTimeDate", java.time.LocalDate.now().toString()).apply();
        showActiveTime();
    }

    private void distancePanel(LinearLayout parent) {
        LinearLayout panel = card(parent, Color.WHITE);
        section(panel, "Distance");
        distanceMeter = new MeterView(false, "km covered today", 0xff17634a, 0xffcce6db,
                this::dailyDistanceGoalMeters, this::formatDistance);
        panel.addView(distanceMeter, new LinearLayout.LayoutParams(-1, dp(194)));
        addHourlyChart(panel, 2, "Distance", 0xff17634a);
        distanceGoalLabel = label(panel, "", 14);
        distanceGoalLabel.setGravity(android.view.Gravity.CENTER);
        Button edit = new Button(this);
        edit.setText(tr("Edit distance goal"));
        edit.setAllCaps(false);
        edit.setOnClickListener(v -> editGoal(ActivityGoal.DISTANCE));
        panel.addView(edit);
        updateGoalDisplay();
        showDistance();
    }

    private String formatDistance(int meters) {
        return String.format(displayLocale, "%.2f", meters / 1000.0);
    }

    private int dailyDistanceGoalMeters() {
        return (int) Math.max(1, Math.min(Integer.MAX_VALUE, Math.round(watchGoal("distanceGoal", 7) * 1000)));
    }

    private void showDistance() {
        android.content.SharedPreferences settings = getPreferences(MODE_PRIVATE);
        boolean today = java.time.LocalDate.now().toString().equals(settings.getString("distanceDate", ""));
        distanceMeter.update(today ? settings.getInt("todayDistanceMeters", -1) : -1);
        showDailyGoals();
    }

    private void saveDistance(double meters) {
        if (!Double.isFinite(meters) || meters < 0 || meters > Integer.MAX_VALUE) return;
        getPreferences(MODE_PRIVATE).edit().putInt("todayDistanceMeters", (int) Math.round(meters))
                .putString("distanceDate", java.time.LocalDate.now().toString()).apply();
        showDistance();
    }

    private void caloriesPanel(LinearLayout parent) {
        LinearLayout panel = card(parent, Color.WHITE);
        section(panel, "Calories");
        calorieMeter = new MeterView(false, "kcal burned today", 0xffba3145, 0xfff7dce0, this::dailyCalorieGoal);
        panel.addView(calorieMeter, new LinearLayout.LayoutParams(-1, dp(194)));
        addHourlyChart(panel, 1, "Calories", 0xffba3145);
        calorieGoalLabel = label(panel, "", 14);
        calorieGoalLabel.setGravity(android.view.Gravity.CENTER);
        Button edit = new Button(this);
        edit.setText(tr("Edit calorie goal"));
        edit.setAllCaps(false);
        edit.setOnClickListener(v -> editGoal(ActivityGoal.CALORIES));
        panel.addView(edit);
        updateGoalDisplay();
        showCalories();
    }

    private int dailyCalorieGoal() {
        return (int) watchGoal("calorieGoal", 250);
    }

    private void showCalories() {
        android.content.SharedPreferences settings = getPreferences(MODE_PRIVATE);
        boolean today = java.time.LocalDate.now().toString().equals(settings.getString("calorieDate", ""));
        calorieMeter.update(today ? settings.getInt("todayCaloriesKcal", -1) : -1);
        showDailyGoals();
    }

    private void saveCalories(long calories) {
        // Activity packets count small calories. Watch goals and the display use kilocalories.
        long kilocalories = Math.round(calories / 1000.0);
        if (kilocalories > Integer.MAX_VALUE) return;
        getPreferences(MODE_PRIVATE).edit().putInt("todayCaloriesKcal", (int) kilocalories)
                .putString("calorieDate", java.time.LocalDate.now().toString()).apply();
        showCalories();
    }

    private void editGoal() {
        editGoal(ActivityGoal.STEPS);
    }

    private enum ActivityGoal { STEPS, CALORIES, DISTANCE, ACTIVE_TIME }

    private void editGoal(ActivityGoal field) {
        double calories = watchGoal("calorieGoal", 250);
        double distance = watchGoal("distanceGoal", 7);
        double active = watchGoal("activeTimeGoal", 1.5);
        double sleep = watchGoal("sleepGoal", 8);
        java.text.NumberFormat kilometers = java.text.NumberFormat.getNumberInstance();
        kilometers.setGroupingUsed(false);
        kilometers.setMaximumFractionDigits(3);
        String stepsText = formatSteps(dailyStepGoal()) + " steps";
        String caloriesText = formatSteps((int) calories) + " kcal";
        String distanceText = kilometers.format(distance) + " km";
        String activeText = formatGoalDuration(active) + " active time";
        String title, current, error, otherGoals;
        int input = InputType.TYPE_CLASS_NUMBER;
        switch (field) {
            case ACTIVE_TIME:
                title = "Daily active time goal (H:MM)";
                current = formatGoalDuration(active);
                error = "Enter a duration from 0:01 to 24:00.";
                otherGoals = stepsText + ", " + caloriesText + ", " + distanceText;
                input = InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME;
                break;
            case DISTANCE:
                title = "Daily distance goal (km)";
                current = kilometers.format(distance);
                error = "Enter a positive distance in km with up to three decimal places.";
                otherGoals = stepsText + ", " + caloriesText + ", " + activeText;
                input |= InputType.TYPE_NUMBER_FLAG_DECIMAL;
                break;
            case CALORIES:
                title = "Daily calorie goal";
                current = Integer.toString((int) calories);
                error = "Enter a whole number of kcal greater than zero.";
                otherGoals = stepsText + ", " + distanceText + ", " + activeText;
                break;
            default:
                title = "Daily step goal";
                current = Integer.toString(dailyStepGoal());
                error = "Enter a goal from 1 to 100,000 steps.";
                otherGoals = caloriesText + ", " + distanceText + ", " + activeText;
        }
        String message = String.format(displayLocale,
                "The watch updates all five goals together. Save & sync also sends %s and %s sleep.",
                otherGoals, formatGoalDuration(sleep));
        goalDialog(title, current, input, error, message, entered -> {
                    int steps = dailyStepGoal();
                    double targetCalories = calories;
                    double targetDistance = distance;
                    int activeSeconds = activeTimeGoalSeconds();
                    if (field == ActivityGoal.ACTIVE_TIME) {
                        if (!entered.matches("[0-9]{1,2}:[0-5][0-9]")) return false;
                        String[] parts = entered.split(":");
                        int minutes = Integer.parseInt(parts[0]) * 60 + Integer.parseInt(parts[1]);
                        if (minutes < 1 || minutes > 1440) return false;
                        activeSeconds = minutes * 60;
                    } else if (field == ActivityGoal.DISTANCE) {
                        java.text.ParsePosition position = new java.text.ParsePosition(0);
                        Number parsed = kilometers.parse(entered, position);
                        if (parsed == null || position.getIndex() != entered.length()) return false;
                        targetDistance = parsed.doubleValue();
                        double rawMeters = targetDistance * 1000;
                        if (!Double.isFinite(rawMeters) || rawMeters < 1 || rawMeters > Integer.MAX_VALUE
                                || Math.abs(rawMeters - Math.rint(rawMeters)) > 0.000001) return false;
                    } else {
                        int goal;
                        try {
                            goal = Integer.parseInt(entered);
                        } catch (NumberFormatException invalid) {
                            return false;
                        }
                        if (goal < 1 || (field == ActivityGoal.STEPS && goal > 100000)) return false;
                        if (field == ActivityGoal.CALORIES) targetCalories = goal;
                        else steps = goal;
                    }
                    long meters = Math.round(targetDistance * 1000);
                    if (targetCalories > Integer.MAX_VALUE || meters < 1 || meters > Integer.MAX_VALUE) {
                        android.widget.Toast.makeText(this, tr("Adjust the calorie or distance goal before syncing."),
                                android.widget.Toast.LENGTH_LONG).show();
                        return true;
                    }
                    byte[] payload = java.nio.ByteBuffer.allocate(20).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            .putInt(steps).putInt((int) targetCalories).putInt((int) meters)
                            .putInt(activeSeconds).putInt((int) Math.round(sleep * 3600)).array();
                    String queued = android.util.Base64.encodeToString(payload, android.util.Base64.NO_WRAP);
                    getPreferences(MODE_PRIVATE).edit().putInt("dailyStepGoal", steps)
                            .putString("calorieGoal", Double.toString(targetCalories))
                            .putString("distanceGoal", Double.toString(targetDistance))
                            .putString("activeTimeGoal", Double.toString(activeSeconds / 3600.0))
                            .putString(QUEUED_GOALS, queued).apply();
                    updateGoalDisplay();
                    scheduleGoalSync(250);
                    return true;
                });
    }

    private double watchGoal(String key, double fallback) {
        return Double.parseDouble(getPreferences(MODE_PRIVATE).getString(key, Double.toString(fallback)));
    }

    private void goalDialog(String title, String current, int inputType, String error, String message,
                            java.util.function.Predicate<String> save) {
        EditText input = new EditText(this);
        input.setInputType(inputType);
        input.setText(tr(current));
        input.setSelectAllOnFocus(true);
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle(tr(title))
                .setMessage(tr(message))
                .setView(input)
                .setNegativeButton(tr("Cancel"), null)
                .setPositiveButton(tr("Save & sync"), null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(button -> {
                    if (save.test(input.getText().toString().trim())) dialog.dismiss();
                    else input.setError(error);
                }));
        dialog.show();
    }

    private static final int ALARM_MODULE = 70, SYNC_ALARMS = 7, ALARM_SLOTS = 8;
    private static final int ENABLE_ALARM_REMINDER = 128;
    private TextView alarmStatus;
    private LinearLayout alarmRows;
    private boolean alarmSyncPending;
    private int sendingAlarmRevision;
    private final Runnable alarmTimeout = () -> {
        alarmSyncPending = false;
        alarmStatus.setText(tr("The watch did not confirm its alarms."));
    };

    private void addAlarmControls(LinearLayout parent) {
        LinearLayout panel = card(parent, Color.WHITE);
        section(panel, "Alarms");
        alarmRows = column();
        panel.addView(alarmRows);
        alarmStatus = label(panel, "", 14);
        Button sync = new Button(this);
        sync.setAllCaps(false);
        sync.setText(tr("Sync alarms to watch"));
        sync.setOnClickListener(v -> requestAlarmSync(true));
        panel.addView(sync);
        showAlarms();
    }

    private void showAlarms() {
        alarmRows.removeAllViews();
        int empty = -1;
        for (int slot = 0; slot < ALARM_SLOTS; slot++) {
            int saved = getPreferences(MODE_PRIVATE).getInt("watchAlarm" + slot, -1);
            if (saved < 0) {
                if (empty < 0) empty = slot;
                continue;
            }
            Button row = new Button(this);
            row.setAllCaps(false);
            int minutes = saved & 2047;
            String time = java.time.LocalTime.of(minutes / 60, minutes % 60).toString();
            int days = saved >>> 11;
            StringBuilder repeat = new StringBuilder();
            for (int day = 0; day < 7; day++) {
                if ((days & (1 << day)) != 0) {
                    if (repeat.length() > 0) repeat.append(", ");
                    repeat.append(java.time.DayOfWeek.of(day + 1).getDisplayName(
                            java.time.format.TextStyle.SHORT, displayLocale));
                }
            }
            row.setText(time + "  ·  " + (days == 0 ? tr("Once") : repeat));
            final int index = slot;
            row.setOnClickListener(v -> editWatchAlarm(index, saved));
            alarmRows.addView(row);
        }
        if (empty >= 0) {
            Button add = new Button(this);
            add.setAllCaps(false);
            add.setText(tr("Add alarm"));
            final int slot = empty;
            add.setOnClickListener(v -> editWatchAlarm(slot, -1));
            alarmRows.addView(add);
        }
    }

    private void editWatchAlarm(int slot, int saved) {
        LinearLayout fields = column();
        android.widget.TimePicker time = new android.widget.TimePicker(this);
        time.setIs24HourView(android.text.format.DateFormat.is24HourFormat(this));
        int minutes = saved < 0 ? 420 : saved & 2047;
        time.setHour(minutes / 60);
        time.setMinute(minutes % 60);
        fields.addView(time);
        int[] days = {saved < 0 ? 0 : saved >>> 11};
        Button chooseDays = new Button(this);
        chooseDays.setAllCaps(false);
        chooseDays.setText(tr("Repeat days"));
        fields.addView(chooseDays);
        chooseDays.setOnClickListener(v -> {
            String[] names = new String[7];
            boolean[] checked = new boolean[7];
            for (int day = 0; day < 7; day++) {
                names[day] = java.time.DayOfWeek.of(day + 1).getDisplayName(
                        java.time.format.TextStyle.FULL, displayLocale);
                checked[day] = (days[0] & (1 << day)) != 0;
            }
            new android.app.AlertDialog.Builder(this).setTitle(tr("Repeat on"))
                    .setMultiChoiceItems(names, checked, (dialog, index, enabled) -> checked[index] = enabled)
                    .setPositiveButton(tr("Done"), (dialog, which) -> {
                        days[0] = 0;
                        for (int day = 0; day < 7; day++) if (checked[day]) days[0] |= 1 << day;
                    }).show();
        });
        android.app.AlertDialog.Builder editor = new android.app.AlertDialog.Builder(this)
                .setTitle(tr(saved < 0 ? "Add alarm" : "Edit alarm")).setView(fields)
                .setNegativeButton(tr("Cancel"), null)
                .setPositiveButton(tr("Save"), (dialog, which) -> {
                    int value = (days[0] << 11) | (time.getHour() * 60 + time.getMinute());
                    java.time.LocalDateTime now = java.time.LocalDateTime.now();
                    java.time.LocalDateTime next = now.toLocalDate().atTime(time.getHour(), time.getMinute());
                    if (!next.isAfter(now)) next = next.plusDays(1);
                    getPreferences(MODE_PRIVATE).edit().putInt("watchAlarm" + slot, value)
                            .putLong("watchAlarmDate" + slot, next.toLocalDate().toEpochDay()).apply();
                    showAlarms();
                    requestAlarmSync(true);
                });
        if (saved >= 0) editor.setNeutralButton(tr("Delete"), (dialog, which) -> {
            getPreferences(MODE_PRIVATE).edit().remove("watchAlarm" + slot).remove("watchAlarmDate" + slot).apply();
            showAlarms();
            requestAlarmSync(true);
        });
        editor.show();
    }

    private void requestAlarmSync(boolean userAction) {
        android.content.SharedPreferences preferences = getPreferences(MODE_PRIVATE);
        if (userAction) preferences.edit().putInt("alarmRevision", preferences.getInt("alarmRevision", 0) + 1).apply();
        if (!preferences.getBoolean("alarmAutoSyncApproved", false)) {
            if (userAction) new android.app.AlertDialog.Builder(this).setTitle(tr("Sync alarms automatically?"))
                    .setMessage(tr("The alarms in this app will replace the watch’s alarm list. Future edits will sync automatically."))
                    .setNegativeButton(tr("Cancel"), null)
                    .setPositiveButton(tr("Enable sync"), (dialog, which) -> {
                        preferences.edit().putBoolean("alarmAutoSyncApproved", true).apply();
                        requestAlarmSync(false);
                    }).show();
            return;
        }
        if (preferences.getInt("alarmRevision", 0) == preferences.getInt("alarmSyncedRevision", 0)) return;
        if (gatt == null || !pairedThisConnection) {
            alarmStatus.setText(tr("Saved on phone. Waiting for the watch to connect."));
            return;
        }
        syncAlarms();
    }

    private void syncAlarms() {
        if (alarmSyncPending || gatt == null || !pairedThisConnection) return;
        android.content.SharedPreferences preferences = getPreferences(MODE_PRIVATE);
        byte[] payload = new byte[1 + ALARM_SLOTS * 10];
        payload[0] = ALARM_SLOTS;
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        for (int slot = 0; slot < ALARM_SLOTS; slot++) {
            int index = 1 + slot * 10;
            payload[index] = (byte) (slot + 1);
            int saved = preferences.getInt("watchAlarm" + slot, -1);
            if (saved < 0) {
                payload[index + 1] = 1;
                continue;
            }
            int minutes = saved & 2047;
            int days = saved >>> 11;
            java.time.LocalDateTime next = now.toLocalDate().atTime(minutes / 60, minutes % 60);
            if (!next.isAfter(now)) next = next.plusDays(1);
            if (days == 0) {
                long date = preferences.getLong("watchAlarmDate" + slot, next.toLocalDate().toEpochDay());
                next = java.time.LocalDate.ofEpochDay(date).atTime(minutes / 60, minutes % 60);
                if (!next.isAfter(now)) {
                    payload[index + 1] = 1;
                    continue;
                }
                payload[index + 2] = (byte) (next.getYear() - 2000);
                payload[index + 3] = (byte) next.getMonthValue();
                payload[index + 4] = (byte) next.getDayOfMonth();
            }
            payload[index + 5] = (byte) (minutes / 60);
            payload[index + 6] = (byte) (minutes % 60);
            payload[index + 8] = (byte) ((days << 1) | 1);
        }
        alarmSyncPending = true;
        sendingAlarmRevision = preferences.getInt("alarmRevision", 0);
        alarmStatus.setText(tr("Syncing alarms…"));
        queueAccessoryReply(SETTINGS_MODULE, ENABLE_ALARM_REMINDER, new byte[]{1});
        queueAccessoryReply(ALARM_MODULE, SYNC_ALARMS, payload);
        main.postDelayed(alarmTimeout, 20000);
    }

    private static final String OPEN_WATCH_CAMERA = "org.gowatch.recovery.OPEN_WATCH_CAMERA";
    private static final int CAMERA_PERMISSION = 102, CAMERA_ASSOCIATION = 103;
    private final WatchCamera watchCamera = new WatchCamera(this, this::queueCameraReply, this::tr);
    private final Runnable sendCamera = this::sendNextCameraReply;
    private final Runnable cameraTimeout = () -> finishCameraReply(false);
    private boolean openCameraOnResume;

    private void addCameraControls(LinearLayout parent) {
        LinearLayout panel = card(parent, Color.WHITE);
        section(panel, "Watch camera");
        label(panel, "Open Camera on the watch, then tap its shutter for a three-second countdown.", 14);
        Button setup = new Button(this);
        setup.setAllCaps(false);
        setup.setText(tr("Set up watch camera"));
        setup.setOnClickListener(v -> setupWatchCamera());
        panel.addView(setup);
    }

    private boolean cameraPermissionGranted() {
        return checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void setupWatchCamera() {
        if (!cameraPermissionGranted()) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, CAMERA_PERMISSION);
        } else if (CameraCompanion.supported(this) && !CameraCompanion.approved(this)) {
            CameraCompanion.request(this, CAMERA_ASSOCIATION, () -> {});
        } else {
            android.widget.Toast.makeText(this, tr("Use the Camera screen on your watch."), 0).show();
        }
    }

    private void receiveCameraCommand(int command) {
        if (command == WatchCamera.CLOSE) {
            openCameraOnResume = false;
            watchCamera.close();
        } else if (command == WatchCamera.SHUTTER && visible) {
            watchCamera.shutter();
        } else if (command == WatchCamera.OPEN) {
            if (!cameraPermissionGranted()
                    || getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) {
                queueCameraReply(WatchCamera.OPEN_FAILED);
            } else if (visible) {
                watchCamera.open();
            } else if (CameraCompanion.approved(this)) {
                openCameraOnResume = true;
                startActivity(new Intent(this, MainActivity.class).setAction(OPEN_WATCH_CAMERA)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            } else {
                queueCameraReply(WatchCamera.OPEN_FAILED);
            }
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (openCameraOnResume && OPEN_WATCH_CAMERA.equals(intent.getAction())) {
            if (visible && pairedThisConnection && cameraPermissionGranted()) {
                openCameraOnResume = false;
                watchCamera.open();
            }
        }
    }

    private boolean finderResultPending, findingWatch;
    private Button findWatchButton;
    private static final int FIND_WATCH_START = 6, FIND_WATCH_RESULT = 7, FIND_WATCH_CANCEL = 8;

    private void toggleFindWatch() {
        if (gatt == null || !pairedThisConnection) {
            android.widget.Toast.makeText(this, tr("Connect your watch first."), 0).show();
            return;
        }
        int command = findingWatch ? FIND_WATCH_CANCEL : FIND_WATCH_START;
        setFindingWatch(!findingWatch);
        queueAccessoryReply(WatchConnectionService.FIND_MODULE, command, new byte[0]);
    }

    private void setFindingWatch(boolean finding) {
        findingWatch = finding;
        if (findWatchButton != null) findWatchButton.setText(tr(finding ? "Stop watch alert" : "Find my watch"));
    }

    private void stopPhoneFinder() {
        if (watchService != null && watchService.stopFindingPhone()) finderResultPending = true;
        if (finderResultPending && pairedThisConnection) {
            finderResultPending = false;
            queueAccessoryReply(WatchConnectionService.FIND_MODULE, WatchConnectionService.FIND_RESULT, new byte[0]);
        }
    }

    private void queueCameraReply(int command) {
        queueAccessoryReply(WatchCamera.MODULE, command, command == WatchCamera.OPEN_FAILED ? new byte[]{0} : new byte[0]);
    }

    private void queueAccessoryReply(int module, int command, byte[] payload) {
        queueAccessoryReply(module, command, payload, null);
    }

    private void queueAccessoryReply(int module, int command, byte[] payload,
                                     java.util.function.Consumer<Boolean> result) {
        if (gatt == null || !pairedThisConnection || isDestroyed()) return;
        cameraReplies.add(connection -> {
            accessoryResult = result;
            sendWatchRequest(connection, module, command, payload);
        });
        main.removeCallbacks(sendCamera);
        main.postDelayed(sendCamera, 180);
    }

    private static final int FACTORY_RESET_COMMAND = 11;

    private void confirmFactoryReset() {
        BluetoothGatt connectedWatch = gatt;
        if (connectedWatch == null || !pairedThisConnection) {
            android.widget.Toast.makeText(this, tr("Connect your watch first."), 0).show();
            return;
        }

        new android.app.AlertDialog.Builder(this)
                .setTitle("Factory reset watch?")
                .setMessage("This erases the connected watch’s settings, activity stored on the watch, and custom dial. Pair the watch again after it restarts.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Erase watch", (dialog, which) -> {
                    if (gatt != connectedWatch || !pairedThisConnection) {
                        android.widget.Toast.makeText(this, tr("Connect your watch first."), 0).show();
                        return;
                    }
                    queueAccessoryReply(SETTINGS_MODULE, FACTORY_RESET_COMMAND, new byte[0], acknowledged -> {
                        android.util.Log.i("GoWatchReset", "Factory reset transport acknowledged: " + acknowledged);
                        if (!acknowledged) {
                            android.widget.Toast.makeText(this, "Check the watch to see whether it restarted.", 1).show();
                        }
                    });
                })
                .show();
    }

    private void chooseScreenTimeout() {
        int[] seconds = {5, 10, 15, 20, 25, 30};
        android.icu.text.MeasureFormat format = android.icu.text.MeasureFormat.getInstance(
                displayLocale, android.icu.text.MeasureFormat.FormatWidth.WIDE);
        String[] options = new String[seconds.length];
        for (int i = 0; i < seconds.length; i++) {
            options[i] = format.formatMeasures(
                    new android.icu.util.Measure(seconds[i], android.icu.util.MeasureUnit.SECOND));
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(tr("Screen timeout"))
                .setItems(options, (dialog, index) -> {
                    if (gatt == null || !pairedThisConnection) {
                        showScreenTimeoutFailure();
                        return;
                    }
                    screenTimeout.setEnabled(false);
                    sendScreenTimeout(gatt, seconds[index], 3);
                })
                .setNegativeButton(tr("Cancel"), null)
                .show();
    }

    private void sendScreenTimeout(BluetoothGatt connection, int seconds, int attemptsLeft) {
        if (gatt != connection || !pairedThisConnection || isDestroyed()) return;
        queueAccessoryReply(SETTINGS_MODULE, SCREEN_TIMEOUT_COMMAND, new byte[]{(byte) seconds}, accepted -> {
            if (accepted || attemptsLeft == 1) {
                screenTimeout.setEnabled(gatt == connection && pairedThisConnection);
                if (!accepted) showScreenTimeoutFailure();
            } else {
                main.postDelayed(() -> sendScreenTimeout(connection, seconds, attemptsLeft - 1), 800);
            }
        });
        android.util.Log.i("GoWatchDisplay", "Requested timeout in seconds: " + seconds);
    }

    private void showScreenTimeoutFailure() {
        android.widget.Toast.makeText(this, tr("Could not set the screen timeout."),
                android.widget.Toast.LENGTH_SHORT).show();
    }

    private void chooseWatchLanguage() {
        String[] codes = watchLanguages.keySet().toArray(new String[0]);
        CharSequence[] labels = new CharSequence[codes.length + 1];
        labels[0] = tr("Follow phone language");
        for (int index = 0; index < codes.length; index++) {
            java.util.Locale locale = watchLanguages.get(codes[index]);
            labels[index + 1] = locale.getDisplayName(locale);
        }
        new android.app.AlertDialog.Builder(this).setTitle(tr("Watch language"))
                .setItems(labels, (dialog, index) -> {
                    if (!pairedThisConnection) return;
                    if (index == 0) {
                        getPreferences(MODE_PRIVATE).edit().remove("manualWatchLanguage").apply();
                        recreate();
                    } else if (watchLanguages.containsKey(codes[index - 1])) {
                        String code = codes[index - 1];
                        getPreferences(MODE_PRIVATE).edit().putString("manualWatchLanguage", code).apply();
                        recreate();
                    }
                }).show();
    }

    private void readWatchFaces(byte[] packet, int offset, int size) {
        if (size < 13 || (size - 1) % 12 != 0) {
            watchFaceStatus.setText(tr("Could not read dials."));
            return;
        }
        int active = packet[offset] & 255;
        watchFaceSettings.clear();
        for (int entry = offset + 1; entry < offset + size; entry += 12) {
            byte[] settings = java.util.Arrays.copyOfRange(packet, entry, entry + 12);
            int layout = WatchFaceArtwork.layout(settings[0] & 255);
            if (layout >= 0) watchFaceSettings.putIfAbsent(layout, settings);
        }
        renderWatchFaces(active);
        watchFaceStatus.setText(tr("Choose a dial."));
    }

    private int reportedFaceColor(byte[] face) {
        int color = java.nio.ByteBuffer.wrap(face).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(8);
        return face[2] == 1 && (color >>> 24) == 255
                ? color : WatchFaceArtwork.standardColor(face[0] & 255);
    }

    private void renderWatchFaces(int active) {
        activeFaceId = active;
        customFaceBackground.setEnabled(activeCustomFace() != null);
        watchFaceChoices.removeAllViews();
        for (byte[] settings : watchFaceSettings.values()) {
            int id = settings[0] & 255;
            Button face = new Button(this);
            face.setAllCaps(false);
            face.setGravity(android.view.Gravity.CENTER);
            face.setText(tr(WatchFaceArtwork.name(id))
                    + (id == active ? " · " + tr("Active") : ""));
            int style = Math.min(settings[1] & 255, WatchFaceArtwork.styles(id) - 1);
            int artworkId = reportedFaceArtwork(settings);
            android.graphics.Bitmap background;
            if (artworkId == PERSONAL_FACE_ARTWORK) {
                background = personalFaceBitmap();
            } else {
                background = WatchFaceArtwork.isOriginalDesign(artworkId)
                        ? WatchFaceArtwork.originalDesign(getResources(), getPackageName(), style, artworkId)
                        : WatchFaceArtwork.background(this, artworkId);
            }
            android.graphics.Bitmap image = WatchFaceArtwork.preview(
                    this, id, background, reportedFaceColor(settings), style, artworkId);
            android.graphics.drawable.Drawable preview = new android.graphics.drawable.BitmapDrawable(getResources(), image);
            preview.setBounds(0, 0, dp(42), dp(42));
            android.graphics.drawable.Drawable balance = new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT);
            balance.setBounds(preview.getBounds());
            face.setCompoundDrawablesRelative(preview, null, balance, null);
            face.setOnClickListener(v -> {
                if (!pairedThisConnection || faceImage != null || sendingSolidFace) return;
                editWatchFace(settings);
            });
            watchFaceChoices.addView(face);
        }
    }

    private byte[] activeCustomFace() {
        int layout = WatchFaceArtwork.layout(activeFaceId);
        if (!pairedThisConnection || layout < 0 || WatchFaceArtwork.mood(activeFaceId)) return null;
        return watchFaceSettings.get(layout);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_FACE_BACKGROUND || resultCode != RESULT_OK
                || data == null || data.getData() == null) return;
        try {
            android.graphics.ImageDecoder.Source source =
                    android.graphics.ImageDecoder.createSource(getContentResolver(), data.getData());
            android.graphics.Bitmap image = android.graphics.ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
                decoder.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                int width = info.getSize().getWidth(), height = info.getSize().getHeight();
                float factor = 2048f / Math.max(width, height);
                if (factor < 1) decoder.setTargetSize(Math.max(1, Math.round(width * factor)),
                        Math.max(1, Math.round(height * factor)));
            });
            BackgroundCropView crop = new BackgroundCropView(this, image);
            LinearLayout content = column();
            int height = Math.min(dp(340), getResources().getDisplayMetrics().heightPixels / 2);
            content.addView(crop, new LinearLayout.LayoutParams(-1, height));
            new android.app.AlertDialog.Builder(this).setTitle(tr("Custom background"))
                    .setView(content)
                    .setNegativeButton(tr("Cancel"), null)
                    .setPositiveButton(tr("Send to watch"), (dialog, which) -> applyPersonalBackground(crop))
                    .show();
        } catch (java.io.IOException | RuntimeException unreadable) {
            showBackgroundImageError();
        }
    }

    private void showBackgroundImageError() {
        android.widget.Toast.makeText(this, tr("Could not load background image."), android.widget.Toast.LENGTH_SHORT).show();
    }

    private void applyPersonalBackground(BackgroundCropView crop) {
        byte[] face = activeCustomFace();
        if (face == null || faceImage != null || sendingSolidFace) {
            android.widget.Toast.makeText(this, tr("Dial transfer failed."),
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        startWatchFaceUpload(face, crop.crop(), -1, PERSONAL_FACE_ARTWORK);
    }

    private boolean savePersonalBackground(byte[] jpeg) {
        android.graphics.Bitmap image = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (image == null) return false;
        android.util.AtomicFile file = new android.util.AtomicFile(new java.io.File(getFilesDir(), PERSONAL_FACE_FILE));
        java.io.FileOutputStream stream = null;
        try {
            stream = file.startWrite();
            if (!image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream))
                throw new java.io.IOException("Could not encode the background");
            file.finishWrite(stream);
            return true;
        } catch (java.io.IOException failure) {
            file.failWrite(stream);
            return false;
        } finally {
            image.recycle();
        }
    }

    private int reportedFaceArtwork(byte[] settings) {
        if (settings[2] != 2) return 0;
        int id = settings[0] & 255;
        int[] presets = WatchFaceArtwork.backgrounds(id);
        int preset = settings[3];
        if (preset >= 0 && preset < presets.length) return presets[preset];
        if (gatt == null || preset >= 0 || settings[4] != 2) return 0;
        android.content.SharedPreferences preferences = getPreferences(MODE_PRIVATE);
        String key = watchArtworkPreference(id);
        long previous = preferences.getLong(watchArtworkPreference(), 0);
        if (previous != 0) {
            preferences.edit().remove(watchArtworkPreference())
                    .putInt(watchArtworkPreference((int) (previous >>> 32)), (int) previous).apply();
        }
        int artwork = preferences.getInt(key, 0);
        if (artwork == PERSONAL_FACE_ARTWORK
                && !key.equals(preferences.getString("personalBackgroundOwner", key))) return 0;
        return artwork;
    }

    private String watchArtworkPreference() {
        return "watchArtwork." + gatt.getDevice().getAddress();
    }

    private String watchArtworkPreference(int faceId) {
        return watchArtworkPreference() + "." + faceId;
    }

    private android.graphics.Bitmap personalFaceBitmap() {
        return android.graphics.BitmapFactory.decodeFile(new java.io.File(getFilesDir(), PERSONAL_FACE_FILE).getPath());
    }

    private void editWatchFace(byte[] face) {
        int id = face[0] & 255;
        if (WatchFaceArtwork.mood(id)) {
            showMoodFace(face);
            return;
        }
        int[] colors = {reportedFaceColor(face), WatchFaceArtwork.standardColor(id),
                0xff14243a, 0xff101010, 0xff254945, 0xff6a292f, 0xff4a3d68};
        android.content.res.Resources originals = WatchFaceArtwork.originals(this);
        int[] backgrounds = WatchFaceArtwork.allBackgrounds(this, originals);
        int artworkOnWatch = reportedFaceArtwork(face);
        int[] custom = WatchFaceArtwork.digital(id)
                ? new int[]{WatchFaceArtwork.CODEX_F91W, WatchFaceArtwork.CODEX, WatchFaceArtwork.CODEX_2,
                        WatchFaceArtwork.NEO, WatchFaceArtwork.GHOST_LINK}
                : WatchFaceArtwork.analogDesigns(id);
        int namedCustomCount = custom.length;
        if (artworkOnWatch == PERSONAL_FACE_ARTWORK) {
            custom = java.util.Arrays.copyOf(custom, namedCustomCount + 1);
            custom[namedCustomCount] = PERSONAL_FACE_ARTWORK;
        }
        final int[] customChoices = custom;
        int customCount = custom.length;
        CharSequence[] backgroundsList = new CharSequence[customCount + colors.length + backgrounds.length];
        if (WatchFaceArtwork.digital(id)) {
            backgroundsList[0] = "CODEX F-91W";
            backgroundsList[1] = "CODEX";
            backgroundsList[2] = "CODEX 2";
            backgroundsList[3] = "NEO";
            backgroundsList[4] = "GHOST IN THE SHELL";
        } else {
            for (int i = 0; i < namedCustomCount; i++) backgroundsList[i] = WatchFaceArtwork.analogDesignName(custom[i]);
        }
        if (artworkOnWatch == PERSONAL_FACE_ARTWORK) backgroundsList[namedCustomCount] = tr("Custom background");
        String[] colorNames = {"Current color", "Classic appearance", "Navy", "Black", "Pine", "Burgundy", "Violet"};
        for (int i = 0; i < colors.length; i++) backgroundsList[i + customCount] = tr(colorNames[i]);
        for (int i = 0; i < backgrounds.length; i++) backgroundsList[i + colors.length + customCount] = tr("Original background") + " " + backgrounds[i];

        LinearLayout editor = column();
        editor.setPadding(dp(20), dp(12), dp(20), 0);
        android.widget.ImageView preview = new android.widget.ImageView(this);
        editor.addView(preview, new LinearLayout.LayoutParams(-1, dp(172)));
        boolean knownOriginal = artworkOnWatch > 0 && artworkOnWatch <= backgrounds.length;
        int customIndex = -1;
        for (int i = 0; i < customCount; i++) if (custom[i] == artworkOnWatch) customIndex = i;
        boolean knownCodex = customIndex >= 0;
        int firstBackground = knownCodex ? customIndex - customCount
                : knownOriginal ? colors.length + artworkOnWatch - 1 : face[2] == 1 ? 0 : 1;
        int[] selection = {firstBackground, Math.min(face[1] & 255, WatchFaceArtwork.styles(id) - 1)};
        android.graphics.Bitmap[] artwork = {null};
        Runnable refreshPreview = () -> {
            int index = selection[0];
            int color = index >= 0 && index < colors.length ? colors[index] : colors[0];
            int artworkId = index < 0 ? customChoices[index + customCount] : 0;
            artwork[0] = artworkId == PERSONAL_FACE_ARTWORK ? personalFaceBitmap()
                    : index < 0 ? WatchFaceArtwork.originalDesign(getResources(), getPackageName(), selection[1], artworkId)
                    : index < colors.length ? null : WatchFaceArtwork.background(this, backgrounds[index - colors.length]);
            preview.setImageBitmap(WatchFaceArtwork.preview(this, id, artwork[0], color, selection[1],
                    artworkId));
        };
        refreshPreview.run();
        Button background = new Button(this);
        background.setAllCaps(false);
        background.setText(tr("Background") + " · " + backgroundsList[firstBackground + customCount]);
        background.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle(tr("Background")).setSingleChoiceItems(backgroundsList, selection[0] + customCount, (dialog, which) -> {
                    selection[0] = which - customCount;
                    background.setText(tr("Background") + " · " + backgroundsList[which]);
                    refreshPreview.run();
                    dialog.dismiss();
                }).show());
        editor.addView(background);
        Button style = new Button(this);
        style.setAllCaps(false);
        boolean digital = WatchFaceArtwork.digital(id);
        String styleTitle = tr(digital ? "Digit color" : "Clock hands");
        String[] digitColors = {"White", "Yellow", "Cyan", "Light blue"};
        String[] styleLabels = new String[WatchFaceArtwork.styles(id)];
        for (int i = 0; i < styleLabels.length; i++)
            styleLabels[i] = digital ? tr(digitColors[i]) : tr("Style") + " " + (i + 1);
        style.setText(styleTitle + " · " + styleLabels[selection[1]]);
        style.setOnClickListener(v -> {
            selection[1] = (selection[1] + 1) % styleLabels.length;
            style.setText(styleTitle + " · " + styleLabels[selection[1]]);
            refreshPreview.run();
        });
        editor.addView(style);
        if (face[2] == 2 && !knownOriginal && !knownCodex)
            label(editor, "The stored watch image is unavailable for preview.", 13);

        new android.app.AlertDialog.Builder(this).setTitle(tr(WatchFaceArtwork.name(id)))
                .setView(editor)
                .setNegativeButton(tr("Cancel"), null)
                .setPositiveButton(tr("Send to watch"), (dialog, which) -> {
                    if (!pairedThisConnection || faceImage != null || sendingSolidFace) return;
                    byte[] settings = face.clone();
                    settings[1] = (byte) selection[1];
                    int index = selection[0];
                    if (index < 0) {
                        startWatchFaceUpload(settings, artwork[0], -1, customChoices[index + customCount]);
                        return;
                    }
                    boolean original = index >= colors.length;
                    android.util.Log.i("GoWatchFaces", "Sending face " + id + ", style " + selection[1]
                            + ", " + (original ? "image" : "solid color"));
                    android.graphics.Bitmap image = artwork[0];
                    if (original && image == null) {
                        watchFaceStatus.setText(tr("Could not load background image."));
                        return;
                    }
                    int layout = WatchFaceArtwork.layout(id);
                    if (original) {
                        int artworkId = backgrounds[index - colors.length];
                        startWatchFaceUpload(settings, image, WatchFaceArtwork.presetIndex(id, artworkId), artworkId);
                    } else {
                        int preset = index == 0 && face[2] == 1 ? face[3] : layout == 3 && index == 1 ? 9 : 0;
                        boolean standard = index == 1 && (layout >= 1 && layout <= 4);
                        if (index == 0 && face[2] == 1) standard = face[4] == 0;
                        sendSolidWatchFace(settings, colors[index], preset, standard ? 0 : 1);
                    }
                }).show();
    }

    private void showMoodFace(byte[] face) {
        LinearLayout details = column();
        details.setPadding(dp(20), dp(12), dp(20), 0);
        android.widget.ImageView preview = new android.widget.ImageView(this);
        preview.setImageBitmap(WatchFaceArtwork.preview(this,
                0, null, WatchFaceArtwork.standardColor(0), 0, 0));
        details.addView(preview, new LinearLayout.LayoutParams(-1, dp(172)));
        label(details, "This dial uses built-in backgrounds.", 14);
        new android.app.AlertDialog.Builder(this).setTitle(tr("Mood")).setView(details)
                .setNegativeButton(tr("Cancel"), null)
                .setPositiveButton(tr("Send to watch"), (dialog, which) -> {
                    if (pairedThisConnection && faceImage == null && !sendingSolidFace)
                        sendBuiltInWatchFace(new byte[]{0, 0, 0, -1, 1, face[5], 0, 0, 0, 0, 0, 0});
                }).show();
    }

    private void sendSolidWatchFace(byte[] settings, int color, int preset, int variant) {
        settings[2] = 1;
        settings[3] = (byte) preset;
        settings[4] = (byte) variant;
        settings[6] = settings[7] = 0;
        java.nio.ByteBuffer.wrap(settings).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(8, color);
        sendBuiltInWatchFace(settings);
    }

    private void sendBuiltInWatchFace(byte[] settings) {
        requestedWatchFace = settings;
        requestedFaceArtwork = 0;
        sendingSolidFace = true;
        watchFaceStatus.setText(tr("Sending to watch…"));
        queueAccessoryReply(SETTINGS_MODULE, WATCH_FACE, settings, accepted -> {
            sendingSolidFace = false;
            if (!accepted) watchFaceStatus.setText(tr("Dial transfer failed."));
            android.util.Log.i("GoWatchFaces", "Built-in face " + (settings[0] & 255) + " accepted: " + accepted);
        });
    }

    private void startWatchFaceUpload(byte[] face, android.graphics.Bitmap bitmap, int preset, int artwork) {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        boolean encoded = bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,
                (WatchFaceArtwork.isOriginalDesign(artwork) || artwork == PERSONAL_FACE_ARTWORK) ? 85 : 75, bytes);
        if (!encoded) return;
        faceImage = bytes.toByteArray();
        if (WatchFaceArtwork.isOriginalDesign(artwork))
            android.util.Log.i("GoWatchFaces", "Custom face image size: " + faceImage.length + " bytes");
        faceImageOffset = 0;
        byte[] settings = face.clone();
        settings[2] = 2;
        settings[3] = (byte) preset;
        settings[4] = (byte) (preset < 0 ? 2 : 1);
        settings[6] = settings[7] = 0;
        java.nio.ByteBuffer.wrap(settings).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(8, faceImage.length);
        requestedWatchFace = settings;
        requestedFaceArtwork = artwork;
        watchFaceStatus.setText(tr("Sending to watch…"));
        queueAccessoryReply(SETTINGS_MODULE, WATCH_FACE, settings, this::continueWatchFaceUpload);
    }

    private void continueWatchFaceUpload(boolean accepted) {
        if (faceImage == null) return;
        if (!accepted) {
            finishWatchFaceUpload(false);
            return;
        }
        if (faceImageOffset == faceImage.length) {
            watchFaceStatus.setText(tr("Sending to watch…"));
            queueAccessoryReply(SETTINGS_MODULE, FACE_IMAGE_END, new byte[0], this::finishWatchFaceUpload);
            return;
        }
        int end = Math.min(faceImageOffset + 220, faceImage.length);
        watchFaceStatus.setText(tr("Sending to watch…") + " " + (100 * faceImageOffset / faceImage.length) + "%");
        byte[] part = java.util.Arrays.copyOfRange(faceImage, faceImageOffset, end);
        faceImageOffset = end;
        queueAccessoryReply(SETTINGS_MODULE, FACE_IMAGE_DATA, part, this::continueWatchFaceUpload);
    }

    private void finishWatchFaceUpload(boolean accepted) {
        byte[] sentImage = faceImage;
        faceImage = null;
        if (accepted && gatt != null && requestedWatchFace != null) {
            android.content.SharedPreferences preferences = getPreferences(MODE_PRIVATE);
            android.content.SharedPreferences.Editor settings = preferences.edit();
            String key = watchArtworkPreference(requestedWatchFace[0] & 255);
            if (requestedWatchFace[3] < 0 && requestedFaceArtwork > 0
                    && (requestedFaceArtwork != PERSONAL_FACE_ARTWORK || savePersonalBackground(sentImage))) {
                settings.putInt(key, requestedFaceArtwork);
                if (requestedFaceArtwork == PERSONAL_FACE_ARTWORK)
                    settings.putString("personalBackgroundOwner", key);
            } else {
                settings.remove(key);
            }
            settings.apply();
        }
        watchFaceStatus.setText(tr(accepted ? "Sent to watch." : "Dial transfer failed."));
        android.util.Log.i("GoWatchFaces", "Custom background accepted: " + accepted);
    }

    private void requestWatchLanguage(String code) {
        queueAccessoryReply(SETTINGS_MODULE, WatchLanguage.SET,
                code.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        watchLanguageStatus.setText(tr(tr("Requested ") + watchLanguages.get(code).getDisplayName() + "."));
    }

    private void readWatchLanguages(byte[] packet, int offset, int size) {
        watchLanguages = WatchLanguage.available(packet, offset, size);
        java.util.Locale phone = WatchLanguage.defaultLocale(android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0));
        String match = WatchLanguage.match(phone, watchLanguages);
        chooseWatchLanguage.setVisibility(watchLanguages.isEmpty() ? View.GONE : View.VISIBLE);
        String manual = getPreferences(MODE_PRIVATE).getString("manualWatchLanguage", "");
        if (watchLanguages.isEmpty()) {
            watchLanguageStatus.setText(tr("The watch did not report any recognized languages."));
        } else if (watchLanguages.containsKey(manual)) {
            String current = new String(packet, offset, 7, java.nio.charset.StandardCharsets.US_ASCII);
            if (manual.equals(current)) watchLanguageStatus.setText(tr(tr("Manual: ") + watchLanguages.get(manual).getDisplayName()));
            else requestWatchLanguage(manual);
        } else if (match == null) {
            watchLanguageStatus.setText(tr(tr("The watch does not list ") + phone.getDisplayName() + "."));
        } else {
            String current = new String(packet, offset, 7, java.nio.charset.StandardCharsets.US_ASCII);
            if (match.equals(current)) watchLanguageStatus.setText(tr(tr("Matches phone: ") + watchLanguages.get(match).getDisplayName()));
            else requestWatchLanguage(match);
        }
        android.util.Log.i("GoWatchLanguage", "Watch language codes: " + watchLanguages.keySet());
    }

    private void sendNextCameraReply() {
        if (gatt == null || !pairedThisConnection || cameraSending || cameraReplies.isEmpty()) return;
        if (batteryRequestPending || clockPending || weatherSending || sendingGoals != null
                || batteryWriteRemainder != null || (queuedEmotionReplies == 0 && (stepsPending || historyPending))) {
            main.postDelayed(sendCamera, 200);
            return;
        }
        java.util.function.Consumer<BluetoothGatt> reply = cameraReplies.remove();
        cameraSending = true;
        main.postDelayed(cameraTimeout, 4500);
        reply.accept(gatt);
    }

    private void finishCameraReply(boolean accepted) {
        main.removeCallbacks(cameraTimeout);
        cameraSending = false;
        if (!accepted) batteryWriteRemainder = null;
        java.util.function.Consumer<Boolean> result = accessoryResult;
        accessoryResult = null;
        if (result != null) result.accept(accepted);
        if (!cameraReplies.isEmpty()) main.postDelayed(sendCamera, 180);
    }

    private final java.util.Set<Integer> weatherRequests = new java.util.LinkedHashSet<>();
    private final java.util.concurrent.ExecutorService weatherWorker = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final Runnable sendWeather = this::sendNextWeather;
    private final Runnable weatherTimeout = () -> finishWeatherSend(false);
    private static final int SET_ALTIMETER_PRESSURE = 9;
    private static final long WEATHER_REFRESH_MS = 30 * 60 * 1000L;
    private final Runnable automaticWeather = new Runnable() {
        @Override public void run() {
            if (gatt == null || !pairedThisConnection || (weatherCity == null && !canLocateWeather())) return;
            refreshWeather();
            main.postDelayed(this, WEATHER_REFRESH_MS);
        }
    };
    private org.json.JSONObject weatherCity, weatherForecast;
    private long weatherFetchedAt;
    private boolean weatherFetching, altimeterReferencePending;
    private TextView weatherStatus;
    private static final int WEATHER_LOCATION_PERMISSION = 101;
    private boolean locatingWeatherCity;
    private android.os.CancellationSignal weatherLocationRequest;

    private boolean canLocateWeather() {
        return checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasPreciseWeatherLocation() {
        return checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void startAutomaticWeather() {
        if (!hasPreciseWeatherLocation()
                && !getPreferences(MODE_PRIVATE).getBoolean("askedPreciseWeatherLocation", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("askedPreciseWeatherLocation", true).apply();
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, WEATHER_LOCATION_PERMISSION);
        } else if (canLocateWeather()) {
            if (pairedThisConnection) scheduleAutomaticWeather(0);
            else locateWeatherCity();
        } else {
            weatherStatus.setText(tr("Weather location is unavailable. Allow location in Android settings."));
        }
    }

    private void cancelWeatherLocation() {
        if (weatherLocationRequest != null) weatherLocationRequest.cancel();
        weatherLocationRequest = null;
        locatingWeatherCity = false;
    }

    private void locateWeatherCity() {
        if (locatingWeatherCity) return;
        if (!canLocateWeather()) {
            weatherStatus.setText(tr("Allow approximate location to update the weather city."));
            return;
        }
        android.location.LocationManager manager = getSystemService(android.location.LocationManager.class);
        String provider = hasPreciseWeatherLocation()
                && manager.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)
                ? android.location.LocationManager.GPS_PROVIDER
                : manager.isProviderEnabled(android.location.LocationManager.FUSED_PROVIDER)
                ? android.location.LocationManager.FUSED_PROVIDER : android.location.LocationManager.NETWORK_PROVIDER;
        if (!manager.isProviderEnabled(provider)) {
            weatherStatus.setText(tr("Turn on phone location to update the weather city."));
            if (weatherCity != null) refreshWeatherForCity();
            return;
        }
        locatingWeatherCity = true;
        android.os.CancellationSignal request = new android.os.CancellationSignal();
        weatherLocationRequest = request;
        weatherStatus.setText(tr("Finding your weather city…"));
        try {
            manager.getCurrentLocation(provider, request, getMainExecutor(), location -> {
                if (request != weatherLocationRequest) return;
                if (location == null) {
                    finishWeatherLocation(request, null);
                    return;
                }
                weatherWorker.execute(() -> {
                    org.json.JSONObject city = null;
                    try {
                        double latitude = Math.round(location.getLatitude() * 100) / 100.0;
                        double longitude = Math.round(location.getLongitude() * 100) / 100.0;
                        String name = "Nearby";
                        try {
                            java.util.List<android.location.Address> addresses = new android.location.Geocoder(this)
                                    .getFromLocation(location.getLatitude(), location.getLongitude(), 1);
                            if (addresses != null && !addresses.isEmpty()) {
                                android.location.Address address = addresses.get(0);
                                if (address.getLocality() != null) name = address.getLocality();
                                else if (address.getSubAdminArea() != null) name = address.getSubAdminArea();
                            }
                        } catch (java.io.IOException | RuntimeException unavailable) {
                            // Coordinates still work when Android's city lookup is unavailable.
                        }
                        city = new org.json.JSONObject().put("name", name)
                                .put("latitude", latitude).put("longitude", longitude);
                    } catch (org.json.JSONException invalid) {
                        android.util.Log.i("GoWatchBattery", "Could not prepare weather location");
                    }
                    org.json.JSONObject result = city;
                    main.post(() -> finishWeatherLocation(request, result));
                });
            });
        } catch (SecurityException | IllegalArgumentException unavailable) {
            finishWeatherLocation(request, null);
        }
        main.postDelayed(() -> finishWeatherLocation(request, null), 20000);
    }

    private void finishWeatherLocation(android.os.CancellationSignal request, org.json.JSONObject city) {
        if (request != weatherLocationRequest || isDestroyed()) return;
        cancelWeatherLocation();
        if (city != null) setWeatherCity(city);
        if (weatherCity != null) refreshWeatherForCity();
        else weatherStatus.setText(tr("Phone location unavailable."));
    }

    private void addWeatherControls(LinearLayout parent) {
        LinearLayout panel = card(parent, Color.WHITE);
        section(panel, "Weather");
        try {
            String saved = getPreferences(MODE_PRIVATE).getString("phoneWeatherCity", "");
            if (!saved.isEmpty()) weatherCity = new org.json.JSONObject(saved);
        } catch (org.json.JSONException invalid) {
            getPreferences(MODE_PRIVATE).edit().remove("phoneWeatherCity").apply();
        }
        weatherStatus = label(panel, weatherCity == null ? "Finding your weather location…" : weatherCity.optString("name"), 14);
        label(panel, "Weather data by Open-Meteo", 13);
    }

    private void setWeatherCity(org.json.JSONObject city) {
        weatherCity = city;
        weatherForecast = null;
        weatherRequests.clear();
        weatherFetching = false;
        getPreferences(MODE_PRIVATE).edit().putString("phoneWeatherCity", city == null ? null : city.toString()).apply();
        weatherStatus.setText(tr(city == null ? "Finding your weather location…" : city.optString("name")));
    }

    private void scheduleAutomaticWeather(long delay) {
        main.removeCallbacks(automaticWeather);
        if ((weatherCity != null || canLocateWeather()) && gatt != null && pairedThisConnection)
            main.postDelayed(automaticWeather, delay);
    }

    private void refreshWeather() {
        if (canLocateWeather() && visible) {
            locateWeatherCity();
            return;
        }
        refreshWeatherForCity();
    }

    private void refreshWeatherForCity() {
        if (weatherCity == null) {
            weatherStatus.setText(tr("Weather location unavailable."));
            return;
        }
        if (gatt == null || !pairedThisConnection) {
            weatherStatus.setText(tr("Connect your watch to refresh weather."));
            return;
        }
        weatherForecast = null;
        weatherRequests.add(WatchWeather.LOCATION);
        queueWeather(WatchWeather.OVERVIEW);
    }

    private void queueWeather(int command) {
        if (weatherCity == null) return;
        weatherRequests.add(command);
        if (weatherForecast != null && android.os.SystemClock.elapsedRealtime() - weatherFetchedAt < 20 * 60 * 1000) {
            main.removeCallbacks(sendWeather);
            main.postDelayed(sendWeather, 250);
            return;
        }
        if (weatherFetching) return;
        weatherFetching = true;
        org.json.JSONObject city = weatherCity;
        weatherStatus.setText(tr(tr("Getting weather for ") + city.optString("name") + "…"));
        weatherWorker.execute(() -> {
            org.json.JSONObject forecast = null;
            try {
                forecast = WatchWeather.forecast(city);
            } catch (Exception failure) {
                android.util.Log.i("GoWatchBattery", "Weather provider request failed");
            }
            org.json.JSONObject result = forecast;
            main.post(() -> {
                if (isDestroyed() || city != weatherCity) return;
                weatherFetching = false;
                weatherForecast = result;
                weatherFetchedAt = android.os.SystemClock.elapsedRealtime();
                if (result == null) {
                    weatherRequests.clear();
                    weatherStatus.setText(tr("Weather unavailable. Try refreshing again."));
                } else {
                    sendNextWeather();
                    sendAltimeterReference(result);
                }
            });
        });
    }

    private void answerAltimeterRequest() {
        if (weatherForecast != null
                && android.os.SystemClock.elapsedRealtime() - weatherFetchedAt < WEATHER_REFRESH_MS
                && sendAltimeterReference(weatherForecast)) return;
        if (!weatherFetching) refreshWeather();
    }

    private boolean sendAltimeterReference(org.json.JSONObject forecast) {
        byte[] pressure = WatchWeather.altimeterReference(forecast);
        if (pressure == null) return false;
        if (gatt != null && pairedThisConnection && !altimeterReferencePending) {
            altimeterReferencePending = true;
            queueAccessoryReply(SETTINGS_MODULE, SET_ALTIMETER_PRESSURE, pressure, accepted -> {
                altimeterReferencePending = false;
                android.util.Log.i("GoWatchAltimeter", "Pressure reference acknowledged: " + accepted);
            });
        }
        return true;
    }

    private void sendNextWeather() {
        if (gatt == null || !pairedThisConnection || weatherSending || weatherForecast == null
                || weatherCity == null || weatherRequests.isEmpty()) return;
        if (batteryRequestPending || clockPending || stepsPending || historyPending || sendingGoals != null || cameraSending) {
            main.postDelayed(sendWeather, 400);
            return;
        }
        int command = weatherRequests.iterator().next();
        weatherRequests.remove(command);
        byte[] payload;
        try {
            payload = WatchWeather.encode(command, weatherCity, weatherForecast);
        } catch (Exception invalid) {
            weatherRequests.clear();
            weatherStatus.setText(tr("Weather forecast could not be read."));
            return;
        }
        weatherSending = true;
        main.postDelayed(weatherTimeout, 8000);
        sendWatchRequest(gatt, WatchWeather.MODULE, command, payload);
    }

    private void finishWeatherSend(boolean accepted) {
        main.removeCallbacks(weatherTimeout);
        weatherSending = false;
        if (weatherCity == null) return;
        if (!accepted) {
            batteryWriteRemainder = null;
            weatherRequests.clear();
            weatherStatus.setText(tr("Watch did not confirm the weather update."));
        } else if (weatherRequests.isEmpty()) {
            weatherStatus.setText(tr(weatherCity.optString("name") + " · Weather sent to watch"));
        } else {
            main.postDelayed(sendWeather, 250);
        }
    }

    private static final int[][] NOTIFICATION_ICON_PACK = {
        {6, 0x92a8b4},
        {69, 0xd64590},
        {1, 0xff534d},
        {4, 0x3e5d9e},
        {7, 0x8fbf1b},
        {9, 0x1f9f12},
        {15, 0x1f5b81},
        {16, 0x0084ff},
        {17, 0x0077ac},
        {19, 0xe93e00},
        {21, 0x2da5e1},
        {44, 0xaf291e},
    };
    private static final int ICON_START = 132, ICON_DATA = 133, ICON_END = 134;
    private Button restoreNotificationIcons;
    private int notificationIconIndex = -1;
    private final Runnable notificationIconTimeout = () -> finishNotificationIcons(false);

    private void startNotificationIcons() {
        if (gatt == null || !pairedThisConnection) {
            android.widget.Toast.makeText(this, tr("Connect your watch first."), 0).show();
            return;
        }
        if (notificationIconIndex >= 0) return;
        notificationIconIndex = 0;
        restoreNotificationIcons.setEnabled(false);
        uploadNotificationIcon();
    }

    private void uploadNotificationIcon() {
        if (notificationIconIndex < 0) return;
        if (notificationIconIndex == NOTIFICATION_ICON_PACK.length) {
            finishNotificationIcons(true);
            return;
        }
        int[] entry = NOTIFICATION_ICON_PACK[notificationIconIndex];
        byte[] art;
        int resource = getResources().getIdentifier("notification_icon_" + entry[0], "raw", getPackageName());
        try (java.io.InputStream input = getResources().openRawResource(resource)) {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[512];
            for (int count; (count = input.read(buffer)) != -1;) bytes.write(buffer, 0, count);
            art = bytes.toByteArray();
        } catch (java.io.IOException | android.content.res.Resources.NotFoundException failure) {
            finishNotificationIcons(false);
            return;
        }
        int rgb = entry[1];
        byte[] header = {(byte) entry[0], (byte) (rgb >> 16), (byte) (rgb >> 8), (byte) rgb,
                0, (byte) art.length, (byte) (art.length >> 8)};
        main.postDelayed(notificationIconTimeout, 20000);
        queueAccessoryReply(WatchNotifications.MODULE, ICON_START, header,
                accepted -> sendNotificationIconChunk(art, 0, accepted));
    }

    private void sendNotificationIconChunk(byte[] art, int offset, boolean accepted) {
        if (notificationIconIndex < 0) return;
        if (!accepted) {
            finishNotificationIcons(false);
            return;
        }
        if (offset == art.length) {
            queueAccessoryReply(WatchNotifications.MODULE, ICON_END, new byte[0], ok -> {
                if (!ok) finishNotificationIcons(false);
            });
            return;
        }
        int count = Math.min(128, art.length - offset);
        byte[] chunk = new byte[count + 2];
        chunk[0] = (byte) count;
        System.arraycopy(art, offset, chunk, 2, count);
        queueAccessoryReply(WatchNotifications.MODULE, ICON_DATA, chunk,
                ok -> sendNotificationIconChunk(art, offset + count, ok));
    }

    private void finishNotificationIcons(boolean success) {
        if (notificationIconIndex < 0) return;
        notificationIconIndex = -1;
        main.removeCallbacks(notificationIconTimeout);
        restoreNotificationIcons.setEnabled(true);
        android.widget.Toast.makeText(this, tr(success
                ? "Notification icons restored." : "Icon restore interrupted. Try again."), 1).show();
    }

    private static final int EMOTION_MODULE = 104;
    private static final int EMOTION_TO_PHONE = 1, EMOTION_PHONE_RECEIPT = 2;
    private static final int EMOTION_TO_SHARE = 16, EMOTION_SHARE_RECEIPT = 17;
    private static final int EMOTION_CONFIGURATION = 80, EMOTION_CONFIGURATION_REPLY = 81;
    private ImageView emotionPulseImage;
    private TextView emotionPulseStatus;
    private Button shareEmotionPulse;
    private Bitmap emotionPulseArtwork;
    private int queuedEmotionReplies;

    private void addEmotionPulse(LinearLayout activity) {
        LinearLayout panel = card(activity, Color.WHITE);
        section(panel, "Emotion Pulse");
        emotionPulseImage = new ImageView(this);
        emotionPulseImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        emotionPulseImage.setContentDescription(tr("Emotion Pulse"));
        panel.addView(emotionPulseImage, new LinearLayout.LayoutParams(-1, dp(230)));
        emotionPulseStatus = label(panel, "", 14);
        shareEmotionPulse = new Button(this);
        shareEmotionPulse.setAllCaps(false);
        shareEmotionPulse.setText(tr("Share"));
        shareEmotionPulse.setOnClickListener(v -> shareEmotionPulse());
        panel.addView(shareEmotionPulse);
        showEmotionPulse();
    }

    private void showEmotionPulse() {
        android.content.SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        long time = prefs.getLong("emotionPulseTime", 0);
        byte[] result = android.util.Base64.decode(prefs.getString("emotionPulseResult", ""),
                android.util.Base64.NO_WRAP);
        Bitmap artwork = WatchEmotionArtwork.render(this, result);
        emotionPulseArtwork = artwork;
        emotionPulseImage.setImageBitmap(artwork);
        shareEmotionPulse.setVisibility(artwork == null ? View.GONE : View.VISIBLE);
        emotionPulseImage.setVisibility(artwork == null ? View.GONE : View.VISIBLE);
        emotionPulseStatus.setText(artwork == null ? tr("Start Emotion Pulse on the watch.")
                : java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,
                        java.text.DateFormat.SHORT).format(new java.util.Date(time)));
    }

    private void shareEmotionPulse() {
        if (emotionPulseArtwork == null) return;
        android.util.AtomicFile image = new android.util.AtomicFile(
                new java.io.File(getCacheDir(), EmotionShareProvider.NAME));
        java.io.FileOutputStream output = null;
        try {
            output = image.startWrite();
            Bitmap shareArtwork = Bitmap.createBitmap(emotionPulseArtwork.getWidth(),
                    emotionPulseArtwork.getHeight(), Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(shareArtwork);
            canvas.drawColor(Color.WHITE);
            canvas.drawBitmap(emotionPulseArtwork, 0f, 0f, null);
            if (!shareArtwork.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                throw new java.io.IOException("Could not encode Emotion Pulse");
            }
            image.finishWrite(output);
        } catch (java.io.IOException failure) {
            image.failWrite(output);
            android.widget.Toast.makeText(this, tr("Could not share image."), 0).show();
            return;
        }
        android.net.Uri uri = android.net.Uri.parse(
                "content://" + getPackageName() + ".emotion/" + EmotionShareProvider.NAME);
        Intent share = new Intent(Intent.ACTION_SEND).setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        share.setClipData(android.content.ClipData.newRawUri("Emotion Pulse", uri));
        startActivity(Intent.createChooser(share, tr("Share")));
    }

    private void receiveEmotionPulse(int command, byte[] packet) {
        if (command == EMOTION_CONFIGURATION) {
            queueEmotionReply(EMOTION_CONFIGURATION_REPLY, (byte) 16);
        } else if ((command == EMOTION_TO_PHONE || command == EMOTION_TO_SHARE) && packet.length >= 29) {
            byte[] result = java.util.Arrays.copyOfRange(packet, 24, 29);
            boolean valid = WatchEmotionArtwork.valid(result);
            queueEmotionReply(command == EMOTION_TO_SHARE ? EMOTION_SHARE_RECEIPT : EMOTION_PHONE_RECEIPT,
                    valid ? (byte) 0 : (byte) 1);
            if (valid) {
                getPreferences(MODE_PRIVATE).edit()
                        .putString("emotionPulseResult", android.util.Base64.encodeToString(result, android.util.Base64.NO_WRAP))
                        .putLong("emotionPulseTime", System.currentTimeMillis())
                        .apply();
                showEmotionPulse();
            }
        }
    }

    private void queueEmotionReply(int command, byte value) {
        queuedEmotionReplies++;
        cameraReplies.addFirst(connection -> {
            queuedEmotionReplies--;
            sendWatchRequest(connection, EMOTION_MODULE, command, new byte[]{value});
        });
        main.removeCallbacks(sendCamera);
        main.postDelayed(sendCamera, 180);
    }

    private void addNotificationControls(LinearLayout parent) {
        LinearLayout panel = card(parent, Color.WHITE);
        section(panel, "Notifications");
        label(panel, "Allow notification access in Android, then choose the apps you want on the watch.", 14);
        Button permission = new Button(this);
        permission.setText(tr("Notification access"));
        permission.setAllCaps(false);
        permission.setOnClickListener(v -> startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        panel.addView(permission);
        Button select = new Button(this);
        select.setText(tr("Choose apps"));
        select.setAllCaps(false);
        select.setOnClickListener(v -> chooseNotificationApps());
        panel.addView(select);
        restoreNotificationIcons = new Button(this);
        restoreNotificationIcons.setText(tr("Restore notification icons"));
        restoreNotificationIcons.setAllCaps(false);
        restoreNotificationIcons.setOnClickListener(v -> startNotificationIcons());
        panel.addView(restoreNotificationIcons);
    }

    private void chooseNotificationApps() {
        java.util.Map<String, String> apps = new java.util.HashMap<>();
        apps.put(WatchNotifications.CHATGPT, "ChatGPT");
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (android.content.pm.ResolveInfo app : getPackageManager().queryIntentActivities(launcher, 0)) {
            String name = app.activityInfo.packageName;
            if (!name.equals(getPackageName()) && !name.equals("org.gowatch.recovery")) {
                apps.put(name, WatchNotifications.appLabel(this, name));
            }
        }
        java.util.List<String> packages = new java.util.ArrayList<>(apps.keySet());
        java.text.Collator collator = java.text.Collator.getInstance();
        packages.sort((first, second) -> collator.compare(apps.get(first), apps.get(second)));
        String[] labels = new String[packages.size()];
        boolean[] checked = new boolean[packages.size()];
        android.content.SharedPreferences settings = getSharedPreferences(WatchNotifications.SETTINGS, MODE_PRIVATE);
        for (int i = 0; i < packages.size(); i++) {
            labels[i] = apps.get(packages.get(i));
            checked[i] = settings.getBoolean(packages.get(i), WatchNotifications.enabledByDefault(this, packages.get(i)));
        }
        new android.app.AlertDialog.Builder(this).setTitle(tr("Apps to forward"))
                .setMultiChoiceItems(labels, checked, (dialog, index, enabled) -> checked[index] = enabled)
                .setNegativeButton(tr("Cancel"), null)
                .setPositiveButton(tr("Save"), (dialog, which) -> {
                    android.content.SharedPreferences.Editor editor = settings.edit();
                    for (int i = 0; i < packages.size(); i++) editor.putBoolean(packages.get(i), checked[i]);
                    editor.apply();
                    WatchNotifications.selectionChanged();
                }).show();
    }

    private void addAbout(LinearLayout parent) {
        LinearLayout panel = card(parent, Color.WHITE);
        section(panel, "About");
        label(panel, "GO Watch Companion 1.0.0", 17).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label(panel, "Created by David Mavrov with OpenAI Codex.", 14);
        addAboutLink(panel, "License · GNU GPL v3", "https://www.gnu.org/licenses/gpl-3.0.html");
        addAboutLink(panel, "GitHub", "https://github.com/davidsmavrov-debug/go-watch-companion");
        addAboutLink(panel, "Support David on Ko-fi", "https://ko-fi.com/davidmavrov");
    }

    private void addAboutLink(LinearLayout panel, String title, String url) {
        Button link = new Button(this);
        link.setText(tr(title));
        link.setAllCaps(false);
        link.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
            } catch (android.content.ActivityNotFoundException unavailable) {
                android.widget.Toast.makeText(this, tr("No browser available."), 0).show();
            }
        });
        panel.addView(link);
    }

    private void helpCard(LinearLayout panel, String title, String instructions) {
        LinearLayout row = card(panel, Color.WHITE);
        label(row, title, 17).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView detail = label(row, instructions, 14);
        detail.setPadding(0, 0, 0, 0);
    }

    private int watchMarkTaps;
    private long lastWatchMarkTap;

    private View watchMark() {
        android.widget.ImageView mark = new android.widget.ImageView(this);
        mark.setImageResource(getResources().getIdentifier("watch_illustration", "drawable", getPackageName()));
        mark.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        mark.setOnClickListener(view -> {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastWatchMarkTap > 450) watchMarkTaps = 0;
            lastWatchMarkTap = now;
            if (++watchMarkTaps == 5) {
                watchMarkTaps = 0;
                revealCodex();
            }
        });
        return mark;
    }

    private void revealCodex() {
        String message = "From CODEX with Love!";
        int heartColor = 0xffc83b63;
        LinearLayout card = column();
        card.setGravity(android.view.Gravity.CENTER);
        card.setPadding(dp(18), dp(24), dp(18), dp(22));
        card.setMinimumWidth(dp(280));
        TextView greeting = new TextView(this);
        greeting.setGravity(android.view.Gravity.CENTER);
        greeting.setTextColor(0xff182332);
        greeting.setTextSize(22);
        greeting.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        greeting.setMinHeight(dp(32));
        card.addView(greeting);
        TextView heart = new TextView(this);
        heart.setText(tr("♥"));
        heart.setGravity(android.view.Gravity.CENTER);
        heart.setTextColor(heartColor);
        heart.setTextSize(36);
        heart.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(heart);
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.WHITE);
        background.setCornerRadius(dp(20));
        background.setStroke(dp(2), heartColor);
        card.setBackground(background);
        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.setContentView(card);
        dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        dialog.setCanceledOnTouchOutside(false);
        android.animation.ValueAnimator reveal = android.animation.ValueAnimator.ofInt(0, message.length() + 5);
        reveal.setDuration(1500);
        reveal.setInterpolator(new android.view.animation.LinearInterpolator());
        card.setOnClickListener(view -> { if (!reveal.isRunning()) dialog.dismiss(); });
        reveal.addUpdateListener(frame -> {
            int progress = (int) frame.getAnimatedValue();
            int length = Math.min(progress, message.length());
            greeting.setText(tr(length == message.length() ? message : message.substring(0, length) + "▌"));
            heart.setAlpha(Math.max(0, (progress - message.length()) / 5f));
        });
        dialog.setOnDismissListener(ignored -> reveal.cancel());
        greeting.setContentDescription(message);
        dialog.show();
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            heart.setAlpha(0);
            reveal.start();
        }
        else greeting.setText(tr(message));
    }

    private TextView label(LinearLayout layout, String text, int size) {
        TextView label = new TextView(this);
        label.setText(tr(text));
        label.setTextSize(size);
        label.setTextColor(0xff17354a);
        label.setPadding(0, 0, 0, dp(10));
        layout.addView(label);
        return label;
    }

    private String tr(CharSequence text) {
        return appLanguage.text(text);
    }

    private void connectWatch() {
        if (!connectRequested || !visible || (bound && !choosingAnotherWatch) || watchScanDialog != null) return;
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            if (!askedBluetooth) {
                askedBluetooth = true;
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 1);
            }
            return;
        }
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            status.setText(tr("Turn on Bluetooth in Android."));
            return;
        }
        if (!choosingAnotherWatch) {
            String savedAddress = getPreferences(MODE_PRIVATE).getString("selectedWatchAddress", "");
            if (BluetoothAdapter.checkBluetoothAddress(savedAddress)) {
                connectToWatch(adapter.getRemoteDevice(savedAddress));
                return;
            }
            for (BluetoothDevice device : adapter.getBondedDevices()) {
                if (isGoWatchName(device.getName())) {
                    connectToWatch(device);
                    return;
                }
            }
        }
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
            if (!askedWatchScan) {
                askedWatchScan = true;
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN}, WATCH_SCAN_PERMISSION);
            }
            return;
        }
        watchScanner = adapter.getBluetoothLeScanner();
        if (watchScanner == null) {
            status.setText(tr("Turn on Bluetooth in Android."));
            return;
        }
        if (!bound) status.setText(tr("Searching for your GO WATCH…"));
        foundWatches.clear();
        watchScanLabels = new android.widget.ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        watchScanDialog = new android.app.AlertDialog.Builder(this)
                .setTitle(tr("Searching for your GO WATCH…"))
                .setAdapter(watchScanLabels, (dialog, index) -> {
                    BluetoothDevice device = foundWatches.get(index);
                    stopWatchScan();
                    if (gatt != null && gatt.getDevice().equals(device) && pairedThisConnection) return;
                    if (bound) detachWatchService();
                    pairSelectedWatch = choosingAnotherWatch || device.getBondState() != BluetoothDevice.BOND_BONDED;
                    automaticPairingAttempted = false;
                    connectToWatch(device);
                })
                .setNegativeButton(tr("Cancel"), null)
                .setOnDismissListener(dialog -> {
                    boolean wasScanning = watchScanner != null;
                    stopWatchScan();
                    watchScanDialog = null;
                    choosingAnotherWatch = false;
                    if (wasScanning && !bound) status.setText(tr("Wake the watch and tap Connect to try again."));
                }).show();
        try {
            watchScanner.startScan(null, new android.bluetooth.le.ScanSettings.Builder()
                    .setScanMode(android.bluetooth.le.ScanSettings.SCAN_MODE_LOW_LATENCY).build(), watchScan);
            main.postDelayed(watchScanTimeout, 20000);
        } catch (IllegalStateException | SecurityException unavailable) {
            watchScanTimeout.run();
        }
    }

    private static final int WATCH_SCAN_PERMISSION = 106;
    private boolean askedWatchScan;
    private boolean choosingAnotherWatch;
    private final java.util.ArrayList<BluetoothDevice> foundWatches = new java.util.ArrayList<>();
    private android.widget.ArrayAdapter<String> watchScanLabels;
    private android.app.AlertDialog watchScanDialog;
    private android.bluetooth.le.BluetoothLeScanner watchScanner;
    private final Runnable watchScanTimeout = () -> {
        stopWatchScan();
        if (foundWatches.isEmpty()) {
            if (watchScanDialog != null) watchScanDialog.dismiss();
            if (!bound) status.setText(tr("Wake the watch and tap Connect to try again."));
        }
    };
    private final android.bluetooth.le.ScanCallback watchScan = new android.bluetooth.le.ScanCallback() {
        @Override public void onScanResult(int type, android.bluetooth.le.ScanResult result) {
            main.post(() -> {
                if (watchScanner == null || !visible || !connectRequested || !result.isConnectable()) return;
                android.bluetooth.le.ScanRecord record = result.getScanRecord();
                if (!isGoWatchName(record == null ? null : record.getDeviceName())
                        && !isGoWatchName(result.getDevice().getName())) return;
                BluetoothDevice device = result.getDevice();
                if (foundWatches.contains(device)) return;
                foundWatches.add(device);
                String address = device.getAddress();
                watchScanLabels.add("Alcatel GO WATCH · " + address.substring(address.length() - 5));
            });
        }

        @Override public void onScanFailed(int errorCode) {
            main.post(() -> {
                if (watchScanner != null) watchScanTimeout.run();
            });
        }
    };

    private static boolean isGoWatchName(String name) {
        if (name == null) return false;
        String normalized = name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return normalized.equals("alcatelgowatch") || normalized.equals("alcatelonetouchgowatch")
                || normalized.equals("gowatch");
    }

    private void stopWatchScan() {
        main.removeCallbacks(watchScanTimeout);
        if (watchScanner != null) {
            try {
                watchScanner.stopScan(watchScan);
            } catch (IllegalStateException | SecurityException unavailable) {
                // Bluetooth was turned off or permission was revoked during this scan.
            }
            watchScanner = null;
        }
    }

    private void connectToWatch(BluetoothDevice device) {
        status.setText(tr("Connecting…"));
        connect.setText(tr("Disconnect"));
        Intent service = new Intent(this, WatchConnectionService.class)
                .putExtra(WatchConnectionService.ADDRESS, device.getAddress());
        try {
            startForegroundService(service);
            bound = bindService(service, serviceConnection, BIND_AUTO_CREATE);
            if (!bound) {
                stopService(service);
                disconnect("Could not open the watch connection.");
            }
        } catch (IllegalStateException | SecurityException unavailable) {
            disconnect("Could not open the watch connection.");
        }
    }

    private static final int WATCH_SETUP_PERMISSIONS = 105;

    private void requestWatchPermissions() {
        java.util.List<String> needed = new java.util.ArrayList<>();
        for (String permission : new String[]{Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.CAMERA,
                Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CONTACTS,
                Manifest.permission.ANSWER_PHONE_CALLS}) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) needed.add(permission);
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            getPreferences(MODE_PRIVATE).edit().putBoolean("askedPreciseWeatherLocation", true).apply();
        }
        if (!needed.isEmpty()) requestPermissions(needed.toArray(new String[0]), WATCH_SETUP_PERMISSIONS);
        else offerNotificationAccess();
    }

    private void offerNotificationAccess() {
        if (getSystemService(android.app.NotificationManager.class).isNotificationListenerAccessGranted(
                new ComponentName(this, WatchNotifications.class))) return;
        new android.app.AlertDialog.Builder(this).setTitle(tr("Notification access"))
                .setMessage(tr("Allow notification access to show caller names, missed calls, SMS, and selected app notifications on the watch."))
                .setNegativeButton(tr("Later"), null)
                .setPositiveButton(tr("Open settings"), (dialog, which) ->
                        startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))).show();
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code == WATCH_SCAN_PERMISSION) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) connectWatch();
            else status.setText(tr("Allow Nearby devices to find your watch."));
            return;
        }
        if (code == WATCH_SETUP_PERMISSIONS) {
            connectWatch();
            startAutomaticWeather();
            offerNotificationAccess();
            return;
        }
        if (code == CAMERA_PERMISSION) {
            if (cameraPermissionGranted()) setupWatchCamera();
            return;
        }
        if (code == WEATHER_LOCATION_PERMISSION) {
            if (canLocateWeather()) startAutomaticWeather();
            else weatherStatus.setText(tr("Weather location is unavailable. Allow location in Android settings."));
            return;
        }
        if (code == 1 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED)
            connectWatch();
    }

    private void onWatchLink(BluetoothGatt connection, boolean ready) {
        if (!connectRequested) return;
        if (gatt != connection) {
            disconnect(connection == null ? "Waiting for your watch…" : "Connecting…");
            gatt = connection;
        }
        connect.setText(tr("Disconnect"));
        if (ready) callback.onServicesDiscovered(connection, BluetoothGatt.GATT_SUCCESS);
    }

    private void detachWatchService() {
        if (watchService != null) watchService.detach(callback);
        watchService = null;
        if (bound) {
            unbindService(serviceConnection);
            bound = false;
        }
    }

    private void disconnect(String message) {
        sendingSolidFace = false;
        watchFaceSettings.clear();
        requestedWatchFace = null;
        faceImage = null;
        accessoryResult = null;
        if (watchFaceChoices != null) watchFaceChoices.removeAllViews();
        activeFaceId = -1;
        if (customFaceBackground != null) customFaceBackground.setEnabled(false);
        if (watchFaceStatus != null) watchFaceStatus.setText(tr("Connect your watch first."));
        watchLanguages = java.util.Collections.emptyMap();
        if (watchLanguageStatus != null) watchLanguageStatus.setText(tr("Connect the watch to read its languages."));
        if (chooseWatchLanguage != null) chooseWatchLanguage.setVisibility(View.GONE);
        if (screenTimeout != null) screenTimeout.setEnabled(false);
        waitingForScreenTimeoutReply = false;
        main.removeCallbacks(alarmTimeout);
        alarmSyncPending = false;
        setFindingWatch(false);
        main.removeCallbacks(sendCamera);
        main.removeCallbacks(cameraTimeout);
        altimeterReferencePending = false;
        finishNotificationIcons(false);
        queuedEmotionReplies = 0;
        cameraReplies.clear();
        cameraSending = false;
        openCameraOnResume = false;
        watchCamera.close();
        main.removeCallbacks(automaticWeather);
        main.removeCallbacks(sendWeather);
        main.removeCallbacks(weatherTimeout);
        weatherRequests.clear();
        weatherSending = false;
        main.removeCallbacks(retryGoals);
        main.removeCallbacks(goalsTimeout);
        sendingGoals = null;
        main.removeCallbacks(automaticClockSync);
        main.removeCallbacks(automaticStepSync);
        main.removeCallbacks(startLiveSteps);
        main.removeCallbacks(historyTimeout);
        historyPending = false;
        gatt = null;
        pairedThisConnection = false;
        protocolConfirmed = false;
        automaticClockAttempted = false;
        finishWatchBattery(lastBatteryText());
        finishClock(lastClockSyncText());
        finishSteps("Connect your watch to sync steps.");
        liveStepsStatus.setText(tr(""));
        heartSubscribed = false;
        status.setText(tr(message));
        connect.setText(tr("Connect"));
        batteryDiagnostic = "unavailable";
        refresh.setEnabled(false);
        pairWatch.setEnabled(false);
        showServices.setEnabled(false);
        showServices.setText(tr("Show Bluetooth services"));
        services.setText(tr(""));
        services.setVisibility(TextView.GONE);
    }

    private void displayServices(BluetoothGatt connection) {
        StringBuilder inventory = new StringBuilder();
        for (BluetoothGattService service : connection.getServices()) {
            if (inventory.length() > 0) inventory.append("\n\n");
            inventory.append(service.getUuid());
            for (BluetoothGattCharacteristic characteristic : service.getCharacteristics()) {
                inventory.append("\n  ").append(characteristic.getUuid());
                int flags = characteristic.getProperties();
                if ((flags & BluetoothGattCharacteristic.PROPERTY_READ) != 0) inventory.append("  read");
                if ((flags & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) inventory.append("  notify");
                if ((flags & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) inventory.append("  indicate");
                if ((flags & (BluetoothGattCharacteristic.PROPERTY_WRITE
                        | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0) inventory.append("  write");
            }
        }
        String summary = "Standard Bluetooth battery reading (unverified): " + batteryDiagnostic;
        services.setText(tr(inventory.length() == 0 ? summary : summary + "\n\n" + inventory));
        showServices.setEnabled(true);
    }

    private boolean readBattery(BluetoothGatt connection) {
        BluetoothGattService service = connection.getService(BATTERY);
        BluetoothGattCharacteristic level = service == null ? null : service.getCharacteristic(LEVEL);
        if (level == null || !connection.readCharacteristic(level)) {
            batteryDiagnostic = "unavailable";
            return false;
        }
        refresh.setEnabled(false);
        return true;
    }

    private boolean enableHeartRate(BluetoothGatt connection) {
        BluetoothGattService service = connection.getService(HEART);
        BluetoothGattCharacteristic measure = service == null ? null : service.getCharacteristic(MEASUREMENT);
        BluetoothGattDescriptor descriptor = measure == null ? null : measure.getDescriptor(CLIENT_CONFIG);
        if (descriptor == null || !connection.setCharacteristicNotification(measure, true)) return false;
        boolean started;
        if (Build.VERSION.SDK_INT >= 33) {
            started = connection.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    == BluetoothStatusCodes.SUCCESS;
        } else {
            descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            started = connection.writeDescriptor(descriptor);
        }
        if (started) refresh.setEnabled(false);
        return started;
    }

    private void requestWatchBattery(BluetoothGatt connection) {
        BluetoothGattService service = connection.getService(WATCH_SERVICE);
        BluetoothGattCharacteristic receive = service == null ? null : service.getCharacteristic(WATCH_NOTIFY);
        BluetoothGattDescriptor descriptor = receive == null ? null : receive.getDescriptor(CLIENT_CONFIG);
        if (descriptor == null || !connection.setCharacteristicNotification(receive, true)) return;
        if (Build.VERSION.SDK_INT >= 33) {
            batteryRequestPending = connection.writeDescriptor(descriptor,
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS;
        } else {
            descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            batteryRequestPending = connection.writeDescriptor(descriptor);
        }
        if (batteryRequestPending) {
            pairWatch.setEnabled(false);
            refresh.setEnabled(false);
            watchBattery.setText(tr("Reading watch battery…"));
            main.postDelayed(batteryTimeout, 8000);
        }
    }

    private void requestClockSync() {
        if (gatt == null || !pairedThisConnection || batteryRequestPending || clockPending || stepsPending
                || sendingGoals != null || weatherSending || cameraSending) return;
        java.time.ZonedDateTime now = java.time.ZonedDateTime.now();
        int offsetMinutes = now.getOffset().getTotalSeconds() / 60;
        int zone = offsetMinutes % 60 == 0 ? offsetMinutes / 60 : 60 + offsetMinutes / 15;
        int dateOrder = android.text.format.DateFormat.getDateFormatOrder(this)[0];
        int format = dateOrder == 'd' ? 4 : dateOrder == 'y' ? 8 : 0;
        if (!android.text.format.DateFormat.is24HourFormat(this)) format |= 1;
        byte[] localTime = {
                (byte) (now.getYear() - 2000), (byte) now.getMonthValue(), (byte) now.getDayOfMonth(),
                (byte) now.getHour(), (byte) now.getMinute(), (byte) now.getSecond(),
                (byte) zone, (byte) format
        };
        automaticClockAttempted = true;
        main.removeCallbacks(automaticClockSync);
        clockPending = true;
        syncClock.setEnabled(false);
        pairWatch.setEnabled(false);
        refresh.setEnabled(false);
        clockStatus.setText(tr("Sending phone time to the watch…"));
        main.postDelayed(clockTimeout, 8000);
        sendWatchRequest(gatt, SETTINGS_MODULE, CLOCK_COMMAND, localTime);
    }

    private String lastClockSyncText() {
        long time = getPreferences(MODE_PRIVATE).getLong("lastClockSync", 0);
        if (time == 0) return "No clock sync recorded yet.";
        java.util.Date date = new java.util.Date(time);
        return tr("Last clock sync: ") + android.text.format.DateFormat.getDateFormat(this).format(date)
                + " " + android.text.format.DateFormat.getTimeFormat(this).format(date);
    }

    private void finishClock(String message) {
        main.removeCallbacks(clockTimeout);
        clockPending = false;
        batteryWriteRemainder = null;
        batteryPacket = new byte[0];
        clockStatus.setText(tr(message));
        syncClock.setEnabled(gatt != null && pairedThisConnection && !batteryRequestPending);
        if (gatt != null && !batteryRequestPending) {
            pairWatch.setEnabled(gatt.getService(WATCH_SERVICE) != null);
            refresh.setEnabled(gatt.getService(BATTERY) != null);
        }
    }

    private static String formatSteps(int count) {
        return java.text.NumberFormat.getIntegerInstance().format(count);
    }

    private void showSteps() {
        android.content.SharedPreferences settings = getPreferences(MODE_PRIVATE);
        boolean today = java.time.LocalDate.now().toString().equals(settings.getString("stepDate", ""));
        stepMeter.update(today ? settings.getInt("todayStepTotal", -1) : -1);
        showDailyGoals();
    }

    private void requestSteps() {
        if (!cameraReplies.isEmpty()) return;
        if (gatt == null || !pairedThisConnection || batteryRequestPending || clockPending || stepsPending
                || sendingGoals != null || weatherSending || cameraSending) return;
        stepsPending = true;
        syncClock.setEnabled(false);
        pairWatch.setEnabled(false);
        refresh.setEnabled(false);
        stepsStatus.setText(tr("Reading today's steps…"));
        historyPending = true;
        main.postDelayed(historyTimeout, 20000);
        sendWatchRequest(gatt, ACTIVITY_MODULE, BEGIN_ACTIVITY_HISTORY, new byte[2]);
    }

    private void finishSteps(String message) {
        main.removeCallbacks(stepsTimeout);
        stepsPending = false;
        stepsStatus.setText(tr(message));
        boolean available = gatt != null && pairedThisConnection && !batteryRequestPending && !clockPending;
        syncClock.setEnabled(available);
        if (available) {
            pairWatch.setEnabled(true);
            refresh.setEnabled(gatt.getService(BATTERY) != null);
        }
    }

    private void scheduleGoalSync(long delay) {
        main.removeCallbacks(retryGoals);
        if (getPreferences(MODE_PRIVATE).contains(QUEUED_GOALS)) main.postDelayed(retryGoals, delay);
    }

    private void requestGoalSync() {
        if (gatt == null || !pairedThisConnection || sendingGoals != null) return;
        if (batteryRequestPending || clockPending || stepsPending || historyPending || weatherSending || cameraSending) {
            scheduleGoalSync(500);
            return;
        }
        sendingGoals = getPreferences(MODE_PRIVATE).getString(QUEUED_GOALS, null);
        if (sendingGoals == null) return;
        main.postDelayed(goalsTimeout, 6000);
        sendWatchRequest(gatt, SETTINGS_MODULE, GOALS_COMMAND,
                android.util.Base64.decode(sendingGoals, android.util.Base64.NO_WRAP));
    }

    private void finishGoalSync(boolean accepted) {
        main.removeCallbacks(goalsTimeout);
        android.content.SharedPreferences preferences = getPreferences(MODE_PRIVATE);
        if (accepted && java.util.Objects.equals(sendingGoals, preferences.getString(QUEUED_GOALS, null))) {
            preferences.edit().remove(QUEUED_GOALS).apply();
        }
        sendingGoals = null;
        updateGoalDisplay();
        scheduleGoalSync(accepted ? 350 : 30000);
    }

    private void failWatchWrite() {
        if (cameraSending) finishCameraReply(false);
        else if (weatherSending) finishWeatherSend(false);
        else if (sendingGoals != null) finishGoalSync(false);
        else if (stepsPending) finishSteps("Could not request steps.");
        else if (clockPending) finishClock("Could not send clock sync.");
        else finishWatchBattery(pairingPending ? "Could not send pairing request" : "Watch battery unavailable");
    }

    private void requestWatchPairing() {
        if (gatt == null || batteryRequestPending || clockPending || stepsPending || sendingGoals != null || weatherSending || cameraSending) return;
        android.content.SharedPreferences preferences = getPreferences(MODE_PRIVATE);
        String identity = preferences.getString("localWatchIdentity", null);
        if (identity == null) {
            identity = UUID.randomUUID().toString().replace("-", "");
            preferences.edit().putString("localWatchIdentity", identity).apply();
        }
        byte[] payload = new byte[65];
        byte[] id = identity.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] label = "GO Watch Companion".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(id, 0, payload, 0, id.length);
        System.arraycopy(label, 0, payload, 32, label.length);
        payload[64] = 1;
        pairingPending = true;
        batteryRequestPending = true;
        pairWatch.setEnabled(false);
        watchBattery.setText(tr("Approve the connection on your watch"));
        main.postDelayed(batteryTimeout, 45000);
        sendWatchRequest(gatt, PAIRING_MODULE, PAIR_COMMAND, payload);
    }

    private void beginBatterySession(BluetoothGatt connection) {
        protocolPending = true;
        sendWatchRequest(connection, PROTOCOL_MODULE, PROTOCOL_VERSION_COMMAND, new byte[]{2, 0, 0, 0});
        if (batteryRequestPending) main.postDelayed(sendBatteryAfterNegotiation, 1800);
    }

    private void sendWatchRequest(BluetoothGatt connection, int module, int command, byte[] data) {
        BluetoothGattService service = connection.getService(WATCH_SERVICE);
        BluetoothGattCharacteristic write = service == null ? null : service.getCharacteristic(WATCH_WRITE);
        if (write == null) {
            failWatchWrite();
            return;
        }
        batterySequence = (batterySequence % 65535) + 1;
        int sequence = batterySequence;
        waitingForScreenTimeoutReply = module == SETTINGS_MODULE && command == SCREEN_TIMEOUT_COMMAND;
        android.util.Log.i("GoWatchBattery", "Request " + module + "/" + command + ", sequence " + sequence);
        boolean withoutResponse = (write.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
        int type = withoutResponse ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
        batteryWriteRemainder = watchRequestFrame(module, command, sequence, data);
        writeNextWatchFragment(connection, write, type);
    }

    static byte[] watchRequestFrame(int module, int command, int sequence, byte[] data) {
        byte[] packet = new byte[24 + data.length];
        packet[0] = (byte) 0xba;
        packet[1] = (byte) 0xab;
        packet[2] = (byte) (14 + data.length);
        packet[6] = 4;
        packet[8] = 1;
        packet[16] = (byte) sequence;
        packet[17] = (byte) (sequence >>> 8);
        packet[20] = (byte) module;
        packet[21] = (byte) command;
        packet[22] = (byte) data.length;
        System.arraycopy(data, 0, packet, 24, data.length);
        int crc = crc16(packet, 18, packet.length);
        packet[14] = (byte) crc;
        packet[15] = (byte) (crc >>> 8);
        return packet;
    }

    private byte[] batteryWriteRemainder;

    private void writeNextWatchFragment(BluetoothGatt connection,
                                        BluetoothGattCharacteristic write, int type) {
        byte[] remaining = batteryWriteRemainder;
        if (remaining == null) return;
        int length = Math.min(20, remaining.length);
        byte[] fragment = java.util.Arrays.copyOf(remaining, length);
        batteryWriteRemainder = length == remaining.length ? null
                : java.util.Arrays.copyOfRange(remaining, length, remaining.length);
        if (!writeBatteryPacket(connection, write, fragment, type)) {
            failWatchWrite();
        }
    }

    static boolean writeBatteryPacket(BluetoothGatt connection, BluetoothGattCharacteristic write,
                                       byte[] data, int type) {
        if (Build.VERSION.SDK_INT >= 33) {
            return connection.writeCharacteristic(write, data, type) == BluetoothStatusCodes.SUCCESS;
        }
        write.setWriteType(type);
        write.setValue(data);
        return connection.writeCharacteristic(write);
    }

    static int crc16(byte[] data, int start, int end) {
        int crc = 0;
        for (int index = start; index < end; index++) {
            crc ^= data[index] & 255;
            for (int bit = 0; bit < 8; bit++) crc = (crc >>> 1) ^ ((crc & 1) == 0 ? 0 : 0xa001);
        }
        return crc;
    }

    static int unsignedShort(byte[] data, int index) {
        return (data[index] & 255) | ((data[index + 1] & 255) << 8);
    }

    private void receiveWatchBattery(BluetoothGatt connection, byte[] fragment) {
        if ((!batteryRequestPending && !clockPending && !pairedThisConnection) || fragment == null || fragment.length == 0) return;
        if (batteryPacket.length == 0 && (fragment[0] & 255) != 0xba) return;
        int offset = batteryPacket.length;
        batteryPacket = java.util.Arrays.copyOf(batteryPacket, offset + fragment.length);
        System.arraycopy(fragment, 0, batteryPacket, offset, fragment.length);
        if (batteryPacket.length < 18) return;
        int length = unsignedShort(batteryPacket, 2) + 10;
        if (unsignedShort(batteryPacket, 0) != 0xabba || length < 18 || length > 512) {
            batteryPacket = new byte[0];
            return;
        }
        if (batteryPacket.length < length) return;
        android.util.Log.i("GoWatchBattery", "Watch packet received, length " + length);
        byte[] packet = batteryPacket;
        batteryPacket = new byte[0];
        if (length == 18 && packet.length == length && packet[12] == 1
                && unsignedShort(packet, 16) == batterySequence) {
            android.util.Log.i("GoWatchBattery", "Sequence " + batterySequence
                    + (packet[13] == 0 ? " accepted" : " rejected"));
            if (cameraSending) {
                if (!waitingForScreenTimeoutReply || packet[13] != 0) finishCameraReply(packet[13] == 0);
            }
            else if (weatherSending) finishWeatherSend(packet[13] == 0);
            else if (sendingGoals != null) finishGoalSync(packet[13] == 0);
        }
        if (packet.length != length || length < 24
                || unsignedShort(packet, 14) != crc16(packet, 18, length)) return;
        int module = packet[20] & 255;
        if (module == ACTIVITY_MODULE && (packet[21] & 255) == ACTIVITY_HISTORY_PAGE) {
            if (historyPending) acceptHistoryPage(connection, packet);
            return;
        }
        if (module == ACTIVITY_MODULE && (packet[21] & 255) == END_ACTIVITY_HISTORY && historyPending) {
            acknowledgeWatchPacket(connection, packet);
            endHistory(true);
            return;
        }
        acknowledgeWatchPacket(connection, packet);
        android.util.Log.i("GoWatchBattery", "Reply " + module + "/" + (packet[21] & 255));
        if (module == SETTINGS_MODULE && (packet[21] & 255) == SET_ALTIMETER_PRESSURE && length == 24) {
            if (pairedThisConnection) answerAltimeterRequest();
            return;
        }
        if (module == WatchNotifications.MODULE && notificationIconIndex >= 0) {
            int reply = packet[21] & 255;
            if (reply == 1 || reply == 2) {
                main.removeCallbacks(notificationIconTimeout);
                if (reply == 1) {
                    notificationIconIndex++;
                    main.postDelayed(this::uploadNotificationIcon, 300);
                } else finishNotificationIcons(false);
                return;
            }
        }
        if (module == SETTINGS_MODULE && (packet[21] & 255) == SCREEN_TIMEOUT_COMMAND) {
            int reply = packet.length == 25 ? packet[24] & 255 : -1;
            android.util.Log.i("GoWatchDisplay", "Timeout reply value: " + reply);
            if (cameraSending && waitingForScreenTimeoutReply) {
                waitingForScreenTimeoutReply = false;
                finishCameraReply(reply >= 0);
            }
            return;
        }
        if (module == ALARM_MODULE && (packet[21] & 255) == SYNC_ALARMS && alarmSyncPending) {
            main.removeCallbacks(alarmTimeout);
            alarmSyncPending = false;
            if (packet.length > 24 && (packet[24] & 255) == ALARM_SLOTS) {
                getPreferences(MODE_PRIVATE).edit().putInt("alarmSyncedRevision", sendingAlarmRevision).apply();
                alarmStatus.setText(tr("Alarms synced to watch."));
                requestAlarmSync(false);
            } else alarmStatus.setText(tr("The watch did not accept the alarm list."));
            return;
        }
        if (module == EMOTION_MODULE && pairedThisConnection) {
            receiveEmotionPulse(packet[21] & 255, packet);
            return;
        }
        if (module == WatchCamera.MODULE && pairedThisConnection) {
            receiveCameraCommand(packet[21] & 255);
            return;
        }
        if (module == WatchConnectionService.CALL_MODULE && pairedThisConnection) {
            int command = packet[21] & 255;
            if (watchService != null && (command == WatchConnectionService.CALL_ANSWER
                    || command == WatchConnectionService.CALL_REJECT)) watchService.controlCall(command);
            return;
        }
        if (module == WatchMedia.MODULE && pairedThisConnection) {
            int command = packet[21] & 255;
            int size = unsignedShort(packet, 22);
            if (size > packet.length - 24 || !WatchMedia.accepts(command, size)) return;
            if (command == WatchMedia.OPEN && size > 0 && packet[24] == 0) return;
            WatchMedia.handle(this, command, size > 0 ? packet[24] & 255 : -1);
            if (command == WatchMedia.OPEN || command >= WatchMedia.LOUDER)
                queueAccessoryReply(module, WatchMedia.VOLUME, WatchMedia.volume(this));
            if (command < WatchMedia.LOUDER)
                main.postDelayed(() -> {
                    if (gatt == connection) queueAccessoryReply(module, WatchMedia.PLAY_STATE, WatchMedia.state(this));
                }, 350);
            return;
        }
        if (module == WatchConnectionService.FIND_MODULE && pairedThisConnection) {
            int command = packet[21] & 255;
            if (command == FIND_WATCH_RESULT || command == FIND_WATCH_CANCEL) setFindingWatch(false);
            else if (watchService != null) watchService.findPhone(command);
            return;
        }
        if (module == WatchWeather.MODULE && pairedThisConnection) {
            int command = packet[21] & 255;
            if (command >= WatchWeather.LOCATION && command <= WatchWeather.OVERVIEW
                    && unsignedShort(packet, 22) == 0) queueWeather(command);
            return;
        }
        if (module == PROTOCOL_MODULE && protocolPending && packet[21] == PROTOCOL_VERSION_COMMAND) {
            protocolConfirmed = true;
            android.util.Log.i("GoWatchBattery", "Watch returned a protocol version response");
        }
        if (module != SETTINGS_MODULE && module != PAIRING_MODULE && module != ACTIVITY_MODULE) return;
        for (int entry = 21; entry + 3 < length;) {
            int command = packet[entry] & 255;
            int size = unsignedShort(packet, entry + 1);
            int body = entry + 3;
            if (body + size > length) return;
            if (module == ACTIVITY_MODULE && command == LIVE_ACTIVITY && pairedThisConnection
                    && size >= 28 && size % 28 == 0) {
                java.nio.ByteBuffer data = java.nio.ByteBuffer.wrap(packet).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                int record = body + size - 28;
                long count = Integer.toUnsignedLong(data.getInt(record + 8));
                if (count <= Integer.MAX_VALUE) {
                    String message = "Latest activity: " + formatSteps((int) count) + " steps";
                    liveStepsStatus.setText(tr(message));
                    android.util.Log.i("GoWatchBattery", "Live step segment received");
                }
            }
            if (module == ACTIVITY_MODULE && command == STEP_SUMMARY && pairedThisConnection && size >= 16) {
                java.nio.ByteBuffer summary = java.nio.ByteBuffer.wrap(packet, body, size)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN);
                long total = Integer.toUnsignedLong(summary.getInt());
                int calories = summary.getInt();
                float distanceMeters = summary.getFloat();
                int activeSeconds = summary.getInt();
                if (activeSeconds >= 0 && activeSeconds <= 25 * 3600) {
                    lastActiveSummaryAt = android.os.SystemClock.elapsedRealtime();
                    saveActiveTime(activeSeconds);
                }
                if (Float.isFinite(distanceMeters) && distanceMeters >= 0 && distanceMeters <= Integer.MAX_VALUE) {
                    lastDistanceSummaryAt = android.os.SystemClock.elapsedRealtime();
                    saveDistance(distanceMeters);
                }
                if (calories >= 0) {
                    lastCalorieSummaryAt = android.os.SystemClock.elapsedRealtime();
                    saveCalories(calories);
                }
                if (total <= Integer.MAX_VALUE) {
                    getPreferences(MODE_PRIVATE).edit().putInt("todayStepTotal", (int) total)
                            .putString("stepDate", java.time.LocalDate.now().toString()).apply();
                    if (stepsPending) finishSteps("Synced from your watch.");
                    else stepsStatus.setText(tr("Synced from your watch."));
                    showSteps();
                }
                return;
            }
            boolean bindingReply = command == PAIR_COMMAND && pairingPending && size >= 1;
            boolean resumeReply = command == RESUME_COMMAND && resumePending && size == 1;
            if (module == PAIRING_MODULE && (bindingReply || resumeReply)) {
                int result = packet[body] & 255;
                android.util.Log.i("GoWatchBattery", "Pairing result " + result);
                if (result != 0) {
                    finishWatchBattery(bindingReply ? "Watch declined the pairing request"
                            : "Watch pairing needs approval");
                    return;
                }
                pairingPending = false;
                resumePending = false;
                pairedThisConnection = true;
                pairSelectedWatch = false;
                getPreferences(MODE_PRIVATE).edit().putString("selectedWatchAddress",
                        connection.getDevice().getAddress()).apply();
                screenTimeout.setEnabled(true);
                queueAccessoryReply(SETTINGS_MODULE, WatchLanguage.LIST, new byte[0]);
                if (finderResultPending) stopPhoneFinder();
                if (watchService != null) {
                    watchService.approveCameraLink(connection);
                    WatchNotifications.refreshWatch();
                    if (watchService.takeCameraRequest()) {
                        if (visible) receiveCameraCommand(WatchCamera.OPEN);
                        else openCameraOnResume = true;
                    }
                }
                watchBattery.setText(tr("Paired. Reading watch battery…"));
                main.removeCallbacks(batteryTimeout);
                main.postDelayed(batteryTimeout, 12000);
                main.postDelayed(sendBatteryAfterNegotiation, 1200);
                return;
            }
            if (module == SETTINGS_MODULE && command == WATCH_FACE && pairedThisConnection && size >= 6) {
                int faceId = packet[body] & 255;
                int layout = WatchFaceArtwork.layout(faceId);
                if (layout >= 0) {
                    byte[] confirmed = new byte[12];
                    System.arraycopy(packet, body, confirmed, 0, Math.min(12, size));
                    boolean matchesRequest = requestedWatchFace != null
                            && java.util.Arrays.equals(java.util.Arrays.copyOf(confirmed, 6),
                                    java.util.Arrays.copyOf(requestedWatchFace, 6));
                    if (size < 12 && matchesRequest) {
                        System.arraycopy(requestedWatchFace, 8, confirmed, 8, 4);
                    }
                    if (faceImage == null) requestedWatchFace = null;
                    watchFaceSettings.put(layout, confirmed);
                    renderWatchFaces(faceId);
                }
                if (faceImage == null) {
                    watchFaceStatus.setText(tr("Dial confirmed."));
                }
                android.util.Log.i("GoWatchFaces", "Watch reports face " + (packet[body] & 255)
                        + ", style " + (packet[body + 1] & 255)
                        + " with background type " + (packet[body + 2] & 255)
                        + ", variant " + (packet[body + 4] & 255));
                return;
            }
            if (module == SETTINGS_MODULE && command == WATCH_FACE_LIST && pairedThisConnection) {
                readWatchFaces(packet, body, size);
                return;
            }
            if (module == SETTINGS_MODULE && command == WatchLanguage.LIST && pairedThisConnection) {
                readWatchLanguages(packet, body, size);
                return;
            }
            if (module == SETTINGS_MODULE && command == CLOCK_COMMAND && clockPending && size == 1) {
                int result = packet[body] & 255;
                android.util.Log.i("GoWatchBattery", "Clock sync result " + result);
                if (result == 1) {
                    getPreferences(MODE_PRIVATE).edit()
                            .putLong("lastClockSync", System.currentTimeMillis()).apply();
                    finishClock(lastClockSyncText());
                    main.postDelayed(automaticStepSync, 550);
                } else {
                    finishClock("The watch did not confirm the time.");
                }
                return;
            }
            if (module == SETTINGS_MODULE && command == BATTERY_COMMAND && batteryRequestPending
                    && !pairingPending && !resumePending && (size == 1 || size == 3)) {
                int bars = packet[body] & 255;
                if (bars > 6) return;
                boolean charging = size == 3 && packet[body + 1] == 1;
                getPreferences(MODE_PRIVATE).edit().putInt("lastNativeBatteryLevel", bars).apply();
                finishWatchBattery("Watch battery"
                        + (charging ? " · Charging" : ""));
                return;
            }
            entry = body + size;
        }
    }

    private void acceptHistoryPage(BluetoothGatt connection, byte[] packet) {
        int size = unsignedShort(packet, 22);
        if (size < 2 || size != packet.length - 24) return;
        int type = unsignedShort(packet, 24);
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        long cutoff = watchSeconds(oldestHistoryDay(zone).atStartOfDay(zone));
        byte[] retained = retainHistoryRecords(packet, type, cutoff);
        try {
            if (retained != null) {
                byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(packet);
                String name = android.util.Base64.encodeToString(digest,
                        android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE);
                java.io.File folder = new java.io.File(getFilesDir(), "watch-history");
                if (!folder.isDirectory() && !folder.mkdirs()) throw new java.io.IOException("History directory");
                android.util.AtomicFile file = new android.util.AtomicFile(new java.io.File(folder, name));
                if (!file.getBaseFile().exists()) writeHistoryPage(file, retained);
            }
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException failure) {
            android.util.Log.w("GoWatchBattery", "Could not save history page", failure);
            return;
        }
        acknowledgeWatchPacket(connection, packet);
        main.removeCallbacks(historyTimeout);
        main.postDelayed(historyTimeout, 20000);
        main.postDelayed(() -> requestNextHistoryPage(connection, type), 350);
    }

    private void requestNextHistoryPage(BluetoothGatt connection, int type) {
        if (!historyPending || gatt != connection) return;
        if (cameraSending || queuedEmotionReplies != 0 || batteryWriteRemainder != null) {
            main.postDelayed(() -> requestNextHistoryPage(connection, type), 200);
            return;
        }
        sendWatchRequest(connection, ACTIVITY_MODULE, ACTIVITY_HISTORY_PAGE,
                new byte[]{(byte) type, (byte) (type >>> 8)});
    }

    private static java.time.LocalDate oldestHistoryDay(java.time.ZoneId zone) {
        return java.time.LocalDate.now(zone).minusDays(HISTORY_DAYS - 1);
    }

    private static void writeHistoryPage(android.util.AtomicFile file, byte[] packet) throws java.io.IOException {
        java.io.FileOutputStream stream = file.startWrite();
        try {
            stream.write(packet);
            file.finishWrite(stream);
        } catch (java.io.IOException failure) {
            file.failWrite(stream);
            throw failure;
        }
    }

    // History pages may straddle midnight. Keep individual in-window records.
    static byte[] retainHistoryRecords(byte[] packet, int type, long cutoff) {
        int recordSize;
        switch (type) {
            case 0: recordSize = 12; break;
            case 1: recordSize = 28; break;
            case 2: recordSize = 8; break;
            default: return packet;
        }
        if (packet.length < 26 || (packet.length - 26) % recordSize != 0) return packet;
        java.nio.ByteBuffer source = java.nio.ByteBuffer.wrap(packet).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        byte[] retained = packet.clone();
        java.nio.ByteBuffer output = java.nio.ByteBuffer.wrap(retained).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        boolean trimmedSleep = false;
        int next = 26;
        for (int record = 26; record < packet.length; record += recordSize) {
            long start = Integer.toUnsignedLong(source.getInt(record));
            if (start < cutoff && (type != 0 || Integer.toUnsignedLong(source.getInt(record + 4)) <= cutoff))
                continue;
            System.arraycopy(packet, record, retained, next, recordSize);
            if (start < cutoff) {
                output.putInt(next, (int) cutoff);
                trimmedSleep = true;
            }
            next += recordSize;
        }
        if (next == 26) return null;
        if (next == packet.length && !trimmedSleep) return packet;
        output.putShort(2, (short) (next - 10));
        output.putShort(22, (short) (next - 24));
        output.putShort(14, (short) crc16(retained, 18, next));
        return java.util.Arrays.copyOf(retained, next);
    }

    private void countStoredActivityPages() {
        chartSegments.clear();
        timelineRecords.clear();
        heartRecords.clear();
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        java.time.LocalDate today = java.time.LocalDate.now(zone);
        java.time.LocalDate oldest = oldestHistoryDay(zone);
        long cutoff = watchSeconds(oldest.atStartOfDay(zone));
        if (historyDate != null && historyDate.isBefore(oldest)) historyDate = oldest;
        if (savedHeartSeconds < cutoff) {
            savedHeartSeconds = -1;
            savedHeartBpm = 0;
        }
        java.time.LocalDate selectedDay = historyDate == null ? today : historyDate;
        historyStart = watchSeconds(selectedDay.atStartOfDay(zone));
        historyEnd = watchSeconds(selectedDay.plusDays(1).atStartOfDay(zone));
        sleepStart = watchSeconds(today.minusDays(1).atTime(12, 0).atZone(zone));
        long sleepEnd = watchSeconds(today.atTime(12, 0).atZone(zone));
        sleepStates = new byte[(int) (sleepEnd - sleepStart)];
        dailySegments.clear();
        dailyCalorieSegments.clear();
        dailyDistanceSegments.clear();
        dailyActiveSegments.clear();
        java.io.File folder = new java.io.File(getFilesDir(), "watch-history");
        java.io.File[] pages = folder.listFiles();
        if (pages != null) for (java.io.File page : pages) {
            if (!page.isFile() || page.length() < 26 || page.length() > 512) continue;
            try {
                byte[] packet = java.nio.file.Files.readAllBytes(page.toPath());
                int size = unsignedShort(packet, 22);
                int type = unsignedShort(packet, 24);
                if (size != packet.length - 24) continue;
                byte[] retained = retainHistoryRecords(packet, type, cutoff);
                if (retained == null) {
                    java.nio.file.Files.deleteIfExists(page.toPath());
                    continue;
                }
                if (retained != packet) {
                    writeHistoryPage(new android.util.AtomicFile(page), retained);
                    packet = retained;
                    size = packet.length - 24;
                }
                countActivityPage(packet, type, size);
                if (type == 0) readSleepPage(packet, size);
                readSavedHeartPage(packet, type, size);
            } catch (java.io.IOException unavailable) {
                android.util.Log.w("GoWatchBattery", "Could not read a saved activity page");
            }
        }
        updateActivityCharts(today, zone);
        int asleep = 0;
        boolean recorded = false;
        for (byte stage : sleepStates) {
            recorded |= stage != 0;
            if (stage == 1 || stage == 2) asleep++;
        }
        sleepMeter.update(recorded ? asleep : -1);
        sleepChart.invalidate();
        updateHistoryViews(selectedDay);
        clearExpiredHeartMeasurement(cutoff);
    }

    private java.time.LocalDate historyDate;
    private long historyStart, historyEnd;
    private final java.util.TreeMap<Long, Integer> heartRecords = new java.util.TreeMap<>();
    private final java.util.TreeMap<Long, long[]> timelineRecords = new java.util.TreeMap<>();
    private LinearLayout historyActivity, historyHeart;
    private Button historyDay;
    private TextView heartRange;
    private HeartHistoryChart heartHistoryChart;

    private void addHistoryViews(LinearLayout parent) {
        LinearLayout tabs = new LinearLayout(this);
        parent.addView(tabs);
        for (String title : new String[]{"Activity", "Heart rate"}) {
            Button tab = new Button(this);
            tab.setText(tr(title));
            tab.setAllCaps(false);
            tabs.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
            tab.setOnClickListener(v -> {
                boolean heart = title.equals("Heart rate");
                historyActivity.setVisibility(heart ? View.GONE : View.VISIBLE);
                historyHeart.setVisibility(heart ? View.VISIBLE : View.GONE);
            });
        }
        historyDay = new Button(this);
        historyDay.setAllCaps(false);
        historyDay.setText(tr("Today"));
        parent.addView(historyDay);
        historyDay.setOnClickListener(v -> {
            java.time.LocalDate date = historyDate == null ? java.time.LocalDate.now() : historyDate;
            android.app.DatePickerDialog picker = new android.app.DatePickerDialog(this, (widget, year, month, day) -> {
                java.time.LocalDate chosen = java.time.LocalDate.of(year, month + 1, day);
                historyDate = chosen.equals(java.time.LocalDate.now()) ? null : chosen;
                countStoredActivityPages();
            }, date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth());
            java.time.ZoneId zone = java.time.ZoneId.systemDefault();
            picker.getDatePicker().setMinDate(oldestHistoryDay(zone).atStartOfDay(zone).toInstant().toEpochMilli());
            picker.getDatePicker().setMaxDate(System.currentTimeMillis());
            picker.show();
        });
        historyActivity = column();
        parent.addView(historyActivity);
        historyHeart = column();
        parent.addView(historyHeart);
        historyHeart.setVisibility(View.GONE);
        LinearLayout panel = card(historyHeart, Color.WHITE);
        section(panel, "Heart-rate history");
        heartRange = label(panel, "No saved readings", 17);
        heartHistoryChart = new HeartHistoryChart();
        panel.addView(heartHistoryChart, new LinearLayout.LayoutParams(-1, dp(236)));
    }

    private void updateHistoryViews(java.time.LocalDate date) {
        historyDay.setText(tr(date.equals(java.time.LocalDate.now()) ? "Today"
                : date.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))));
        historyActivity.removeAllViews();
        if (timelineRecords.isEmpty()) label(historyActivity, "No activity recorded for this day.", 15);
        java.text.DateFormat clock = android.text.format.DateFormat.getTimeFormat(this);
        if (!timelineRecords.isEmpty() && date.equals(java.time.LocalDate.now())) {
            TextView now = label(historyActivity, "Now", 13);
            now.setPadding(dp(12), dp(4), 0, dp(4));
        }
        for (long[] sample : timelineRecords.descendingMap().values()) {
            int activity = (int) sample[5];
            String title = activity == 1 ? "Walking" : activity == 2 ? "Running" : "Climbing";
            int color = activity == 1 ? 0xff08769d : activity == 2 ? 0xffa24c0e : 0xff7944ac;
            String start = clock.format(java.util.Date.from(WATCH_EPOCH.plusSeconds(sample[0])));
            String end = clock.format(java.util.Date.from(WATCH_EPOCH.plusSeconds(sample[1])));
            int seconds = (int) (sample[1] - sample[0]);
            int meters = Math.round(Float.intBitsToFloat((int) sample[4]));
            addTimelineEntry(title, color, start, end, seconds, (int) sample[2], meters);
        }
        if (heartRecords.isEmpty()) heartRange.setText(tr("No saved readings for this day."));
        else heartRange.setText(tr(tr("Low ") + java.util.Collections.min(heartRecords.values()) + " bpm   ·   High "
                + java.util.Collections.max(heartRecords.values()) + " bpm"));
        heartHistoryChart.setContentDescription(heartRange.getText() + " · " + heartRecords.size() + " readings");
        heartHistoryChart.invalidate();
    }

    private void addTimelineEntry(String title, int color, String start, String end,
                                  int seconds, int steps, int meters) {
        LinearLayout row = new LinearLayout(this);
        historyActivity.addView(row, new LinearLayout.LayoutParams(-1, -2));
        View rail = new View(this) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override protected void onDraw(Canvas canvas) {
                float x = getWidth() / 2f;
                float y = getHeight() / 2f;
                int halfHeight = dp(8 + Math.min(28, seconds / 180));
                paint.setColor(0xffb8cbd8);
                paint.setStrokeWidth(dp(2));
                canvas.drawLine(x, 0, x, getHeight(), paint);
                paint.setColor(color);
                canvas.drawRoundRect(x - dp(6), y - halfHeight, x + dp(6), y + halfHeight,
                        dp(6), dp(6), paint);
            }
        };
        row.addView(rail, new LinearLayout.LayoutParams(dp(40), -1));
        LinearLayout details = card(row, Color.WHITE);
        details.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        details.setPadding(dp(12), dp(9), dp(12), dp(9));
        label(details, start + " – " + end, 13);
        TextView name = label(details, title, 22);
        name.setTextColor(color);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        String distance = meters < 1000 ? formatSteps(meters) + " m" : formatDistance(meters) + " km";
        label(details, formatActiveSeconds(seconds) + "  ·  " + distance + "  ·  " + formatSteps(steps) + " steps", 14);
    }

    private final class HeartHistoryChart extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        HeartHistoryChart() { super(MainActivity.this); }

        @Override protected void onDraw(Canvas canvas) {
            float left = dp(36), right = getWidth() - dp(12), top = dp(10), bottom = getHeight() - dp(26);
            if (right <= left || bottom <= top || historyEnd <= historyStart) return;
            paint.setTextSize(dp(11));
            for (int bpm = 0; bpm <= 240; bpm += 60) {
                float y = bottom - (bottom - top) * bpm / 240f;
                paint.setColor(0xffdce8f1);
                canvas.drawLine(left, y, right, y, paint);
                paint.setColor(0xff415b6e);
                canvas.drawText(Integer.toString(bpm), 0, y + dp(4), paint);
            }
            paint.setColor(0xffad3567);
            java.time.ZoneId zone = java.time.ZoneId.systemDefault();
            for (java.util.Map.Entry<Long, Integer> reading : heartRecords.entrySet()) {
                java.time.LocalTime time = WATCH_EPOCH.plusSeconds(reading.getKey()).atZone(zone).toLocalTime();
                float x = left + (right - left) * time.toSecondOfDay() / 86400f;
                float y = bottom - (bottom - top) * reading.getValue() / 240f;
                canvas.drawCircle(x, y, dp(4), paint);
            }
            canvas.save();
            canvas.translate(left - dp(12), 0);
            drawTimeAxis(canvas, paint, (int) (right - left) + dp(24), getHeight(), new String[]{"0", "6", "12", "18", "24"});
            canvas.restore();
        }
    }

    private long watchSeconds(java.time.ZonedDateTime time) {
        return time.toEpochSecond() - WATCH_EPOCH.getEpochSecond();
    }

    private void readSleepPage(byte[] packet, int size) {
        if (size < 14 || (size - 2) % 12 != 0) return;
        java.nio.ByteBuffer data = java.nio.ByteBuffer.wrap(packet).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int record = 26; record + 12 <= packet.length; record += 12) {
            byte stage = packet[record + 8];
            if (stage < 1 || stage > 3) continue;
            long start = Math.max(0, Integer.toUnsignedLong(data.getInt(record)) - sleepStart);
            long end = Math.min(sleepStates.length, Integer.toUnsignedLong(data.getInt(record + 4)) - sleepStart);
            for (int second = (int) Math.min(start, sleepStates.length); second < end; second++) {
                // Prefer awake over sleep if two stored pages disagree on the same interval.
                sleepStates[second] = (byte) Math.max(sleepStates[second], stage);
            }
        }
    }

    private void updateActivityCharts(java.time.LocalDate today, java.time.ZoneId zone) {
        long[] boundaries = new long[25];
        for (int hour = 0; hour < boundaries.length; hour++) {
            boundaries[hour] = watchSeconds(today.atStartOfDay().plusHours(hour).atZone(zone));
        }
        double[][] values = new double[4][24];
        for (long[] segment : chartSegments.values()) {
            long start = segment[0];
            long end = Math.max(start + 1, segment[1]);
            for (int hour = 0; hour < 24; hour++) {
                long overlap = Math.min(end, boundaries[hour + 1]) - Math.max(start, boundaries[hour]);
                if (overlap <= 0) continue;
                double fraction = overlap / (double) (end - start);
                values[0][hour] += segment[2] * fraction;
                values[1][hour] += segment[3] * fraction;
                values[2][hour] += Float.intBitsToFloat((int) segment[4]) * fraction;
                if (segment[5] != 0) values[3][hour] += overlap;
            }
        }
        for (int metric = 0; metric < hourlyCharts.length; metric++) hourlyCharts[metric].update(values[metric]);
    }

    private void countActivityPage(byte[] packet, int type, int size) {
        if (type == 1 && (size - 2) % 28 == 0) {
            java.nio.ByteBuffer data = java.nio.ByteBuffer.wrap(packet).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            java.time.ZoneId zone = java.time.ZoneId.systemDefault();
            java.time.LocalDate today = java.time.LocalDate.now(zone);
            long first = today.atStartOfDay(zone).toEpochSecond() - WATCH_EPOCH.getEpochSecond();
            long next = today.plusDays(1).atStartOfDay(zone).toEpochSecond() - WATCH_EPOCH.getEpochSecond();
            for (int record = 26; record + 28 <= packet.length; record += 28) {
                long start = Integer.toUnsignedLong(data.getInt(record));
                long end = Integer.toUnsignedLong(data.getInt(record + 4));
                int count = data.getInt(record + 8);
                int calories = data.getInt(record + 12);
                float distanceMeters = data.getFloat(record + 16);
                int activity = packet[record + 23] & 255;
                long segment = (start << 8) | activity;
                // The watch classifies walking, running and climbing as daily movement.
                long secondsToday = Math.min(end, next) - Math.max(start, first);
                boolean active = activity == 1 || activity == 2 || (activity >= 13 && activity <= 16);
                if (active && start >= historyStart && start < historyEnd && end >= start && end - start <= 86400) {
                    float meters = Float.isFinite(distanceMeters) ? Math.max(0, distanceMeters) : 0;
                    long[] sample = {start, end, Math.max(0, count), Math.max(0, calories),
                            Float.floatToIntBits(meters), activity};
                    timelineRecords.merge(segment, sample, (previous, current) ->
                            current[1] > previous[1] || (current[1] == previous[1] && current[2] > previous[2])
                                    ? current : previous);
                }
                if (secondsToday > 0 && active) {
                    dailyActiveSegments.merge(segment, (int) secondsToday, Math::max);
                }
                if (start < next && Math.max(start + 1, end) > first) {
                    float meters = Float.isFinite(distanceMeters) ? Math.max(0, distanceMeters) : 0;
                    long[] sample = {start, end, Math.max(0, count), Math.max(0, calories),
                            Float.floatToIntBits(meters), active && end > start ? 1 : 0};
                    chartSegments.merge(segment, sample, (previous, current) -> current[1] > previous[1]
                            || (current[1] == previous[1] && current[2] > previous[2]) ? current : previous);
                }
                if (start < first || start >= next) continue;
                if (count > 0) dailySegments.merge(segment, count, Math::max);
                if (calories >= 0) dailyCalorieSegments.merge(segment, calories, Math::max);
                if (Float.isFinite(distanceMeters) && distanceMeters >= 0)
                    dailyDistanceSegments.merge(segment, distanceMeters, Math::max);
            }
        }
    }

    private void readSavedHeartPage(byte[] packet, int type, int size) {
        if (type != 2 || size < 10 || (size - 2) % 8 != 0) return;
        java.nio.ByteBuffer data = java.nio.ByteBuffer.wrap(packet).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        long now = java.time.Instant.now().getEpochSecond() - WATCH_EPOCH.getEpochSecond();
        for (int record = 26; record + 8 <= packet.length; record += 8) {
            long time = Integer.toUnsignedLong(data.getInt(record));
            int bpm = packet[record + 4] & 255;
            boolean continuous = packet[record + 7] == 1;
            if (!continuous && bpm > 0 && bpm <= 240 && time >= historyStart && time < historyEnd && time <= now + 60)
                heartRecords.merge(time, bpm, Math::max);
            if (!continuous && bpm > 0 && time > savedHeartSeconds && time <= now + 60) {
                savedHeartSeconds = time;
                savedHeartBpm = bpm;
            }
        }
    }

    private void showSavedHeart() {
        android.content.SharedPreferences history = getPreferences(MODE_PRIVATE);
        long seconds = history.getLong("savedHeartSeconds", -1);
        int bpm = history.getInt("savedHeartBpm", 0);
        if (seconds < 0 || bpm <= 0) return;
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        if (clearExpiredHeartMeasurement(watchSeconds(oldestHistoryDay(zone).atStartOfDay(zone)))) return;
        java.util.Date date = java.util.Date.from(WATCH_EPOCH.plusSeconds(seconds));
        pulseMeter.update(bpm);
        savedHeart.setText(tr(tr("Saved watch measurement · ")
                + android.text.format.DateFormat.getDateFormat(this).format(date) + " "
                + android.text.format.DateFormat.getTimeFormat(this).format(date)));
    }

    private boolean clearExpiredHeartMeasurement(long cutoff) {
        android.content.SharedPreferences history = getPreferences(MODE_PRIVATE);
        long previous = history.getLong("savedHeartSeconds", -1);
        if (previous < 0 || previous >= cutoff) return false;
        history.edit().remove("savedHeartSeconds").remove("savedHeartBpm").apply();
        pulseMeter.update(-1);
        savedHeart.setText(tr("No saved watch measurement yet."));
        return true;
    }

    private void endHistory(boolean complete) {
        main.removeCallbacks(historyTimeout);
        historyPending = false;
        countStoredActivityPages();
        if (savedHeartSeconds >= 0) {
            getPreferences(MODE_PRIVATE).edit().putLong("savedHeartSeconds", savedHeartSeconds)
                    .putInt("savedHeartBpm", savedHeartBpm).apply();
            showSavedHeart();
        }
        if (complete && (!dailySegments.isEmpty() || (!dailyDistanceSegments.isEmpty()
                && !java.time.LocalDate.now().toString().equals(getPreferences(MODE_PRIVATE).getString("stepDate", ""))))) {
            long total = 0;
            for (int count : dailySegments.values()) total += count;
            if (total <= Integer.MAX_VALUE) {
                android.content.SharedPreferences settings = getPreferences(MODE_PRIVATE);
                String today = java.time.LocalDate.now().toString();
                settings.edit().putInt("todayStepTotal", (int) total)
                        .putString("stepDate", today).apply();
                showSteps();
            }
        }
        if (complete && !dailyCalorieSegments.isEmpty()
                && (lastCalorieSummaryAt < 0 || android.os.SystemClock.elapsedRealtime() - lastCalorieSummaryAt >= 30000)) {
            long calories = 0;
            for (int value : dailyCalorieSegments.values()) calories += value;
            saveCalories(calories);
        }
        if (complete && !dailyDistanceSegments.isEmpty()
                && (lastDistanceSummaryAt < 0 || android.os.SystemClock.elapsedRealtime() - lastDistanceSummaryAt >= 30000)) {
            double meters = 0;
            for (float value : dailyDistanceSegments.values()) meters += value;
            saveDistance(meters);
        }
        if (complete && (!dailyActiveSegments.isEmpty() || !dailyDistanceSegments.isEmpty())
                && (lastActiveSummaryAt < 0 || android.os.SystemClock.elapsedRealtime() - lastActiveSummaryAt >= 30000)) {
            long seconds = 0;
            for (int value : dailyActiveSegments.values()) seconds += value;
            saveActiveTime(seconds);
        }
        finishSteps(complete ? "Steps from records this app has synced." : "Daily steps could not finish syncing.");
        main.postDelayed(startLiveSteps, 600);
    }

    private void acknowledgeWatchPacket(BluetoothGatt connection, byte[] received) {
        if (batteryWriteRemainder == null) acknowledgeWatchFrame(connection, received);
    }

    static void acknowledgeWatchFrame(BluetoothGatt connection, byte[] received) {
        BluetoothGattService service = connection.getService(WATCH_SERVICE);
        BluetoothGattCharacteristic write = service == null ? null : service.getCharacteristic(WATCH_WRITE);
        if (write == null) return;
        byte[] ack = new byte[18];
        ack[0] = (byte) 0xba;
        ack[1] = (byte) 0xab;
        ack[2] = 8;
        ack[6] = received[8];
        ack[7] = received[9];
        ack[8] = 1;
        ack[12] = 1;
        ack[16] = received[16];
        ack[17] = received[17];
        int type = (write.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
        writeBatteryPacket(connection, write, ack, type);
    }

    private int storedBatteryLevel() {
        return getPreferences(MODE_PRIVATE).getInt("lastNativeBatteryLevel", -1);
    }

    private String lastBatteryText() {
        return storedBatteryLevel() < 0 ? "Watch battery unavailable" : "Last battery reading";
    }

    private final class BatteryBars extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int level;

        BatteryBars() {
            super(MainActivity.this);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        }

        void update(int level) {
            this.level = level;
            setVisibility(level < 0 ? View.GONE : View.VISIBLE);
            setContentDescription(Math.max(0, level - 1) + " of 5 battery bars");
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            int filled = Math.max(0, level - 1);
            float width = (getWidth() - dp(12)) / 5f;
            for (int index = 0; index < 5; index++) {
                float left = index * (width + dp(3));
                paint.setColor(index < filled ? 0xff08769d : 0xffa8c0cc);
                canvas.drawRoundRect(left, 0, left + width, getHeight(), dp(2), dp(2), paint);
            }
        }
    }

    private void finishWatchBattery(String message) {
        main.removeCallbacks(batteryTimeout);
        main.removeCallbacks(sendBatteryAfterNegotiation);
        protocolPending = false;
        pairingPending = false;
        resumePending = false;
        batteryRequestPending = false;
        batteryPacket = new byte[0];
        batteryWriteRemainder = null;
        watchBattery.setText(tr(message));
        batteryBars.update(storedBatteryLevel());
        syncClock.setEnabled(gatt != null && pairedThisConnection);
        if (gatt != null && pairedThisConnection) {
            clockStatus.setText(tr(lastClockSyncText()));
            if (!automaticClockAttempted) main.postDelayed(automaticClockSync, 250);
            scheduleGoalSync(750);
            requestAlarmSync(false);
            scheduleAutomaticWeather(2000);
        }
        pairWatch.setEnabled(gatt != null && gatt.getService(WATCH_SERVICE) != null);
        refresh.setEnabled(gatt != null && gatt.getService(BATTERY) != null);
    }

    private void onActive(BluetoothGatt connection, Runnable action) {
        main.post(() -> { if (connection == gatt) action.run(); });
    }

    private void displayBattery(BluetoothGatt connection, BluetoothGattCharacteristic characteristic,
                                byte[] reading, int result) {
        if (!LEVEL.equals(characteristic.getUuid())) return;
        onActive(connection, () -> {
            int percent = reading != null && reading.length == 1 ? reading[0] & 255 : -1;
            batteryDiagnostic = result == BluetoothGatt.GATT_SUCCESS && percent >= 0 && percent <= 100
                    ? percent + "%" : "unavailable";
            displayServices(connection);
            refresh.setEnabled(true);
        });
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        watchCamera.updateOrientation();
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        boolean firstSetup = !getPreferences(MODE_PRIVATE).getBoolean("offeredWatchPermissions", false);
        if (firstSetup) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("offeredWatchPermissions", true).apply();
            new android.app.AlertDialog.Builder(this).setTitle(tr("Set up your watch"))
                    .setMessage(tr("Android will ask for access for Bluetooth, weather, the watch camera, and incoming call controls."))
                    .setNegativeButton(tr("Later"), (dialog, which) -> connectWatch())
                    .setPositiveButton(tr("Continue"), (dialog, which) -> requestWatchPermissions()).show();
        }
        stopPhoneFinder();
        if (openCameraOnResume && pairedThisConnection && cameraPermissionGranted()) {
            openCameraOnResume = false;
            watchCamera.open();
        }
        if (!firstSetup && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED)
            startAutomaticWeather();
        showSteps();
        showCalories();
        showDistance();
        showActiveTime();
        countStoredActivityPages();
        if (!firstSetup || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
            connectWatch();
        main.removeCallbacks(refreshWatchHistory);
        main.postDelayed(refreshWatchHistory, 2500);
    }

    @Override protected void onPause() {
        if (watchScanDialog != null) watchScanDialog.dismiss();
        stopWatchScan();
        watchCamera.close();
        cancelWeatherLocation();
        visible = false;
        main.removeCallbacks(refreshWatchHistory);
        super.onPause();
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override public void onServicesDiscovered(BluetoothGatt connection, int result) {
            onActive(connection, () -> {
                        status.setText(tr("Watch connected"));
                displayServices(connection);
                if (!readBattery(connection)) enableHeartRateOnce(connection);
            });
        }

        @Override public void onCharacteristicRead(BluetoothGatt connection,
                BluetoothGattCharacteristic characteristic, byte[] value, int result) {
            displayBattery(connection, characteristic, value, result);
            if (LEVEL.equals(characteristic.getUuid()))
                onActive(connection, () -> enableHeartRateOnce(connection));
        }

        @Override public void onCharacteristicRead(BluetoothGatt connection,
                BluetoothGattCharacteristic characteristic, int result) {
            if (Build.VERSION.SDK_INT < 33)
                onCharacteristicRead(connection, characteristic, characteristic.getValue(), result);
        }

        @Override public void onCharacteristicChanged(BluetoothGatt connection,
                BluetoothGattCharacteristic characteristic, byte[] value) {
            if (WATCH_NOTIFY.equals(characteristic.getUuid())) {
                onActive(connection, () -> receiveWatchBattery(connection, value));
            }
        }

        @Override public void onCharacteristicChanged(BluetoothGatt connection,
                BluetoothGattCharacteristic characteristic) {
            if (Build.VERSION.SDK_INT < 33)
                onCharacteristicChanged(connection, characteristic, characteristic.getValue());
        }

        @Override public void onDescriptorWrite(BluetoothGatt connection, BluetoothGattDescriptor descriptor, int result) {
            onActive(connection, () -> {
                if (WATCH_NOTIFY.equals(descriptor.getCharacteristic().getUuid())) {
                    if (!batteryRequestPending) return;
                    if (result == BluetoothGatt.GATT_SUCCESS) beginBatterySession(connection);
                    else finishWatchBattery("Watch battery unavailable");
                } else {
                    refresh.setEnabled(connection.getService(BATTERY) != null);
                    requestWatchBattery(connection);
                }
            });
        }

        @Override public void onCharacteristicWrite(BluetoothGatt connection,
                BluetoothGattCharacteristic characteristic, int result) {
            if (!WATCH_WRITE.equals(characteristic.getUuid())) return;
            onActive(connection, () -> {
                if (!batteryRequestPending && !clockPending && !stepsPending && sendingGoals == null
                        && !weatherSending && !cameraSending) return;
                int type = (characteristic.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                        ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
                if (result == BluetoothGatt.GATT_SUCCESS) {
                    writeNextWatchFragment(connection, characteristic, type);
                } else {
                    failWatchWrite();
                }
            });
        }
    };

    private boolean heartSubscribed;

    private void enableHeartRateOnce(BluetoothGatt connection) {
        if (!heartSubscribed) {
            heartSubscribed = true;
            if (!enableHeartRate(connection)) requestWatchBattery(connection);
        }
    }

    @Override protected void onDestroy() {
        cancelWeatherLocation();
        weatherWorker.shutdownNow();
        detachWatchService();
        disconnect("Disconnected");
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
