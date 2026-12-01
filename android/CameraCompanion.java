package org.gowatch.recovery;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.companion.AssociationInfo;
import android.companion.AssociationRequest;
import android.companion.BluetoothDeviceFilter;
import android.companion.BluetoothLeDeviceFilter;
import android.companion.CompanionDeviceManager;
import android.content.Context;
import android.content.IntentSender;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.util.regex.Pattern;

final class CameraCompanion {
    private static final Pattern WATCH_NAME = Pattern.compile("(?i)^(?:alcatel )?go watch$");

    private CameraCompanion() {}

    static boolean supported(Context context) {
        return context.getPackageManager().hasSystemFeature("android.software.companion_device_setup");
    }

    static boolean approved(Context context) {
        if (!supported(context)) return false;
        CompanionDeviceManager manager = context.getSystemService(CompanionDeviceManager.class);
        if (manager == null) return false;
        if (Build.VERSION.SDK_INT >= 33) {
            for (AssociationInfo association : manager.getMyAssociations()) {
                if (association.getDeviceMacAddress() != null
                        && isConnectedWatch(context, association.getDeviceMacAddress().toString())) return true;
            }
        } else {
            for (String address : manager.getAssociations()) {
                if (isConnectedWatch(context, address)) return true;
            }
        }
        return false;
    }

    private static boolean isConnectedWatch(Context context, String address) {
        BluetoothManager bluetooth = context.getSystemService(BluetoothManager.class);
        if (bluetooth == null) return false;
        for (BluetoothDevice device : bluetooth.getConnectedDevices(BluetoothProfile.GATT)) {
            if (address.equalsIgnoreCase(device.getAddress())) return true;
        }
        return false;
    }

    static void request(Activity activity, int requestCode, Runnable onFailure) {
        CompanionDeviceManager manager = activity.getSystemService(CompanionDeviceManager.class);
        AssociationRequest.Builder builder = new AssociationRequest.Builder().setSingleDevice(true);
        BluetoothManager bluetooth = activity.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bluetooth == null ? null : bluetooth.getAdapter();
        if (adapter != null) {
            for (BluetoothDevice device : adapter.getBondedDevices()) {
                String name = device.getName();
                if (name != null && WATCH_NAME.matcher(name).matches()) {
                    builder.addDeviceFilter(new BluetoothDeviceFilter.Builder()
                            .setAddress(device.getAddress()).setNamePattern(WATCH_NAME).build());
                }
            }
        }
        builder.addDeviceFilter(new BluetoothLeDeviceFilter.Builder().setNamePattern(WATCH_NAME).build());
        AssociationRequest request = builder.build();
        manager.associate(request, new CompanionDeviceManager.Callback() {
            @Override public void onDeviceFound(IntentSender prompt) {
                try {
                    activity.startIntentSenderForResult(prompt, requestCode, null, 0, 0, 0);
                } catch (IntentSender.SendIntentException failure) {
                    onFailure("Could not open Android companion setup.");
                }
            }

            @Override public void onFailure(CharSequence error) {
                Toast.makeText(activity, error == null ? "GO WATCH was not found." : error,
                        Toast.LENGTH_LONG).show();
                onFailure.run();
            }
        }, new Handler(Looper.getMainLooper()));
    }
}
