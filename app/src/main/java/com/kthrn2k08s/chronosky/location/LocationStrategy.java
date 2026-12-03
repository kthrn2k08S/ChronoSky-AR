package com.kthrn2k08s.chronosky.location;

/**
 * Strategy interface for acquiring live hardware location and GNSS constellation telemetry.
 */
public interface LocationStrategy {

    interface Listener {
        void onLocationUpdated(GnssFix fix);

        void onGnssTelemetryUpdated(GnssTelemetry telemetry);

        void onProviderChanged(String activeProviderLabel, boolean isFallback);

        default void onLocationServicesDisabled() {
        }

        default void onLocationServicesResumed() {
        }
    }

    void start(Listener listener);

    void stop();

    String getStrategyName();
}
