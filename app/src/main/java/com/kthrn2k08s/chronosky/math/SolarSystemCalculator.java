package com.kthrn2k08s.chronosky.math;

import androidx.annotation.NonNull;

/**
 * Offline-first topocentric Solar System & Lunar ephemeris engine for ChronoSky AR.
 * Computes real-time position, apparent visual magnitude, elongation, waxing/waning phase
 * classification, and local-sky bright-limb orientation relative to the observer's zenith
 * for the Sun, Moon, and all 7 planets (Mercury through Neptune).
 */
public final class SolarSystemCalculator {

    private static final double J2000_JULIAN_DATE = 2451545.0;
    private static final double EARTH_RADIUS_KM = 6378.137;
    private static final double EARTH_FLATTENING = 1.0 / 298.257223563;
    private static final double KM_PER_AU = 149_597_870.7;

    // Earth J2000 heliocentric orbital elements
    private static final double EARTH_A_AU = 1.000000;
    private static final double EARTH_E = 0.016709;
    private static final double EARTH_W_DEG = 282.9404;
    private static final double EARTH_M0_DEG = 356.0470;
    private static final double EARTH_N_DEG_PER_DAY = 0.9856002585;

    public static final class SolarEphemeris {
        public final double raHours;
        public final double decDeg;
        public final double eclipticLonDeg;
        public final double distanceAu;
        public final double azimuthDeg;
        public final double elevationDeg;

        SolarEphemeris(
                double raHours,
                double decDeg,
                double eclipticLonDeg,
                double distanceAu,
                double azimuthDeg,
                double elevationDeg
        ) {
            this.raHours = raHours;
            this.decDeg = decDeg;
            this.eclipticLonDeg = eclipticLonDeg;
            this.distanceAu = distanceAu;
            this.azimuthDeg = azimuthDeg;
            this.elevationDeg = elevationDeg;
        }
    }

    public static final class LunarEphemeris {
        public final double raHours;
        public final double decDeg;
        public final double eclipticLonDeg;
        public final double distanceKm;
        public final double azimuthDeg;
        public final double elevationDeg;
        public final double sunAzimuthDeg;
        public final double sunElevationDeg;
        public final double elongationDeg;
        public final double illuminationPercent;
        public final boolean waxing;
        public final String phaseName;
        public final double brightLimbAngleFromZenithDeg;

        LunarEphemeris(
                double raHours,
                double decDeg,
                double eclipticLonDeg,
                double distanceKm,
                double azimuthDeg,
                double elevationDeg,
                double sunAzimuthDeg,
                double sunElevationDeg,
                double elongationDeg,
                double illuminationPercent,
                boolean waxing,
                String phaseName,
                double brightLimbAngleFromZenithDeg
        ) {
            this.raHours = raHours;
            this.decDeg = decDeg;
            this.eclipticLonDeg = eclipticLonDeg;
            this.distanceKm = distanceKm;
            this.azimuthDeg = azimuthDeg;
            this.elevationDeg = elevationDeg;
            this.sunAzimuthDeg = sunAzimuthDeg;
            this.sunElevationDeg = sunElevationDeg;
            this.elongationDeg = elongationDeg;
            this.illuminationPercent = illuminationPercent;
            this.waxing = waxing;
            this.phaseName = phaseName;
            this.brightLimbAngleFromZenithDeg = brightLimbAngleFromZenithDeg;
        }
    }

    public static final class PlanetEphemeris {
        public final double raHours;
        public final double decDeg;
        public final double distanceAu;
        public final double apparentMagnitude;
        public final double azimuthDeg;
        public final double elevationDeg;

        PlanetEphemeris(
                double raHours,
                double decDeg,
                double distanceAu,
                double apparentMagnitude,
                double azimuthDeg,
                double elevationDeg
        ) {
            this.raHours = raHours;
            this.decDeg = decDeg;
            this.distanceAu = distanceAu;
            this.apparentMagnitude = apparentMagnitude;
            this.azimuthDeg = azimuthDeg;
            this.elevationDeg = elevationDeg;
        }
    }

    private SolarSystemCalculator() {
    }

    @NonNull
    public static SolarEphemeris computeSunEphemeris(
            double observerLatDeg,
            double observerLonDeg,
            long utcMillis
    ) {
        double[] eq = AstronomicalConverter.computeSunEquatorial(utcMillis);
        double raH = eq[0];
        double decD = eq[1];
        double eclLon = eq[2];
        double distAu = eq[3];
        double[] azEl = AstronomicalConverter.equatorialToHorizontal(
                raH, decD, observerLatDeg, observerLonDeg, utcMillis
        );
        return new SolarEphemeris(raH, decD, eclLon, distAu, azEl[0], azEl[1]);
    }

    @NonNull
    public static LunarEphemeris computeMoonEphemeris(
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long utcMillis
    ) {
        double d = AstronomicalConverter.toJulianDate(utcMillis) - J2000_JULIAN_DATE;

        // Low-precision Meeus/Schlyter lunar orbital elements with major periodic terms (<0.2° error)
        double l0 = normalizeDeg(218.3164477 + 13.17639648 * d);     // Mean longitude
        double mmDeg = normalizeDeg(134.9633964 + 13.06499295 * d);  // Moon mean anomaly
        double dElDeg = normalizeDeg(297.8501921 + 12.19074912 * d); // Mean elongation from Sun
        double fDeg = normalizeDeg(93.2720950 + 13.22935024 * d);    // Argument of latitude
        double msDeg = normalizeDeg(357.5291092 + 0.98560028 * d);   // Sun mean anomaly

        double mm = Math.toRadians(mmDeg);
        double dEl = Math.toRadians(dElDeg);
        double f = Math.toRadians(fDeg);
        double ms = Math.toRadians(msDeg);

        double eclLonDeg = l0
                + 6.2886 * Math.sin(mm)
                + 1.2740 * Math.sin(2.0 * dEl - mm)
                + 0.6583 * Math.sin(2.0 * dEl)
                + 0.2136 * Math.sin(2.0 * mm)
                - 0.1851 * Math.sin(ms)
                - 0.1143 * Math.sin(2.0 * f);

        double eclLatDeg = 5.1282 * Math.sin(f)
                + 0.2806 * Math.sin(mm + f)
                + 0.2777 * Math.sin(mm - f)
                + 0.1732 * Math.sin(2.0 * dEl - f);

        double distanceKm = 385_000.56
                - 20_905.35 * Math.cos(mm)
                - 3_699.11 * Math.cos(2.0 * dEl - mm)
                - 2_955.97 * Math.cos(2.0 * dEl)
                - 569.92 * Math.cos(2.0 * mm);

        double eclLonRad = Math.toRadians(eclLonDeg);
        double eclLatRad = Math.toRadians(eclLatDeg);
        double epsRad = Math.toRadians(23.439291 - 3.563e-7 * d);

        double cosLat = Math.cos(eclLatRad);
        double sinLat = Math.sin(eclLatRad);
        double cosEps = Math.cos(epsRad);
        double sinEps = Math.sin(epsRad);
        double cosLon = Math.cos(eclLonRad);
        double sinLon = Math.sin(eclLonRad);

        double xEq = cosLat * cosLon;
        double yEq = cosLat * sinLon * cosEps - sinLat * sinEps;
        double zEq = cosLat * sinLon * sinEps + sinLat * cosEps;

        double geoRaH = normalizeDeg(Math.toDegrees(Math.atan2(yEq, xEq))) / 15.0;
        double geoDecD = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, zEq))));

        // Apply diurnal horizontal parallax for exact location-specific Moon coordinates (~1° max shift)
        double[] topoRaDec = applyTopocentricParallax(
                geoRaH, geoDecD, distanceKm / EARTH_RADIUS_KM,
                observerLatDeg, observerLonDeg, observerAltMeters, utcMillis
        );
        double moonRaH = topoRaDec[0];
        double moonDecD = topoRaDec[1];

        double[] moonAzEl = AstronomicalConverter.equatorialToHorizontal(
                moonRaH, moonDecD, observerLatDeg, observerLonDeg, utcMillis
        );
        SolarEphemeris sun = computeSunEphemeris(observerLatDeg, observerLonDeg, utcMillis);

        // Exact spherical elongation & illuminated fraction
        double raMRad = AstronomicalConverter.raHoursToRadians(moonRaH);
        double decMRad = Math.toRadians(moonDecD);
        double raSRad = AstronomicalConverter.raHoursToRadians(sun.raHours);
        double decSRad = Math.toRadians(sun.decDeg);

        double cosPsi = Math.sin(decSRad) * Math.sin(decMRad)
                + Math.cos(decSRad) * Math.cos(decMRad) * Math.cos(raSRad - raMRad);
        cosPsi = Math.max(-1.0, Math.min(1.0, cosPsi));
        double psiRad = Math.acos(cosPsi);
        double elongationDeg = Math.toDegrees(psiRad);

        double sunDistKm = sun.distanceAu * KM_PER_AU;
        double phaseAngleRad = Math.atan2(
                sunDistKm * Math.sin(psiRad),
                Math.max(1.0, distanceKm - sunDistKm * cosPsi)
        );
        double illuminationPercent = Math.max(
                0.0, Math.min(100.0, 50.0 * (1.0 + Math.cos(phaseAngleRad)))
        );

        // Signed ecliptic longitude lead determines waxing (0°..180°) vs waning (180°..360°)
        double deltaEclLonDeg = normalizeDeg(normalizeDeg(eclLonDeg) - sun.eclipticLonDeg);
        boolean waxing = deltaEclLonDeg < 180.0;
        String phaseName = classifyMoonPhase(illuminationPercent, waxing);

        double brightLimbZenithDeg = computeBrightLimbAngleFromZenithDeg(
                moonAzEl[0], moonAzEl[1], sun.azimuthDeg, sun.elevationDeg
        );

        return new LunarEphemeris(
                moonRaH,
                moonDecD,
                normalizeDeg(eclLonDeg),
                distanceKm,
                moonAzEl[0],
                moonAzEl[1],
                sun.azimuthDeg,
                sun.elevationDeg,
                elongationDeg,
                illuminationPercent,
                waxing,
                phaseName,
                brightLimbZenithDeg
        );
    }

    @NonNull
    public static PlanetEphemeris computePlanetEphemeris(
            @NonNull String planetId,
            double semiMajorAxisAu,
            double eccentricity,
            double inclinationDeg,
            double ascendingNodeDeg,
            double argPerihelionDeg,
            double meanAnomalyAtJ2000Deg,
            double meanMotionDegPerDay,
            double fallbackMagnitude,
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long utcMillis
    ) {
        double daysSinceJ2000 = AstronomicalConverter.toJulianDate(utcMillis) - J2000_JULIAN_DATE;

        // 1. Earth heliocentric ecliptic rectangular coordinates (AU)
        double earthM = Math.toRadians(normalizeDeg(EARTH_M0_DEG + EARTH_N_DEG_PER_DAY * daysSinceJ2000));
        double earthE = solveKepler(earthM, EARTH_E);
        double earthXv = EARTH_A_AU * (Math.cos(earthE) - EARTH_E);
        double earthYv = EARTH_A_AU * (Math.sqrt(1.0 - EARTH_E * EARTH_E) * Math.sin(earthE));
        double earthV = Math.atan2(earthYv, earthXv);
        double earthR = Math.hypot(earthXv, earthYv);
        double earthLon = earthV + Math.toRadians(EARTH_W_DEG);
        double xe = earthR * Math.cos(earthLon);
        double ye = earthR * Math.sin(earthLon);
        double ze = 0.0;

        // 2. Target planet heliocentric ecliptic rectangular coordinates (AU)
        double mRad = Math.toRadians(normalizeDeg(meanAnomalyAtJ2000Deg + meanMotionDegPerDay * daysSinceJ2000));
        double eccAnom = solveKepler(mRad, eccentricity);
        double xv = semiMajorAxisAu * (Math.cos(eccAnom) - eccentricity);
        double yv = semiMajorAxisAu * (Math.sqrt(1.0 - eccentricity * eccentricity) * Math.sin(eccAnom));
        double v = Math.atan2(yv, xv);
        double rAu = Math.hypot(xv, yv);

        double nodeRad = Math.toRadians(ascendingNodeDeg);
        double wRad = Math.toRadians(argPerihelionDeg);
        double incRad = Math.toRadians(inclinationDeg);

        double u = v + wRad;
        double cosNode = Math.cos(nodeRad);
        double sinNode = Math.sin(nodeRad);
        double cosU = Math.cos(u);
        double sinU = Math.sin(u);
        double cosInc = Math.cos(incRad);
        double sinInc = Math.sin(incRad);

        double xh = rAu * (cosNode * cosU - sinNode * sinU * cosInc);
        double yh = rAu * (sinNode * cosU + cosNode * sinU * cosInc);
        double zh = rAu * (sinU * sinInc);

        // 3. Geocentric ecliptic coordinates & Earth-Planet distance (AU)
        double xg = xh - xe;
        double yg = yh - ye;
        double zg = zh - ze;
        double deltaAu = Math.sqrt(xg * xg + yg * yg + zg * zg);

        // Phase angle i (Sun-Planet-Earth angle in degrees)
        double cosPhase = (rAu * rAu + deltaAu * deltaAu - earthR * earthR) / Math.max(1e-9, 2.0 * rAu * deltaAu);
        cosPhase = Math.max(-1.0, Math.min(1.0, cosPhase));
        double phaseDeg = Math.toDegrees(Math.acos(cosPhase));
        double apparentMag = computePlanetApparentMagnitude(planetId, rAu, deltaAu, phaseDeg, fallbackMagnitude);

        // 4. Geocentric ecliptic -> equatorial
        double obliquityRad = Math.toRadians(23.4393 - 3.563e-7 * daysSinceJ2000);
        double cosEps = Math.cos(obliquityRad);
        double sinEps = Math.sin(obliquityRad);

        double xEq = xg;
        double yEq = yg * cosEps - zg * sinEps;
        double zEq = yg * sinEps + zg * cosEps;

        double geoRaH = normalizeDeg(Math.toDegrees(Math.atan2(yEq, xEq))) / 15.0;
        double geoDecD = Math.toDegrees(Math.atan2(zEq, Math.hypot(xEq, yEq)));

        double distEarthRadii = (deltaAu * KM_PER_AU) / EARTH_RADIUS_KM;
        double[] topoRaDec = applyTopocentricParallax(
                geoRaH, geoDecD, distEarthRadii,
                observerLatDeg, observerLonDeg, observerAltMeters, utcMillis
        );

        double[] azEl = AstronomicalConverter.equatorialToHorizontal(
                topoRaDec[0], topoRaDec[1], observerLatDeg, observerLonDeg, utcMillis
        );
        return new PlanetEphemeris(
                topoRaDec[0], topoRaDec[1], deltaAu, apparentMag, azEl[0], azEl[1]
        );
    }

    @NonNull
    public static String classifyMoonPhase(double illuminationPercent, boolean waxing) {
        if (illuminationPercent < 2.0) {
            return "New Moon";
        }
        if (illuminationPercent > 98.0) {
            return "Full Moon";
        }
        if (illuminationPercent >= 45.0 && illuminationPercent <= 55.0) {
            return waxing ? "First Quarter (Half Moon)" : "Last Quarter (Half Moon)";
        }
        if (illuminationPercent < 45.0) {
            return waxing ? "Waxing Crescent" : "Waning Crescent";
        }
        return waxing ? "Waxing Gibbous" : "Waning Gibbous";
    }

    /**
     * Computes angle in degrees [0, 360) of the Moon's sunlit limb clockwise around the Moon's
     * center relative to the observer's local sky Zenith ("up" = 0°, East = 90°, Nadir = 180°, West = 270°).
     */
    public static double computeBrightLimbAngleFromZenithDeg(
            double moonAzDeg,
            double moonElDeg,
            double sunAzDeg,
            double sunElDeg
    ) {
        double mAz = Math.toRadians(moonAzDeg);
        double mEl = Math.toRadians(moonElDeg);
        double sAz = Math.toRadians(sunAzDeg);
        double sEl = Math.toRadians(sunElDeg);

        // Unit vectors in local ENU (X=East, Y=North, Z=Up)
        double mx = Math.cos(mEl) * Math.sin(mAz);
        double my = Math.cos(mEl) * Math.cos(mAz);
        double mz = Math.sin(mEl);

        double sx = Math.cos(sEl) * Math.sin(sAz);
        double sy = Math.cos(sEl) * Math.cos(sAz);
        double sz = Math.sin(sEl);

        // Tangent component of Sun relative to Moon on sky sphere
        double dot = sx * mx + sy * my + sz * mz;
        double tx = sx - dot * mx;
        double ty = sy - dot * my;
        double tz = sz - dot * mz;

        // Orthogonal sky basis at Moon: skyRight (increasing Azimuth), skyUp (toward Zenith)
        double rx = Math.cos(mAz);
        double ry = -Math.sin(mAz);
        double rz = 0.0;

        double ux = -Math.sin(mEl) * Math.sin(mAz);
        double uy = -Math.sin(mEl) * Math.cos(mAz);
        double uz = Math.cos(mEl);

        double compRight = tx * rx + ty * ry + tz * rz;
        double compUp = tx * ux + ty * uy + tz * uz;
        return normalizeDeg(Math.toDegrees(Math.atan2(compRight, compUp)));
    }

    private static double[] applyTopocentricParallax(
            double geoRaHours,
            double geoDecDeg,
            double distanceEarthRadii,
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long utcMillis
    ) {
        if (distanceEarthRadii <= 1.0 || Double.isInfinite(distanceEarthRadii)) {
            return new double[]{geoRaHours, geoDecDeg};
        }
        double clampedLat = Math.max(-89.9999, Math.min(89.9999, observerLatDeg));
        double latRad = Math.toRadians(clampedLat);
        double u = Math.atan((1.0 - EARTH_FLATTENING) * Math.tan(latRad));
        double hRatio = observerAltMeters / (EARTH_RADIUS_KM * 1000.0);
        double rhoSinPhi = (1.0 - EARTH_FLATTENING) * Math.sin(u) + hRatio * Math.sin(latRad);
        double rhoCosPhi = Math.cos(u) + hRatio * Math.cos(latRad);

        double lstRad = AstronomicalConverter.computeGmstRad(utcMillis) + Math.toRadians(observerLonDeg);
        double raRad = AstronomicalConverter.raHoursToRadians(geoRaHours);
        double decRad = Math.toRadians(geoDecDeg);
        double haRad = lstRad - raRad;
        double sinPi = Math.min(0.99, 1.0 / distanceEarthRadii);

        double dAlphaRad = Math.atan2(
                -rhoCosPhi * sinPi * Math.sin(haRad),
                Math.cos(decRad) - rhoCosPhi * sinPi * Math.cos(haRad)
        );
        double topoRaRad = raRad + dAlphaRad;
        double topoDecRad = Math.atan2(
                (Math.sin(decRad) - rhoSinPhi * sinPi) * Math.cos(dAlphaRad),
                Math.cos(decRad) - rhoCosPhi * sinPi * Math.cos(haRad)
        );
        return new double[]{
                normalizeDeg(Math.toDegrees(topoRaRad)) / 15.0,
                Math.toDegrees(topoDecRad)
        };
    }

    private static double computePlanetApparentMagnitude(
            @NonNull String planetId,
            double rAu,
            double deltaAu,
            double iDeg,
            double fallbackMag
    ) {
        double distTerm = 5.0 * Math.log10(Math.max(1e-6, rAu * deltaAu));
        switch (planetId) {
            case "planet_mercury":
                return -0.60 + distTerm + 0.0498 * iDeg - 4.88e-4 * iDeg * iDeg + 3.02e-6 * iDeg * iDeg * iDeg;
            case "planet_venus":
                return -4.47 + distTerm + 0.0103 * iDeg + 5.7e-5 * iDeg * iDeg;
            case "planet_mars":
                return -1.52 + distTerm + 0.016 * iDeg;
            case "planet_jupiter":
                return -9.40 + distTerm + 0.005 * iDeg;
            case "planet_saturn":
                return -8.88 + distTerm + 0.044 * iDeg;
            case "planet_uranus":
                return -7.19 + distTerm + 0.002 * iDeg;
            case "planet_neptune":
                return -6.87 + distTerm + 0.001 * iDeg;
            case "planet_ceres":
                return 3.34 + distTerm + 0.029 * iDeg;
            case "planet_pluto":
                return -1.00 + distTerm + 0.041 * iDeg;
            case "planet_haumea":
                return 0.14 + distTerm + 0.025 * iDeg;
            case "planet_makemake":
                return -0.25 + distTerm + 0.025 * iDeg;
            case "planet_eris":
                return -1.26 + distTerm + 0.025 * iDeg;
            default:
                return fallbackMag;
        }
    }

    public static final int SOLAR_SYSTEM_BODY_COUNT = 14;

    /**
     * Default observer coordinates used only while waiting for the first GNSS / NavIC fix.
     */
    public static final double DEFAULT_FALLBACK_LAT_DEG = 13.04;
    public static final double DEFAULT_FALLBACK_LON_DEG = 80.05;

    /**
     * Builds all 14 observable Solar System bodies (Sun, Moon, Mercury..Neptune + 5 IAU dwarf planets:
     * Ceres, Pluto, Haumea, Makemake, Eris) purely in memory and computes their live
     * topocentric Azimuth/Elevation for the supplied observer and UTC epoch.
     */
    public static java.util.List<com.kthrn2k08s.chronosky.domain.CelestialBody> createAllSolarSystemBodies(
            double observerLatDeg,
            double observerLonDeg,
            double observerAltMeters,
            long utcMillis
    ) {
        java.util.List<com.kthrn2k08s.chronosky.domain.CelestialBody> bodies = new java.util.ArrayList<>(SOLAR_SYSTEM_BODY_COUNT);
        bodies.add(new com.kthrn2k08s.chronosky.domain.Sun());
        bodies.add(new com.kthrn2k08s.chronosky.domain.Moon());
        bodies.add(new com.kthrn2k08s.chronosky.domain.Planet(
                "planet_mercury", "Mercury", -0.4, "#B5B0A8",
                4879, 87.97, 0, 167,
                0.387099, 0.205636, 7.00498, 48.33077, 29.12703, 174.7925, 4.09233445,
                "The innermost and smallest planet in the Solar System, zipping around the Sun every 88 Earth days."
        ));
        bodies.add(new com.kthrn2k08s.chronosky.domain.Planet(
                "planet_venus", "Venus", -4.4, "#FFF3D1",
                12104, 224.70, 0, 464,
                0.723336, 0.006777, 3.39468, 76.67984, 54.92262, 50.3766, 1.60213034,
                "Shrouded in thick sulfuric-acid clouds that trap heat in a runaway greenhouse effect, shining as the brightest planet in our night sky."
        ));
        bodies.add(new com.kthrn2k08s.chronosky.domain.Planet(
                "planet_mars", "Mars", -2.0, "#E2583E",
                6779, 686.98, 2, -65,
                1.523710, 0.093394, 1.84969, 49.55954, 286.4968, 19.4125, 0.52403300,
                "The Red Planet, tinted by iron oxide dust and home to Olympus Mons, the tallest volcano in the Solar System."
        ));
        bodies.add(new com.kthrn2k08s.chronosky.domain.Planet(
                "planet_jupiter", "Jupiter", -2.7, "#E3B787",
                139820, 4332.59, 95, -110,
                5.202887, 0.048386, 1.30440, 100.47391, 273.8674, 20.0202, 0.08309121,
                "A colossal gas giant famous for its swirling ammonia cloud bands and the centuries-old Great Red Spot storm."
        ));
        bodies.add(new com.kthrn2k08s.chronosky.domain.Planet(
                "planet_saturn", "Saturn", 0.5, "#EAD39C",
                116460, 10759.22, 146, -140,
                9.536676, 0.053862, 2.48599, 113.66242, 339.3939, 317.0207, 0.03345965,
                "Adorned with an expansive system of icy rings spanning nearly 300,000 kilometers yet astonishingly low in density."
        ));
        bodies.add(new com.kthrn2k08s.chronosky.domain.Planet(
                "planet_uranus", "Uranus", 5.7, "#8CE0E8",
                50724, 30688.50, 28, -195,
                19.189165, 0.047257, 0.77264, 74.01693, 96.9989, 142.2386, 0.01172834,
                "An ice giant tipped over on its side at nearly 98 degrees, rolling around the Sun with faint dark rings."
        ));
        bodies.add(new com.kthrn2k08s.chronosky.domain.Planet(
                "planet_neptune", "Neptune", 7.8, "#3F6CE8",
                49244, 60195.00, 16, -200,
                30.068963, 0.008586, 1.76917, 131.72169, 273.2497, 259.9087, 0.0059811400,
                "The outermost major ice giant, swept by supersonic methane winds and orbited by retrograde moon Triton."
        ));
        bodies.add(new com.kthrn2k08s.chronosky.domain.Planet(
                "planet_ceres", "Ceres", 7.6, "#A8A39D",
                939, 1683.26, 0, -105,
                2.769289, 0.076875, 10.59128, 80.30119, 73.80897, 8.0964, 0.2138708440,
                "The largest body and sole dwarf planet in the main Asteroid Belt, containing roughly a third of the belt's total mass."
        ));
        bodies.add(new com.kthrn2k08s.chronosky.domain.Planet(
                "planet_pluto", "Pluto", 14.2, "#C9B39B",
                2376, 90560.00, 5, -229,
                39.481687, 0.248808, 17.14175, 110.30347, 113.7633, 14.8620, 0.0039691000,
                "A nitrogen-ice-covered Kuiper Belt dwarf planet with a heart-shaped Tombaugh Regio plain and binary-like companion Charon."
        ));
        bodies.add(new com.kthrn2k08s.chronosky.domain.Planet(
                "planet_haumea", "Haumea", 17.3, "#E6ECF5",
                1560, 104051.19, 2, -241,
                43.294469, 0.191827, 28.21085, 122.10271, 238.55542, 192.1560, 0.0034598350,
                "A rapidly rotating triaxial Kuiper Belt dwarf planet with bright crystalline water-ice crust, two moons, and a thin ring."
        ));
        bodies.add(new com.kthrn2k08s.chronosky.domain.Planet(
                "planet_makemake", "Makemake", 17.0, "#C88A6B",
                1430, 112250.64, 1, -239,
                45.540054, 0.158547, 28.98053, 79.64391, 295.03604, 141.3752, 0.0032071090,
                "A bright tholin-tinted Kuiper Belt dwarf planet rich in methane and ethane ices beyond Neptune."
        ));
        bodies.add(new com.kthrn2k08s.chronosky.domain.Planet(
                "planet_eris", "Eris", 18.7, "#DCE3EC",
                2326, 203486.90, 1, -243,
                67.705717, 0.439806, 44.17117, 35.89262, 151.66388, 193.0201, 0.0017691560,
                "The most massive known Kuiper Belt / scattered-disc dwarf planet, orbited by moon Dysnomia in a highly inclined orbit."
        ));
        for (com.kthrn2k08s.chronosky.domain.CelestialBody body : bodies) {
            body.updateHorizontalCoordinates(observerLatDeg, observerLonDeg, observerAltMeters, utcMillis);
        }
        return bodies;
    }

    private static double solveKepler(double mRad, double e) {
        double E = mRad + e * Math.sin(mRad) * (1.0 + e * Math.cos(mRad));
        for (int i = 0; i < 10; i++) {
            double f = E - e * Math.sin(E) - mRad;
            double fp = 1.0 - e * Math.cos(E);
            double d = f / fp;
            E -= d;
            if (Math.abs(d) < 1e-9) {
                break;
            }
        }
        return E;
    }

    private static double normalizeDeg(double deg) {
        double r = deg % 360.0;
        return r < 0.0 ? r + 360.0 : r;
    }
}
