package org.gowatch.recovery;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.*;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

public final class WatchConnectionService extends Service {
    static final String ADDRESS = "watchAddress";
    static final int FIND_MODULE = 82, FIND_START = 1, FIND_RESULT = 2, FIND_CANCEL = 3;
    private android.os.Vibrator finderVibrator;
    private static final String CHANNEL = "watch_connection";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable retry = () -> connect();
    private final Runnable timeout = () -> lost();
    private final ConnectionBinder binder = new ConnectionBinder();
    private BluetoothGatt link;
    private String address;
    private boolean ready;
    private int attempts;
    private Observer observer;
    private BluetoothGattCallback ui;
    private java.util.function.BiConsumer<Integer, byte[]> notificationObserver;
    interface CallObserver { void send(int command, byte[] payload); }
    private CallObserver callObserver;
    static final int CALL_MODULE = 80, CALL_ANSWER = 1, CALL_REJECT = 2;
    private static final int RINGING = 103, ANSWERED = 100, ENDED = 101;
    private boolean incomingCall;
    private boolean ringingFromNotification;
    private String callerName;
    private String callerNotificationKey;
    private long callerReportedAt;
    private boolean callerSent;
    private boolean sentCallerName;
    private int detachedCallSequence = 32768;
    private byte[] detachedCallFrame;
    private int detachedCallOffset;
    private final java.util.ArrayDeque<byte[]> detachedCalls = new java.util.ArrayDeque<>();
    private final Runnable detachedCallTimeout = () -> finishDetachedCall(false);
    private final Runnable publishCaller = () -> sendCaller();
    private final android.content.BroadcastReceiver callReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context context, Intent intent) {
            String state = intent.getStringExtra(android.telephony.TelephonyManager.EXTRA_STATE);
            if (android.telephony.TelephonyManager.EXTRA_STATE_RINGING.equals(state)) {
                ringingFromNotification = false;
                if (incomingCall) return;
                incomingCall = true;
                callerSent = false;
                if (android.os.SystemClock.elapsedRealtime() - callerReportedAt > 3000) {
                    callerName = null;
                    callerNotificationKey = null;
                }
                String number = intent.getStringExtra(android.telephony.TelephonyManager.EXTRA_INCOMING_NUMBER);
                String contact = contactName(WatchConnectionService.this, number);
                if (contact != null) callerName = contact;
                if (callerName != null) sendCaller();
                else main.postDelayed(publishCaller, 2500);
            } else if (android.telephony.TelephonyManager.EXTRA_STATE_IDLE.equals(state)
                    || android.telephony.TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) {
                finishIncomingCall(android.telephony.TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)
                        ? ANSWERED : ENDED);
            }
        }
    };
    private static WatchConnectionService running;

    @Override public void onCreate() {
        super.onCreate();
        running = this;
        android.content.IntentFilter filter = new android.content.IntentFilter(android.telephony.TelephonyManager.ACTION_PHONE_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(callReceiver, filter, RECEIVER_EXPORTED);
        else registerReceiver(callReceiver, filter);
    }

    static String contactName(android.content.Context context, String number) {
        if (number == null || number.trim().isEmpty()
                || context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            return null;
        android.net.Uri lookup = android.net.Uri.withAppendedPath(
                android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(number));
        String column = android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME;
        try (android.database.Cursor match = context.getContentResolver().query(
                lookup, new String[]{column}, null, null, null)) {
            return match != null && match.moveToFirst() ? match.getString(0) : null;
        } catch (SecurityException unavailable) {
            return null;
        }
    }

    static void reportCaller(String key, String name, boolean ringing) {
        WatchConnectionService service = running;
        if (service != null) service.main.post(() -> {
            if (!ringing && !service.incomingCall) return;
            if (!name.trim().isEmpty()) service.callerName = name.trim();
            service.callerNotificationKey = key;
            service.callerReportedAt = android.os.SystemClock.elapsedRealtime();
            if (!service.incomingCall) {
                service.incomingCall = true;
                service.ringingFromNotification = true;
                service.callerSent = false;
            }
            if (service.callerName != null && (!service.callerSent || !service.sentCallerName)) {
                service.callerSent = false;
                service.main.removeCallbacks(service.publishCaller);
                service.sendCaller();
            } else if (!service.callerSent && !service.main.hasCallbacks(service.publishCaller)) {
                service.main.postDelayed(service.publishCaller, 2500);
            }
        });
    }

    static void removeCaller(String key) {
        WatchConnectionService service = running;
        if (service != null) service.main.post(() -> {
            if (key.equals(service.callerNotificationKey)) {
                if (service.ringingFromNotification) service.finishIncomingCall(ENDED);
                service.callerName = null;
                service.callerNotificationKey = null;
            }
        });
    }

    private void sendCaller() {
        if (!incomingCall || callerSent || !cameraLinkApproved) return;
        String name = callerName == null ? "Incoming call" : callerName;
        android.util.Log.d("GoWatchCalls", "Sending incoming call, caller label present: " + (callerName != null));
        int length = Math.min(48, name.codePointCount(0, name.length()));
        name = name.substring(0, name.offsetByCodePoints(0, length));
        callerSent = sendCallFrame(RINGING, name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        sentCallerName = callerSent && callerName != null;
    }

    private void finishIncomingCall(int command) {
        if (!incomingCall) return;
        incomingCall = false;
        ringingFromNotification = false;
        callerName = null;
        callerNotificationKey = null;
        main.removeCallbacks(publishCaller);
        if (callerSent) sendCallFrame(command, new byte[0]);
        callerSent = false;
    }

    private boolean sendCallFrame(int command, byte[] payload) {
        if (!cameraLinkApproved || link == null) return false;
        if (callObserver != null) {
            callObserver.send(command, payload);
            return true;
        }
        enqueueBackgroundFrame(CALL_MODULE, command, payload);
        return true;
    }

    private void enqueueBackgroundFrame(int module, int command, byte[] payload) {
        detachedCallSequence = detachedCallSequence == 65535 ? 32768 : detachedCallSequence + 1;
        detachedCalls.add(MainActivity.watchRequestFrame(module, command, detachedCallSequence, payload));
        if (detachedCallFrame == null) startDetachedCall();
    }

    private void startDetachedCall() {
        detachedCallFrame = detachedCalls.poll();
        if (detachedCallFrame == null) return;
        detachedCallOffset = 0;
        main.postDelayed(detachedCallTimeout, 4500);
        writeDetachedCallFragment();
    }

    private void writeDetachedCallFragment() {
        if (detachedCallFrame == null || detachedCallOffset >= detachedCallFrame.length || link == null) return;
        BluetoothGattService service = link.getService(MainActivity.WATCH_SERVICE);
        BluetoothGattCharacteristic write = service == null ? null : service.getCharacteristic(MainActivity.WATCH_WRITE);
        int end = Math.min(detachedCallFrame.length, detachedCallOffset + 20);
        byte[] part = java.util.Arrays.copyOfRange(detachedCallFrame, detachedCallOffset, end);
        detachedCallOffset = end;
        if (write == null || !MainActivity.writeBatteryPacket(link, write, part,
                (write.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                        ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                        : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)) finishDetachedCall(false);
    }

    private void finishDetachedCall(boolean accepted) {
        if (detachedCallFrame == null) return;
        android.util.Log.i("GoWatchCalls", "Background command " + (detachedCallFrame[20] & 255) + "/" + (detachedCallFrame[21] & 255)
                + (accepted ? " accepted" : " failed"));
        main.removeCallbacks(detachedCallTimeout);
        detachedCallFrame = null;
        startDetachedCall();
    }

    private void handleCallCommand(int command) {
        if (!incomingCall || !callerSent || checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS)
                != PackageManager.PERMISSION_GRANTED) return;
        android.telecom.TelecomManager phone = getSystemService(android.telecom.TelecomManager.class);
        if (phone == null) return;
        try {
            if (command == CALL_ANSWER) phone.acceptRingingCall();
            else if (command == CALL_REJECT) phone.endCall();
        } catch (SecurityException denied) {
            android.util.Log.w("GoWatchCalls", "Android declined watch call control");
        }
    }

    static void forwardNotification(int command, byte[] payload) {
        WatchConnectionService service = running;
        if (service != null) service.main.post(() -> {
            if (!service.cameraLinkApproved) return;
            if (service.notificationObserver != null) service.notificationObserver.accept(command, payload);
            else service.enqueueBackgroundFrame(WatchNotifications.MODULE, command, payload);
        });
    }
    private static final int PAIRING_MODULE = 86, RESUME = 2;
    private static final java.util.UUID CLIENT_CONFIG =
            java.util.UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private boolean cameraLinkApproved;
    private boolean backgroundResume;
    private final Runnable resumeTimeout = () -> lost();

    private void subscribeInBackground(BluetoothGatt connection) {
        BluetoothGattService service = connection.getService(MainActivity.WATCH_SERVICE);
        BluetoothGattCharacteristic receive = service == null ? null : service.getCharacteristic(MainActivity.WATCH_NOTIFY);
        BluetoothGattDescriptor descriptor = receive == null ? null : receive.getDescriptor(CLIENT_CONFIG);
        if (descriptor == null || !connection.setCharacteristicNotification(receive, true)) {
            lost();
            return;
        }
        backgroundResume = true;
        boolean started;
        if (Build.VERSION.SDK_INT >= 33) {
            started = connection.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    == android.bluetooth.BluetoothStatusCodes.SUCCESS;
        } else {
            descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            started = connection.writeDescriptor(descriptor);
        }
        if (started) main.postDelayed(resumeTimeout, 10000);
        else lost();
    }

    private void resumeInBackground(BluetoothGatt connection) {
        String identity = getSharedPreferences("MainActivity", MODE_PRIVATE).getString("localWatchIdentity", "");
        byte[] id = identity.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        if (id.length == 0 || id.length > 32) {
            completeBackgroundResume(false);
            return;
        }
        enqueueBackgroundFrame(64, 2, new byte[]{2, 0, 0, 0});
        main.postDelayed(() -> {
            if (link != connection || !backgroundResume) return;
            byte[] payload = java.util.Arrays.copyOf(id, 33);
            payload[32] = 1;
            enqueueBackgroundFrame(PAIRING_MODULE, RESUME, payload);
        }, 1800);
    }

    private void completeBackgroundResume(boolean approved) {
        backgroundResume = false;
        main.removeCallbacks(resumeTimeout);
        cameraLinkApproved = approved;
        if (approved) {
            WatchNotifications.refreshWatch();
            sendCaller();
        }
        publish();
    }
    private long pendingCameraUntil;
    private byte[] detachedFrame = new byte[0];

    interface Observer {
        void changed(BluetoothGatt link, boolean ready);
    }

    final class ConnectionBinder extends Binder {
        void controlCall(int command) { handleCallCommand(command); }
        void findPhone(int command) {
            handleFindPhone(command);
        }

        boolean stopFindingPhone() {
            return stopFinder();
        }

        void approveCameraLink(BluetoothGatt connection) {
            if (link == connection) {
                cameraLinkApproved = true;
                sendCaller();
            }
        }

        boolean takeCameraRequest() {
            boolean pending = pendingCameraUntil > android.os.SystemClock.elapsedRealtime();
            pendingCameraUntil = 0;
            return pending;
        }

        void observe(Observer listener, BluetoothGattCallback callback, java.util.function.BiConsumer<Integer, byte[]> notifications,
                     CallObserver calls) {
            observer = listener;
            ui = callback;
            notificationObserver = notifications;
            callObserver = calls;
            publish();
        }

        void detach(BluetoothGattCallback callback) {
            if (ui != callback) return;
            observer = null;
            ui = null;
            notificationObserver = null;
            callObserver = null;
        }
    }

    private void handleFindPhone(int command) {
        if (command == FIND_CANCEL) {
            stopFinder();
        } else if (command == FIND_START && finderVibrator == null) {
            android.os.Vibrator vibrator = getSystemService(android.os.VibratorManager.class).getDefaultVibrator();
            if (!vibrator.hasVibrator()) return;
            android.os.VibrationEffect effect = android.os.VibrationEffect.createWaveform(new long[]{0, 850, 150}, 0);
            if (Build.VERSION.SDK_INT >= 33) {
                vibrator.vibrate(effect, android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_ALARM));
            } else {
                vibrator.vibrate(effect, new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ALARM).build());
            }
            finderVibrator = vibrator;
            android.util.Log.i("GoWatchFinder", "Vibration started");
        }
    }

    private boolean stopFinder() {
        if (finderVibrator == null) return false;
        finderVibrator.cancel();
        finderVibrator = null;
        android.util.Log.i("GoWatchFinder", "Vibration stopped");
        return true;
    }

    @Override public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && intent.hasExtra(ADDRESS)) {
            String selected = intent.getStringExtra(ADDRESS);
            if (!java.util.Objects.equals(address, selected)) {
                main.removeCallbacks(retry);
                main.removeCallbacks(timeout);
                closeLink();
                attempts = 0;
            }
            address = selected;
            getSharedPreferences(CHANNEL, MODE_PRIVATE).edit().putString(ADDRESS, address).apply();
        } else if (address == null) {
            address = getSharedPreferences(CHANNEL, MODE_PRIVATE).getString(ADDRESS, null);
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Watch connection",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        if (address == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (link == null && !main.hasCallbacks(retry)) connect();
        return START_STICKY;
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("GO Watch Companion")
                .setContentText(ready ? "Watch connected" : "Waiting for your watch")
                .setContentIntent(open).setOngoing(true).build();
    }

    private void connect() {
        if (link != null || address == null) return;
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            stopSelf();
            return;
        }
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            lost();
            return;
        }
        try {
            BluetoothDevice device = adapter.getRemoteDevice(address);
            link = device.connectGatt(this, false, callback, BluetoothDevice.TRANSPORT_LE);
        } catch (IllegalArgumentException | SecurityException unavailable) {
            stopSelf();
            return;
        }
        if (link == null) lost();
        else {
            publish();
            main.postDelayed(timeout, 20000);
        }
    }

    private void publish() {
        if (observer != null && !backgroundResume) observer.changed(link, ready);
    }

    private void lost() {
        main.removeCallbacks(timeout);
        closeLink();
        getSystemService(NotificationManager.class).notify(1, notification());
        publish();
        main.removeCallbacks(retry);
        main.postDelayed(retry, 2000L << Math.min(5, attempts));
        if (attempts < 5) attempts++;
    }

    private void closeLink() {
        main.removeCallbacks(resumeTimeout);
        backgroundResume = false;
        BluetoothGatt old = link;
        link = null;
        ready = false;
        cameraLinkApproved = false;
        pendingCameraUntil = 0;
        detachedFrame = new byte[0];
        detachedCallFrame = null;
        detachedCalls.clear();
        main.removeCallbacks(detachedCallTimeout);
        callerSent = false;
        if (old != null) {
            try {
                old.close();
            } catch (SecurityException revoked) {
                // Android has already revoked access to the link.
            }
        }
    }

    private void receiveDetachedCommand(BluetoothGattCharacteristic characteristic, byte[] value) {
        if ((!cameraLinkApproved && !backgroundResume) || !MainActivity.WATCH_NOTIFY.equals(characteristic.getUuid())
                || value == null || value.length == 0) return;
        if (detachedFrame.length == 0 && (value[0] & 255) != 0xba) return;
        int offset = detachedFrame.length;
        detachedFrame = java.util.Arrays.copyOf(detachedFrame, offset + value.length);
        System.arraycopy(value, 0, detachedFrame, offset, value.length);
        if (detachedFrame.length < 18) return;
        int size = MainActivity.unsignedShort(detachedFrame, 2) + 10;
        if (size >= 18 && size <= 512 && detachedFrame.length < size) return;
        byte[] packet = detachedFrame;
        detachedFrame = new byte[0];
        if (size == 18 && packet.length == 18 && packet[12] == 1 && detachedCallFrame != null
                && MainActivity.unsignedShort(packet, 16) == MainActivity.unsignedShort(detachedCallFrame, 16)) {
            finishDetachedCall(packet[13] == 0);
            return;
        }
        if (size < 24 || size > 512 || packet.length != size
                || MainActivity.unsignedShort(packet, 0) != 0xabba
                || MainActivity.unsignedShort(packet, 14) != MainActivity.crc16(packet, 18, size)) return;
        int module = packet[20] & 255;
        int command = packet[21] & 255;
        if (backgroundResume) {
            MainActivity.acknowledgeWatchFrame(link, packet);
            if (module == PAIRING_MODULE && command == RESUME && size == 25
                    && MainActivity.unsignedShort(packet, 22) == 1) {
                main.postDelayed(() -> {
                    if (backgroundResume) completeBackgroundResume(packet[24] == 0);
                }, 180);
            }
            return;
        }
        if (module == CALL_MODULE && (command == CALL_ANSWER || command == CALL_REJECT)) {
            MainActivity.acknowledgeWatchFrame(link, packet);
            handleCallCommand(command);
            return;
        }
        if (module == FIND_MODULE && (command == FIND_START || command == FIND_CANCEL)) {
            MainActivity.acknowledgeWatchFrame(link, packet);
            handleFindPhone(command);
            return;
        }
        if (module == WatchMedia.MODULE) {
            int payloadSize = MainActivity.unsignedShort(packet, 22);
            if (payloadSize > packet.length - 24) return;
            MainActivity.acknowledgeWatchFrame(link, packet);
            if (WatchMedia.accepts(command, payloadSize))
                WatchMedia.handle(this, command, payloadSize > 0 ? packet[24] & 255 : -1);
            return;
        }
        if (module != WatchCamera.MODULE || command != WatchCamera.OPEN
                || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                || getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()
                || !CameraCompanion.approved(this)) return;
        MainActivity.acknowledgeWatchFrame(link, packet);
        pendingCameraUntil = android.os.SystemClock.elapsedRealtime() + 15000;
        startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    @Override public void onDestroy() {
        unregisterReceiver(callReceiver);
        if (running == this) running = null;
        stopFinder();
        main.removeCallbacksAndMessages(null);
        closeLink();
        publish();
        observer = null;
        ui = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt connection, int result, int state) {
            main.post(() -> {
                if (link != connection) return;
                if (result != BluetoothGatt.GATT_SUCCESS || state == BluetoothProfile.STATE_DISCONNECTED) {
                    lost();
                } else if (state == BluetoothProfile.STATE_CONNECTED && !connection.discoverServices()) {
                    lost();
                }
            });
        }

        @Override public void onServicesDiscovered(BluetoothGatt connection, int result) {
            main.post(() -> {
                if (link != connection) return;
                if (result != BluetoothGatt.GATT_SUCCESS) {
                    lost();
                    return;
                }
                main.removeCallbacks(timeout);
                attempts = 0;
                ready = true;
                getSystemService(NotificationManager.class).notify(1, notification());
                if (ui == null) subscribeInBackground(connection);
                else publish();
            });
        }

        @Override public void onCharacteristicRead(BluetoothGatt connection,
                BluetoothGattCharacteristic characteristic, byte[] value, int result) {
            main.post(() -> { if (link == connection && ui != null)
                ui.onCharacteristicRead(connection, characteristic, value, result); });
        }

        @Override public void onCharacteristicRead(BluetoothGatt connection,
                BluetoothGattCharacteristic characteristic, int result) {
            if (Build.VERSION.SDK_INT < 33) {
                byte[] value = characteristic.getValue();
                onCharacteristicRead(connection, characteristic, value == null ? null : value.clone(), result);
            }
        }

        @Override public void onCharacteristicChanged(BluetoothGatt connection,
                BluetoothGattCharacteristic characteristic, byte[] value) {
            main.post(() -> {
                if (link != connection) return;
                if (ui != null && !backgroundResume && detachedCallFrame == null) ui.onCharacteristicChanged(connection, characteristic, value);
                else receiveDetachedCommand(characteristic, value);
            });
        }

        @Override public void onCharacteristicChanged(BluetoothGatt connection,
                BluetoothGattCharacteristic characteristic) {
            if (Build.VERSION.SDK_INT < 33) {
                byte[] value = characteristic.getValue();
                onCharacteristicChanged(connection, characteristic, value == null ? null : value.clone());
            }
        }

        @Override public void onDescriptorWrite(BluetoothGatt connection,
                BluetoothGattDescriptor descriptor, int result) {
            main.post(() -> {
                if (link != connection) return;
                if (backgroundResume) {
                    if (result == BluetoothGatt.GATT_SUCCESS) resumeInBackground(connection);
                    else lost();
                } else if (ui != null) ui.onDescriptorWrite(connection, descriptor, result);
            });
        }

        @Override public void onCharacteristicWrite(BluetoothGatt connection,
                BluetoothGattCharacteristic characteristic, int result) {
            main.post(() -> {
                if (link != connection) return;
                if (detachedCallFrame != null && MainActivity.WATCH_WRITE.equals(characteristic.getUuid())) {
                    if (result == BluetoothGatt.GATT_SUCCESS) writeDetachedCallFragment();
                    else finishDetachedCall(false);
                } else if (ui != null) {
                    ui.onCharacteristicWrite(connection, characteristic, result);
                }
            });
        }
    };
}
