package com.kthrn2k08s.chronosky.location;

/**
 * Immutable snapshot of a live hardware GNSS fix.
 */
public final class GnssFix {

    private final double latitudeDeg;
    private final double longitudeDeg;
    private final double altitudeMeters;
    private final float accuracyMeters;
    private final String provider;
    private final long timestampMillis;

    public GnssFix(
            double latitudeDeg,
            double longitudeDeg,
            double altitudeMeters,
            float accuracyMeters,
            String provider,
            long timestampMillis
    ) {
        this.latitudeDeg = latitudeDeg;
        this.longitudeDeg = longitudeDeg;
        this.altitudeMeters = altitudeMeters;
        this.accuracyMeters = accuracyMeters;
        this.provider = provider;
        this.timestampMillis = timestampMillis;
    }

    public double getLatitudeDeg() {
        return latitudeDeg;
    }

    public double getLongitudeDeg() {
        return longitudeDeg;
    }

    public double getAltitudeMeters() {
        return altitudeMeters;
    }

    public float getAccuracyMeters() {
        return accuracyMeters;
    }

    public String getProvider() {
        return provider;
    }

    public long getTimestampMillis() {
        return timestampMillis;
    }
}
