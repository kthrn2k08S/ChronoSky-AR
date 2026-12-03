package com.kthrn2k08s.chronosky.location;

import java.util.Locale;

/**
 * Live GNSS constellation telemetry including Indian NavIC (IRNSS), GPS, GLONASS,
 * Galileo, and BeiDou.
 */
public final class GnssTelemetry {

    private final int totalVisibleSatellites;
    private final int totalUsedInFix;
    private final int navicSignalCount;
    private final int navicLockedCount;
    private final int gpsCount;
    private final int glonassCount;
    private final int galileoCount;
    private final int beidouCount;

    public GnssTelemetry(
            int totalVisibleSatellites,
            int totalUsedInFix,
            int navicSignalCount,
            int navicLockedCount,
            int gpsCount,
            int glonassCount,
            int galileoCount,
            int beidouCount
    ) {
        this.totalVisibleSatellites = totalVisibleSatellites;
        this.totalUsedInFix = totalUsedInFix;
        this.navicSignalCount = navicSignalCount;
        this.navicLockedCount = navicLockedCount;
        this.gpsCount = gpsCount;
        this.glonassCount = glonassCount;
        this.galileoCount = galileoCount;
        this.beidouCount = beidouCount;
    }

    public int getTotalVisibleSatellites() {
        return totalVisibleSatellites;
    }

    public int getTotalUsedInFix() {
        return totalUsedInFix;
    }

    public int getNavicSignalCount() {
        return navicSignalCount;
    }

    public int getNavicLockedCount() {
        return navicLockedCount;
    }

    public int getGpsCount() {
        return gpsCount;
    }

    public int getGlonassCount() {
        return glonassCount;
    }

    public int getGalileoCount() {
        return galileoCount;
    }

    public int getBeidouCount() {
        return beidouCount;
    }

    public boolean isNavicDetected() {
        return navicLockedCount > 0 || navicSignalCount > 0;
    }

    public String formatStatusModeLabel() {
        if (isNavicDetected()) {
            return "NavIC Active";
        }
        if (gpsCount > 0 || totalUsedInFix > 0 || totalVisibleSatellites > 0) {
            return "GPS Fallback";
        }
        return "Acquiring Signal";
    }

    public int getNavicDisplayCount() {
        return Math.max(navicLockedCount, navicSignalCount);
    }

    /**
     * Concise label for the Tier 1 floating GNSS pill (paired with the 8dp glowing dot):
     * - NavIC detected: "NavIC X • GPS Y"
     * - NavIC absent:   "No NavIC • GPS Y" (or GLO/GAL/BDS if GPS is 0)
     * - Before fix:     "Searching…"
     */
    public String formatConciseBadge() {
        int irnss = getNavicDisplayCount();
        if (irnss > 0) {
            if (gpsCount > 0) {
                return String.format(Locale.US, "NavIC %d • GPS %d", irnss, gpsCount);
            }
            return String.format(Locale.US, "NavIC %d", irnss);
        }

        if (gpsCount > 0) {
            return String.format(Locale.US, "No NavIC • GPS %d", gpsCount);
        }
        if (glonassCount > 0) {
            return String.format(Locale.US, "No NavIC • GLO %d", glonassCount);
        }
        if (galileoCount > 0) {
            return String.format(Locale.US, "No NavIC • GAL %d", galileoCount);
        }
        if (beidouCount > 0) {
            return String.format(Locale.US, "No NavIC • BDS %d", beidouCount);
        }
        return "Searching…";
    }

    /**
     * Detailed multi-line constellation breakdown for the tap-to-view GNSS details dialog.
     */
    public String formatDetailedBreakdown() {
        return String.format(
                Locale.US,
                "Used in Fix : %d / %d visible\n"
                        + "NavIC (IRNSS): %d signal (%d locked)\n"
                        + "GPS          : %d\n"
                        + "GLONASS      : %d\n"
                        + "Galileo      : %d\n"
                        + "BeiDou       : %d",
                totalUsedInFix,
                totalVisibleSatellites,
                navicSignalCount,
                navicLockedCount,
                gpsCount,
                glonassCount,
                galileoCount,
                beidouCount
        );
    }
}
