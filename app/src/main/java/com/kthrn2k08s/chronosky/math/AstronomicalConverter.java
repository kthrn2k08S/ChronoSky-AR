package com.kthrn2k08s.chronosky.math;

/**
 * Pure astronomical coordinate and perspective projection mathematics.
 * Converts Equatorial (RA/Dec) -> Horizontal (Azimuth/Elevation) -> Screen (x, y)
 * using the device's fused 3x3 rotation matrix and camera Field of View.
 */
public final class AstronomicalConverter {

    private static final double UNIX_EPOCH_JULIAN_DATE = 2440587.5;
    private static final double J2000_JULIAN_DATE = 2451545.0;
    private static final double MILLIS_PER_DAY = 86400000.0;
    private static final String[] CARDINAL_DIRECTIONS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    private AstronomicalConverter() {
    }

    /**
     * Maps azimuth in degrees [0, 360) to an 8-point cardinal compass label.
     */
    public static String azimuthToCardinal(double azimuthDeg) {
        double normalized = ((azimuthDeg % 360.0) + 360.0) % 360.0;
        int index = (int) Math.round(normalized / 45.0) % 8;
        return CARDINAL_DIRECTIONS[index];
    }

    /**
     * Computes Julian Date from UTC epoch milliseconds.
     */
    public static double toJulianDate(long utcMillis) {
        return UNIX_EPOCH_JULIAN_DATE + (utcMillis / MILLIS_PER_DAY);
    }

    /**
     * Computes Greenwich Mean Sidereal Time (GMST) in radians [0, 2*PI).
     */
    public static double computeGmstRad(long utcMillis) {
        double jd = toJulianDate(utcMillis);
        double d = jd - J2000_JULIAN_DATE;
        double gmstDeg = 280.46061837 + 360.98564736629 * d;
        double normalizedDeg = ((gmstDeg % 360.0) + 360.0) % 360.0;
        return Math.toRadians(normalizedDeg);
    }

    /**
     * Converts J2000 Equatorial coordinates (RA in hours, Dec in degrees) to
     * Horizontal coordinates [azimuthDeg, elevationDeg] for the observer.
     */
    public static double[] equatorialToHorizontal(
            double raHours,
            double decDeg,
            double observerLatDeg,
            double observerLonDeg,
            long utcMillis
    ) {
        double gmstRad = computeGmstRad(utcMillis);
        double lstRad = gmstRad + Math.toRadians(observerLonDeg);
        double raRad = Math.toRadians(raHours * 15.0);
        double decRad = Math.toRadians(decDeg);
        double latRad = Math.toRadians(observerLatDeg);

        double hourAngleRad = lstRad - raRad;

        double sinLat = Math.sin(latRad);
        double cosLat = Math.cos(latRad);
        double sinDec = Math.sin(decRad);
        double cosDec = Math.cos(decRad);
        double cosHa = Math.cos(hourAngleRad);
        double sinHa = Math.sin(hourAngleRad);

        double sinAlt = sinDec * sinLat + cosDec * cosLat * cosHa;
        sinAlt = Math.max(-1.0, Math.min(1.0, sinAlt));
        double altRad = Math.asin(sinAlt);

        double y = -sinHa * cosDec;
        double x = sinDec * cosLat - cosDec * sinLat * cosHa;
        double azRad = Math.atan2(y, x);

        double azDeg = (Math.toDegrees(azRad) + 360.0) % 360.0;
        double elDeg = Math.toDegrees(altRad);
        return new double[]{azDeg, elDeg};
    }

    /**
     * Converts ecliptic coordinates (longitude & latitude in degrees) to Horizontal [azDeg, elDeg]
     * for rendering the Ecliptic arc.
     */
    public static double[] eclipticToHorizontal(
            double eclipticLonDeg,
            double eclipticLatDeg,
            double observerLatDeg,
            double observerLonDeg,
            long utcMillis
    ) {
        double daysSinceJ2000 = toJulianDate(utcMillis) - J2000_JULIAN_DATE;
        double epsRad = Math.toRadians(23.4393 - 3.563e-7 * daysSinceJ2000);
        double lamRad = Math.toRadians(eclipticLonDeg);
        double betRad = Math.toRadians(eclipticLatDeg);

        double sinDec = Math.sin(betRad) * Math.cos(epsRad)
                + Math.cos(betRad) * Math.sin(epsRad) * Math.sin(lamRad);
        double decDeg = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, sinDec))));

        double y = Math.sin(lamRad) * Math.cos(epsRad) - Math.tan(betRad) * Math.sin(epsRad);
        double x = Math.cos(lamRad);
        double raHours = ((Math.toDegrees(Math.atan2(y, x)) + 360.0) % 360.0) / 15.0;

        return equatorialToHorizontal(raHours, decDeg, observerLatDeg, observerLonDeg, utcMillis);
    }

    /**
     * Computes exact offline Solar ephemeris [raHours, decDeg, eclipticLonDeg, distanceAu]
     * from UTC milliseconds using Julian Date orbital equations.
     */
    public static double[] computeSunEquatorial(long utcMillis) {
        double n = toJulianDate(utcMillis) - J2000_JULIAN_DATE;
        double meanLonDeg = ((280.460 + 0.9856474 * n) % 360.0 + 360.0) % 360.0;
        double meanAnomRad = Math.toRadians(((357.528 + 0.9856003 * n) % 360.0 + 360.0) % 360.0);

        double eclipticLonDeg = ((meanLonDeg
                + 1.915 * Math.sin(meanAnomRad)
                + 0.020 * Math.sin(2.0 * meanAnomRad)) % 360.0 + 360.0) % 360.0;
        double eclipticLonRad = Math.toRadians(eclipticLonDeg);

        double obliquityRad = Math.toRadians(23.439 - 0.0000004 * n);
        double sinLon = Math.sin(eclipticLonRad);

        double raRad = Math.atan2(Math.cos(obliquityRad) * sinLon, Math.cos(eclipticLonRad));
        double decRad = Math.asin(Math.max(-1.0, Math.min(1.0, Math.sin(obliquityRad) * sinLon)));

        double raHours = ((Math.toDegrees(raRad) % 360.0) + 360.0) % 360.0 / 15.0;
        double decDeg = Math.toDegrees(decRad);
        double distanceAu = 1.00014 - 0.01671 * Math.cos(meanAnomRad) - 0.00014 * Math.cos(2.0 * meanAnomRad);

        return new double[]{raHours, decDeg, eclipticLonDeg, distanceAu};
    }

    /**
     * Projects Horizontal (Azimuth/Elevation) coordinates onto the 2D screen canvas
     * using the Android World-to-Device 3x3 rotation matrix (where World X=East, Y=North, Z=Up)
     * and the rear camera's look vector (-Z in device coordinates).
     *
     * @param azimuthDeg      Target azimuth (degrees, 0=North, 90=East)
     * @param elevationDeg    Target elevation (degrees, 0=Horizon, 90=Zenith)
     * @param rotationMatrix9 Row-major 3x3 rotation matrix from SensorManager.getRotationMatrixFromVector
     * @param viewWidth       Viewport width in pixels
     * @param viewHeight      Viewport height in pixels
     * @param verticalFovDeg  Camera vertical field of view in degrees
     * @param outScreenXy     Output array of length >= 2 for [x, y] screen pixels
     * @return true if the point lies in front of the camera and within projection bounds
     */
    public static boolean projectHorizontalToScreen(
            double azimuthDeg,
            double elevationDeg,
            float[] rotationMatrix9,
            int viewWidth,
            int viewHeight,
            double verticalFovDeg,
            float[] outScreenXy
    ) {
        if (rotationMatrix9 == null || rotationMatrix9.length < 9 || viewWidth <= 0 || viewHeight <= 0) {
            return false;
        }

        double azRad = Math.toRadians(azimuthDeg);
        double elRad = Math.toRadians(elevationDeg);
        double cosEl = Math.cos(elRad);

        // World ENU unit vector (X=East, Y=North, Z=Up)
        double wx = cosEl * Math.sin(azRad);
        double wy = cosEl * Math.cos(azRad);
        double wz = Math.sin(elRad);

        // Device coordinates: R^T * w (since R maps device -> world)
        double dx = rotationMatrix9[0] * wx + rotationMatrix9[3] * wy + rotationMatrix9[6] * wz;
        double dy = rotationMatrix9[1] * wx + rotationMatrix9[4] * wy + rotationMatrix9[7] * wz;
        double dz = rotationMatrix9[2] * wx + rotationMatrix9[5] * wy + rotationMatrix9[8] * wz;

        // Rear camera looks along -Z in device coordinates.
        // Forward depth = -dz must be positive.
        double forward = -dz;
        if (forward <= 0.05) {
            return false;
        }

        double focalLengthPx = (viewHeight / 2.0) / Math.tan(Math.toRadians(verticalFovDeg / 2.0));
        double projX = (viewWidth / 2.0) + (dx / forward) * focalLengthPx;
        double projY = (viewHeight / 2.0) - (dy / forward) * focalLengthPx;

        outScreenXy[0] = (float) projX;
        outScreenXy[1] = (float) projY;

        // Allow slight off-screen margin so constellation lines clip smoothly at edges
        float margin = Math.max(viewWidth, viewHeight) * 0.5f;
        return projX >= -margin && projX <= viewWidth + margin
                && projY >= -margin && projY <= viewHeight + margin;
    }
}
