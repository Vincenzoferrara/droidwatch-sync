package com.m99.customwatchapp.sensors;

import java.util.List;

/**
 * Modular sensor collector. Implementations may wrap SensorManager, vendor intents,
 * derived/calculated signals, etc. Collectors must be safe when unsupported.
 */
public interface SensorCollector {
    String getSourceName();

    /** Capabilities exposed by this collector. */
    List<SensorCapability> getCapabilities();

    /** Start collecting/emitting samples. No-op if unsupported. */
    void start();

    /** Stop collecting. */
    void stop();

    /** True if at least one capability is supported on this device. */
    boolean hasAnySupportedCapability();

    /**
     * Best-effort user-triggered refresh. Implementations should re-read/re-emit
     * current state when possible, or log clearly when event-driven/unavailable.
     * Must be safe to call from any thread.
     */
    void requestRefresh();
}
