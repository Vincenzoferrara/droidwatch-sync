package com.m99.customwatchapp.device;

import android.os.Build;

import java.util.Locale;

/**
 * Device-specific support for M99/H20 (full-Android smartwatch, not Wear OS).
 *
 * <p>This device does not expose some metrics as standard Android sensors.
 * Steps/activity/blood-related values are provided by vendor services/apps
 * (e.g. hsystemassist binder, vendor step providers) and therefore need
 * device-specific integration instead of generic SensorManager-only code.
 */
public final class M99WatchSupport {
    public static final String MODEL_M99 = "m99";
    public static final String MODEL_H20 = "h20";

    // Vendor step source (hsystemassist binder). M99-specific/non-native sensor path.
    public static final String HSYSTEMASSIST_SERVICE = "hsystemassist";
    public static final int HSYSTEM_HEART_TYPE = 5;
    public static final int HSYSTEM_BLOOD_TYPE = 6;

    private M99WatchSupport() {}

    public static boolean isCurrentDevice() {
        String model = safe(Build.MODEL);
        String device = safe(Build.DEVICE);
        String product = safe(Build.PRODUCT);
        String hardware = safe(Build.HARDWARE);
        return containsAny(model, MODEL_M99, MODEL_H20)
                || containsAny(device, MODEL_M99, MODEL_H20)
                || containsAny(product, MODEL_M99, MODEL_H20)
                || containsAny(hardware, "m99", "h20");
    }

    public static boolean supportsVendorHsystemAssistSteps() {
        // Keep behavior safe on unknown devices: class can still probe at runtime.
        return true;
    }

    public static boolean supportsVendorRawSpo2SysfsProbe() {
        return isCurrentDevice() || true; // best-effort probe is read-only
    }

    private static String safe(String s) {
        return s == null ? "" : s.toLowerCase(Locale.US);
    }

    private static boolean containsAny(String haystack, String... needles) {
        if (haystack == null) return false;
        for (String n : needles) {
            if (n != null && haystack.contains(n.toLowerCase(Locale.US))) return true;
        }
        return false;
    }
}
