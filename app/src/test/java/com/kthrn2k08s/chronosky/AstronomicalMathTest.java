package com.kthrn2k08s.chronosky;

import com.kthrn2k08s.chronosky.data.AstrometricsDatabaseHelper;
import com.kthrn2k08s.chronosky.domain.CanonicalIauRegistry;
import com.kthrn2k08s.chronosky.domain.Constellation;
import com.kthrn2k08s.chronosky.domain.ConstellationArt;
import com.kthrn2k08s.chronosky.domain.ConstellationArtResolver;
import com.kthrn2k08s.chronosky.domain.Dso;
import com.kthrn2k08s.chronosky.domain.FabConstellationLoader;
import com.kthrn2k08s.chronosky.domain.Moon;
import com.kthrn2k08s.chronosky.domain.Planet;
import com.kthrn2k08s.chronosky.domain.Satellite;
import com.kthrn2k08s.chronosky.domain.Star;
import com.kthrn2k08s.chronosky.domain.Sun;
import com.kthrn2k08s.chronosky.location.GnssTelemetry;
import com.kthrn2k08s.chronosky.math.AstronomicalConverter;
import com.kthrn2k08s.chronosky.math.SolarSystemCalculator;
import com.kthrn2k08s.chronosky.spatial.SpatialStarIndex;
import com.kthrn2k08s.chronosky.ui.QuickSearchBottomSheet;
import com.kthrn2k08s.chronosky.ui.SkyOverlayView;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AstronomicalMathTest {

    @Test
    public void testPolarisElevationMatchesObserverLatitude() {
        // Polaris (Dec ~ 89.264 deg) should have elevation within ~1 deg of observer latitude
        Star polaris = new Star(
                "star_polaris", "Polaris", "Alpha Ursae Minoris",
                2.5303, 89.2641, 1.98, "F7Ib", 433.0, "Ursa Minor", "North Star"
        );
        double observerLat = 28.6139; // New Delhi latitude
        double observerLon = 77.2090;
        long utcMillis = Instant.parse("2026-12-02T18:00:00Z").toEpochMilli();

        polaris.updateHorizontalCoordinates(observerLat, observerLon, 216.0, utcMillis);

        assertEquals(observerLat, polaris.getElevationDeg(), 1.0);
        assertTrue(polaris.isVisibleAboveHorizon());
    }

    @Test
    public void testKeplerianSatellitePropagationProducesValidOrbit() {
        long epoch = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli();
        Satellite iss = new Satellite(
                "sat_iss", "ISS (Zarya)", 25544, "Space Station", "NASA",
                -2.5, epoch, 51.6416, 247.4627, 0.0006703, 130.5360,
                325.0288, 15.49815350, "ISS"
        );

        long now = Instant.parse("2026-12-02T12:00:00Z").toEpochMilli();
        iss.updateHorizontalCoordinates(12.9716, 77.5946, 920.0, now);

        // ISS orbital altitude is ~400-430 km and speed ~7.66 km/s
        assertTrue("Altitude should be in LEO range", iss.getAltitudeKm() > 380.0 && iss.getAltitudeKm() < 460.0);
        assertTrue("Velocity should be ~7.66 km/s", iss.getVelocityKmS() > 7.4 && iss.getVelocityKmS() < 7.9);
        assertTrue("Azimuth in [0, 360)", iss.getAzimuthDeg() >= 0.0 && iss.getAzimuthDeg() < 360.0);
        assertTrue("Elevation in [-90, 90]", iss.getElevationDeg() >= -90.0 && iss.getElevationDeg() <= 90.0);
    }

    @Test
    public void testProjectionDirectlyAheadMapsToScreenCenter() {
        // Identity rotation matrix: device +Z points Up (Zenith), -Z points Down (Nadir),
        // +Y points North, +X points East.
        // Rotate 90 deg around X so rear camera (-Z_device) points North (+Y_world) at Horizon (El=0):
        // Row 0 (X_world=East): (1, 0, 0)
        // Row 1 (Y_world=North): (0, 0, -1)
        // Row 2 (Z_world=Up): (0, 1, 0)
        float[] rotLookingNorthHorizon = new float[]{
                1f, 0f, 0f,
                0f, 0f, -1f,
                0f, 1f, 0f
        };
        float[] out = new float[2];
        boolean visible = AstronomicalConverter.projectHorizontalToScreen(
                0.0, 0.0, rotLookingNorthHorizon, 1080, 2400, 60.0, out
        );
        assertTrue(visible);
        assertEquals(540f, out[0], 1.0f);
        assertEquals(1200f, out[1], 1.0f);
    }

    @Test
    public void testSatelliteTrajectoryArcPredictionCountAndBounds() {
        long epoch = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli();
        Satellite iss = new Satellite(
                "sat_iss", "ISS (Zarya)", 25544, "Space Station", "NASA",
                -2.5, epoch, 51.6416, 247.4627, 0.0006703, 130.5360,
                325.0288, 15.49815350, "ISS"
        );
        long now = Instant.parse("2026-12-02T12:00:00Z").toEpochMilli();
        List<Satellite.TrajectoryPoint> arc = iss.predictTrajectory(28.6139, 77.2090, 216.0, now);

        assertEquals(25, arc.size());
        for (Satellite.TrajectoryPoint pt : arc) {
            assertTrue(pt.azimuthDeg >= 0.0 && pt.azimuthDeg < 360.0);
            assertTrue(pt.elevationDeg >= -90.0 && pt.elevationDeg <= 90.0);
        }
    }

    @Test
    public void testBelowHorizonStarFlaggedForForecastMode() {
        // Canopus (Dec -52.7 deg) is always below horizon from northern high-latitude observer (65 deg N)
        Star canopus = new Star(
                "star_canopus", "Canopus", "Alpha Carinae",
                6.3992, -52.6957, -0.74, "A9II", 310.0, "Carina", "Southern star"
        );
        long utcMillis = Instant.parse("2026-12-02T18:00:00Z").toEpochMilli();
        canopus.updateHorizontalCoordinates(65.0, 25.0, 10.0, utcMillis);

        assertFalse(canopus.isVisibleAboveHorizon());
        assertTrue(canopus.getElevationDeg() < 0.0);
    }

    @Test
    public void testPlanetHeliocentricToHorizontalProducesValidCoordinates() {
        Planet jupiter = new Planet(
                "planet_jupiter", "Jupiter", -2.4, "#FDBA74", 139820,
                4332.59, 95, -110,
                5.20256, 0.048498, 1.3030, 100.4542, 273.8777,
                19.8950, 0.0830853001, "Jupiter"
        );
        long utcMillis = Instant.parse("2026-12-02T18:00:00Z").toEpochMilli();
        jupiter.updateHorizontalCoordinates(28.6139, 77.2090, 216.0, utcMillis);

        // Jupiter distance from Earth is roughly between 3.9 and 6.5 AU
        assertTrue(jupiter.getDistanceAu() > 3.9 && jupiter.getDistanceAu() < 6.5);
        assertTrue(jupiter.getAzimuthDeg() >= 0.0 && jupiter.getAzimuthDeg() < 360.0);
        assertTrue(jupiter.getElevationDeg() >= -90.0 && jupiter.getElevationDeg() <= 90.0);

        double[] eclipticPoint = AstronomicalConverter.eclipticToHorizontal(
                90.0, 0.0, 28.6139, 77.2090, utcMillis
        );
        assertTrue(eclipticPoint[0] >= 0.0 && eclipticPoint[0] < 360.0);
    }

    @Test
    public void testActivePositioningConstellationPriority() {
        GnssTelemetry navicTelemetry = new GnssTelemetry(20, 12, 4, 3, 8, 2, 0, 0);
        assertTrue(navicTelemetry.isNavicDetected());
        assertEquals("NavIC 4 • GPS 8", navicTelemetry.formatConciseBadge());
        assertTrue(navicTelemetry.formatDetailedBreakdown().contains("GLONASS      : 2"));

        GnssTelemetry fallbackTelemetry = new GnssTelemetry(18, 10, 0, 0, 6, 4, 3, 0);
        assertFalse(fallbackTelemetry.isNavicDetected());
        assertEquals("No NavIC • GPS 6", fallbackTelemetry.formatConciseBadge());

        GnssTelemetry searchingTelemetry = new GnssTelemetry(0, 0, 0, 0, 0, 0, 0, 0);
        assertEquals("Searching…", searchingTelemetry.formatConciseBadge());

        assertEquals("N", AstronomicalConverter.azimuthToCardinal(0.0));
        assertEquals("SE", AstronomicalConverter.azimuthToCardinal(142.0));
        assertEquals("NW", AstronomicalConverter.azimuthToCardinal(315.0));
        assertEquals("N", AstronomicalConverter.azimuthToCardinal(359.0));
    }

    @Test
    public void testIssTleParsingAndKeplerianPropagation() {
        String tle1 = "1 25544U 98067A   26335.50000000  .00016717  00000-0  30124-3 0  9995";
        String tle2 = "2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.49815350484210";
        Satellite iss = Satellite.fromTle(
                "sat_iss", "ISS (Zarya)", 25544, "Space Station", "NASA",
                -2.5, tle1, tle2, "ISS"
        );

        assertEquals(51.6416, iss.getInclinationDeg(), 0.0001);
        assertEquals(0.0006703, iss.getEccentricity(), 0.0000001);
        assertEquals(15.49815350, iss.getMeanMotionRevPerDay(), 0.000001);

        long now = Instant.parse("2026-12-02T18:00:00Z").toEpochMilli();
        iss.updateHorizontalCoordinates(28.6139, 77.2090, 216.0, now);
        assertTrue(iss.getAltitudeKm() > 380.0 && iss.getAltitudeKm() < 460.0);
        assertTrue(iss.getVelocityKmS() > 7.4 && iss.getVelocityKmS() < 7.9);
    }

    @Test
    public void testSunEphemerisAndConstellationBoundaryUpdate() {
        Sun sun = new Sun();
        // December 3 solar declination is ~ -22.1 deg, distance ~ 0.9856 AU
        long decUtc = Instant.parse("2026-12-03T06:30:00Z").toEpochMilli();
        sun.updateHorizontalCoordinates(13.0827, 80.2707, 10.0, decUtc);

        assertEquals(-22.1, sun.getDecDeg(), 1.0);
        assertTrue(sun.getDistanceAu() > 0.98 && sun.getDistanceAu() < 0.99);
        assertTrue(sun.isVisibleAboveHorizon()); // Local noon-ish in Chennai

        Constellation tri = new Constellation(
                "const_tri", "Triangulum", "Tri", "Triangle", 2.2, 31.5, 3.0, "The Triangle",
                Arrays.asList(
                        new Constellation.Node("n0", 2.159, 34.987),
                        new Constellation.Node("n1", 1.885, 29.579),
                        new Constellation.Node("n2", 2.289, 33.847)
                ),
                Collections.singletonList(new Constellation.Edge(0, 1)),
                null
        );
        tri.updateHorizontalCoordinates(13.0827, 80.2707, 10.0, decUtc);
        assertEquals(3, tri.getNodes().size());
        assertTrue(tri.getNodes().get(0).getAzimuthDeg() >= 0.0);
    }

    @Test
    public void testMoonEphemerisAndConstellationArtAnchorUpdate() {
        Moon moon = new Moon();
        long utcMillis = Instant.parse("2026-12-03T12:00:00Z").toEpochMilli();
        moon.updateHorizontalCoordinates(13.0827, 80.2707, 10.0, utcMillis);
        assertTrue(moon.getIlluminationPercent() >= 0.0 && moon.getIlluminationPercent() <= 100.0);
        assertTrue(moon.getAzimuthDeg() >= 0.0 && moon.getAzimuthDeg() < 360.0);
        assertTrue(moon.getDistanceKm() > 350000.0 && moon.getDistanceKm() < 410000.0);
        assertTrue(moon.getBrightLimbAngleFromZenithDeg() >= 0.0 && moon.getBrightLimbAngleFromZenithDeg() < 360.0);
        assertFalse(moon.getPhaseName().isEmpty());

        // Verify all 8 Moon phase classifications & outer planet (Uranus/Neptune) ephemeris
        assertEquals("New Moon", SolarSystemCalculator.classifyMoonPhase(0.8, true));
        assertEquals("Waxing Crescent", SolarSystemCalculator.classifyMoonPhase(22.0, true));
        assertEquals("First Quarter (Half Moon)", SolarSystemCalculator.classifyMoonPhase(50.0, true));
        assertEquals("Waxing Gibbous", SolarSystemCalculator.classifyMoonPhase(78.0, true));
        assertEquals("Full Moon", SolarSystemCalculator.classifyMoonPhase(99.2, false));
        assertEquals("Waning Gibbous", SolarSystemCalculator.classifyMoonPhase(78.0, false));
        assertEquals("Last Quarter (Half Moon)", SolarSystemCalculator.classifyMoonPhase(50.0, false));
        assertEquals("Waning Crescent", SolarSystemCalculator.classifyMoonPhase(22.0, false));

        Planet uranus = new Planet(
                "planet_uranus", "Uranus", 5.7, "#7DD3FC", 50724, 30688.5, 28, -195,
                19.191264, 0.047168, 0.76986, 74.22988, 96.7344, 142.2679, 0.011731294, "Uranus"
        );
        uranus.updateHorizontalCoordinates(13.0827, 80.2707, 10.0, utcMillis);
        assertTrue(uranus.getDistanceAu() > 17.5 && uranus.getDistanceAu() < 21.5);
        assertTrue(uranus.getMagnitude() > 4.5 && uranus.getMagnitude() < 6.5);

        Planet neptune = new Planet(
                "planet_neptune", "Neptune", 7.8, "#60A5FA", 49244, 60195.0, 16, -200,
                30.068963, 0.008586, 1.76917, 131.72169, 273.2497, 259.9087, 0.005981140, "Neptune"
        );
        neptune.updateHorizontalCoordinates(13.0827, 80.2707, 10.0, utcMillis);
        assertTrue(neptune.getDistanceAu() > 28.0 && neptune.getDistanceAu() < 32.0);
        assertTrue(neptune.getMagnitude() > 7.0 && neptune.getMagnitude() < 8.5);

        ConstellationArt art = new ConstellationArt(
                "constellations_art/orion.png", 512, 512,
                new ConstellationArt.Anchor(27989, 145f, 180f, 5.9195, 7.4071),
                new ConstellationArt.Anchor(24436, 355f, 430f, 5.2423, -8.2016),
                new ConstellationArt.Anchor(25336, 310f, 175f, 5.4189, 6.3497)
        );
        art.updateAnchorHorizontalCoordinates(13.0827, 80.2707, utcMillis);
        assertTrue(art.getAnchor1().getAzimuthDeg() >= 0.0 && art.getAnchor1().getAzimuthDeg() < 360.0);
        assertTrue(art.getAnchor2().getAzimuthDeg() >= 0.0 && art.getAnchor2().getAzimuthDeg() < 360.0);
        assertTrue(art.getAnchor3().getAzimuthDeg() >= 0.0 && art.getAnchor3().getAzimuthDeg() < 360.0);
    }

    @Test
    public void testRefractionInverseEquatorialAndSpatialQuadtree() throws Exception {
        // Saemundsson/Bennett true-altitude refraction: ~0.483 deg lift at geometric horizon (h=0)
        double refractedHorizon = AstronomicalConverter.applyAtmosphericRefraction(0.0);
        assertEquals(0.483, refractedHorizon, 0.02);
        assertEquals(45.016, AstronomicalConverter.applyAtmosphericRefraction(45.0), 0.01);

        // Angular separation
        assertEquals(0.0, AstronomicalConverter.angularSeparationDeg(120.0, 30.0, 120.0, 30.0), 0.001);
        assertEquals(90.0, AstronomicalConverter.angularSeparationDeg(0.0, 0.0, 90.0, 0.0), 0.001);

        // Equatorial <-> Horizontal round-trip (standard + allocation-free overload)
        long utc = Instant.parse("2026-12-03T18:00:00Z").toEpochMilli();
        double lat = 13.0827;
        double lon = 80.2707;
        double targetRaH = 6.75248; // Sirius
        double targetDecDeg = -16.7161;
        double[] azEl = AstronomicalConverter.equatorialToHorizontal(targetRaH, targetDecDeg, lat, lon, utc);
        double[] zeroAllocAzEl = new double[2];
        AstronomicalConverter.equatorialToHorizontal(targetRaH, targetDecDeg, lat, lon, utc, zeroAllocAzEl);
        assertEquals(azEl[0], zeroAllocAzEl[0], 0.0001);
        assertEquals(azEl[1], zeroAllocAzEl[1], 0.0001);
        double[] recoveredRaDec = new double[2];
        AstronomicalConverter.horizontalToEquatorial(azEl[0], azEl[1], lat, lon, utc, recoveredRaDec);
        assertEquals(targetRaH, recoveredRaDec[0], 0.01);
        assertEquals(targetDecDeg, recoveredRaDec[1], 0.05);

        // Dso horizontal update
        Dso m42 = new Dso("dso_m42", "M42 (Orion Nebula)", "NGC 1976", "en", 5.588, -5.39, 4.0, 85.0, "Orion Nebula");
        m42.updateHorizontalCoordinates(lat, lon, 10.0, utc);
        assertEquals("Diffuse Nebula", m42.getHumanTypeLabel());
        assertTrue(m42.getAzimuthDeg() >= 0.0 && m42.getAzimuthDeg() < 360.0);

        // GnssTelemetry status summary
        GnssTelemetry navic = new GnssTelemetry(18, 12, 3, 2, 7, 2, 0, 0);
        assertEquals("NavIC Active", navic.formatStatusModeLabel());
        GnssTelemetry gpsOnly = new GnssTelemetry(12, 8, 0, 0, 8, 0, 0, 0);
        assertEquals("GPS Fallback", gpsOnly.formatStatusModeLabel());

        // SpatialStarIndex 500k+ binary quadtree loading & Sirius cone query
        File quadtreeFile = new File("src/main/assets/" + SpatialStarIndex.ASSET_NAME_500K);
        if (!quadtreeFile.exists()) {
            quadtreeFile = new File("app/src/main/assets/" + SpatialStarIndex.ASSET_NAME_500K);
        }
        assertTrue("stars_500k_quadtree.bin should exist", quadtreeFile.exists());
        try (FileInputStream fis = new FileInputStream(quadtreeFile)) {
            SpatialStarIndex index = SpatialStarIndex.loadFromStream(fis);
            assertTrue("Expected >= 500,000 real stars in 500k binary quadtree, got " + index.getNumStars(), index.getNumStars() >= 500000);
            int[] hitBuf = new int[4000];
            int wideHits = index.queryCone(targetRaH, targetDecDeg, 12.0, 6.0, hitBuf, hitBuf.length);
            int deepHits = index.queryCone(targetRaH, targetDecDeg, 12.0, 11.5, hitBuf, hitBuf.length);
            assertTrue("Wide field should find bright stars", wideHits > 5);
            assertTrue("Deep zoom magnitude LoD should reveal more stars", deepHits > wideHits);

            boolean sawHipOrTyc = false;
            for (int i = 0; i < deepHits; i++) {
                String lbl = index.getStarCatalogLabel(hitBuf[i]);
                if (lbl.startsWith("HIP ") || lbl.startsWith("TYC ")) {
                    sawHipOrTyc = true;
                    break;
                }
            }
            assertTrue("Expected real HIP or TYC catalog identifiers in 500k quadtree", sawHipOrTyc);
        }

        // Physical blackbody (B-V) spectral colors & TYC query parsing
        assertTrue(SpatialStarIndex.bvToSpectralArgb(-0.25f) != SpatialStarIndex.bvToSpectralArgb(1.50f));
        assertEquals("TYC 1234-567-1", AstrometricsDatabaseHelper.extractTycPrefixIfTycQuery("TYC 1234-567-1"));
        assertEquals("TYC 1234-567", AstrometricsDatabaseHelper.extractTycPrefixIfTycQuery("1234-567"));

        // Edge-Orbiting Navigation Guide turn formatting & aligned lock transition
        assertEquals("Pluto • 124° ↘ Turn Right & Down", SkyOverlayView.formatNavigationGuidanceText("Pluto", 124.0, 0.7, -0.7));
        assertEquals("Sun • 18° ↗", SkyOverlayView.formatNavigationGuidanceText("Sun", 18.0, 0.7, 0.7));
        assertEquals("Sirius • 3.2° ALIGNED", SkyOverlayView.formatNavigationGuidanceText("Sirius", 3.2, 0.1, 0.1));

        // Wide-angle default FOV (70 deg), 0.7x..30.0x magnification (70/30 deg), natural 6.0..12.0 LoD & MAX 1 cap
        assertEquals(70.0, SkyOverlayView.DEFAULT_VERTICAL_FOV_DEG, 0.001);
        assertEquals(70.0 / 30.0, SkyOverlayView.MIN_VERTICAL_FOV_DEG, 0.001);
        assertEquals(100.0, SkyOverlayView.MAX_VERTICAL_FOV_DEG, 0.001);
        assertEquals(1, SkyOverlayView.MAX_ACTIVE_CONSTELLATIONS);
        assertEquals(30.0, SkyOverlayView.computeZoomFactor(SkyOverlayView.MIN_VERTICAL_FOV_DEG), 0.05);
        assertEquals(0.7, SkyOverlayView.computeZoomFactor(SkyOverlayView.MAX_VERTICAL_FOV_DEG), 0.01);
        assertEquals(6.0, SkyOverlayView.computeMaxVisibleMagnitude(100.0), 0.001);
        assertEquals(6.0, SkyOverlayView.computeMaxVisibleMagnitude(70.0), 0.001);
        assertEquals(6.0, SkyOverlayView.computeMaxVisibleMagnitude(70.0 / 1.4), 0.001);
        assertEquals(12.0, SkyOverlayView.computeMaxVisibleMagnitude(SkyOverlayView.MIN_VERTICAL_FOV_DEG), 0.01);
        assertTrue(SkyOverlayView.computeMaxVisibleMagnitude(14.0) > SkyOverlayView.computeMaxVisibleMagnitude(70.0));
        assertEquals(4.3, SkyOverlayView.computeMaxVisibleDsoMagnitude(70.0), 0.01);
        assertTrue(SkyOverlayView.computeMaxVisibleDsoMagnitude(SkyOverlayView.MIN_VERTICAL_FOV_DEG) >= 11.5);

        // Clean wide sky (<1.5x suppresses star & DSO text clutter) + zoom-progressive label tiers
        assertTrue(SkyOverlayView.computeMaxStarLabelMagnitude(0.7) < 0.0);
        assertTrue(SkyOverlayView.computeMaxStarLabelMagnitude(1.4) < 0.0);
        assertEquals(1.5, SkyOverlayView.computeMaxStarLabelMagnitude(1.8), 0.001);
        assertEquals(3.5, SkyOverlayView.computeMaxStarLabelMagnitude(3.5), 0.001);
        assertEquals(6.5, SkyOverlayView.computeMaxStarLabelMagnitude(8.0), 0.001);
        assertEquals(12.0, SkyOverlayView.computeMaxStarLabelMagnitude(20.0), 0.001);

        assertTrue(SkyOverlayView.computeMaxDsoLabelMagnitude(1.0) < 0.0);
        assertEquals(4.3, SkyOverlayView.computeMaxDsoLabelMagnitude(1.8), 0.001);
        assertEquals(7.0, SkyOverlayView.computeMaxDsoLabelMagnitude(3.5), 0.001);
        assertEquals(9.5, SkyOverlayView.computeMaxDsoLabelMagnitude(8.0), 0.001);
        assertEquals(12.0, SkyOverlayView.computeMaxDsoLabelMagnitude(20.0), 0.001);

        // Oversized constellation artwork clamping (e.g. Andromeda 3.27x image expansion at 0.7x)
        float maxAndSpanWide = SkyOverlayView.computeMaxAllowedArtworkSpanPx(420f, 220f, 1080, 2400, 100.0);
        assertTrue("Wide-zoom artwork span must clamp snugly to constellation lines", maxAndSpanWide <= 600f);
        float maxAndSpanZoomed = SkyOverlayView.computeMaxAllowedArtworkSpanPx(4200f, 2200f, 1080, 2400, 10.0);
        assertTrue("Deep-zoom artwork span must scale proportionally with stars", maxAndSpanZoomed > maxAndSpanWide * 5f);

        // Bundled Stellarium Western .fab datasets (88/88 art + name parity) & pre-populated SQLite DB verification
        File assetDir = quadtreeFile.getParentFile();
        assertEquals(88, countNonEmptyLines(new File(assetDir, "constellationship.fab")));
        assertEquals(88, countNonEmptyLines(new File(assetDir, "constellation_names.eng.fab")));
        assertEquals(88, countNonEmptyLines(new File(assetDir, "constellationsart.fab")));
        assertTrue(countNonEmptyLines(new File(assetDir, "star_names.fab")) >= 600);
        assertEquals("ORI", FabConstellationLoader.normalizeIauCode(" ori "));
        assertEquals("PUP", FabConstellationLoader.normalizeIauCode("Pup"));
        assertEquals("UMA", FabConstellationLoader.normalizeIauCode("UMa"));
        assertTrue(readAllText(new File(assetDir, "constellationsart.fab")).contains("Pup argonavis.png"));
        assertTrue(new File(assetDir, "constellations_art/argonavis.png").exists());
        assertEquals(Math.PI, AstronomicalConverter.raHoursToRadians(12.0), 1e-6);
        assertEquals(Math.PI / 2.0, AstronomicalConverter.decDegToRadians(90.0), 1e-6);
        File dbFile = new File(assetDir, "chronosky_astrometrics.db");
        assertTrue("Pre-populated SQLite DB must exist", dbFile.exists() && dbFile.length() > 10_000_000L);

        // Universal ConstellationArtResolver mapping verification
        assertEquals("argonavis", ConstellationArtResolver.resolveCanonicalStem("Pup"));
        assertEquals("argonavis", ConstellationArtResolver.resolveCanonicalStem("Puppis"));
        assertEquals("argonavis", ConstellationArtResolver.resolveCanonicalStem("Vela"));
        assertEquals("ophiuchus", ConstellationArtResolver.resolveCanonicalStem("Ser"));
        assertEquals("ophiuchus", ConstellationArtResolver.resolveCanonicalStem("Serpens"));
        assertEquals("horlogium", ConstellationArtResolver.resolveCanonicalStem("Horologium"));
        assertEquals("canesvenatici", ConstellationArtResolver.resolveCanonicalStem("Canes Venatici"));

        // DSO Galaxy classification & catalog purity (exact 215 verified DSOs, 0 LDN / LBN / Barnard / dn entries)
        Dso m31 = new Dso("dso_m31", "M31 (Andromeda Galaxy)", "NGC 224", "s", 0.712, 41.27, 3.4, 178.0, "Andromeda");
        assertTrue(m31.isGalaxy());
        String dsoText = readAllText(new File(assetDir, "dso.json"));
        int dsoCount = countOccurrences(dsoText, "\"dsoType\"");
        assertEquals("Expected exact 215 verified DSOs in dso.json", 215, dsoCount);
        assertFalse("Purged LDN must not exist in dso.json", dsoText.contains("\"LDN"));
        assertFalse("Purged LBN must not exist in dso.json", dsoText.contains("\"LBN"));
        assertFalse("Purged Barnard dark nebulae must not exist in dso.json", dsoText.contains("Barnard"));
        assertFalse("Purged dark nebula type dn must not exist in dso.json", dsoText.contains("\"dsoType\":\"dn\""));
        String planetsText = readAllText(new File(assetDir, "planets.json"));
        assertEquals("Expected all 12 bodies (Mercury..Neptune + 5 dwarf planets) in planets.json", 12, countOccurrences(planetsText, "\"id\""));
        assertTrue(planetsText.contains("\"Uranus\""));
        assertTrue(planetsText.contains("\"Neptune\""));
        assertTrue(planetsText.contains("\"Ceres\""));
        assertTrue(planetsText.contains("\"Pluto\""));
        assertTrue(planetsText.contains("\"Haumea\""));
        assertTrue(planetsText.contains("\"Makemake\""));
        assertTrue(planetsText.contains("\"Eris\""));
        assertTrue(planetsText.contains("#B5B0A8"));
        assertTrue(planetsText.contains("#FFF3D1"));
        assertTrue(planetsText.contains("#E2583E"));
        assertTrue(planetsText.contains("#E3B787"));
        assertTrue(planetsText.contains("#EAD39C"));
        assertTrue(planetsText.contains("#8CE0E8"));
        assertTrue(planetsText.contains("#3F6CE8"));
        assertTrue(planetsText.contains("#A8A39D"));
        assertTrue(planetsText.contains("#C9B39B"));
        assertTrue(planetsText.contains("#E6ECF5"));
        assertTrue(planetsText.contains("#C88A6B"));
        assertTrue(planetsText.contains("#DCE3EC"));

        // Unified Search Everything normalization & badge formatting
        assertEquals("32349", AstrometricsDatabaseHelper.extractHipDigitsIfNumericQuery("HIP 32349"));
        assertEquals("32349", AstrometricsDatabaseHelper.extractHipDigitsIfNumericQuery("32349"));
        assertEquals("", AstrometricsDatabaseHelper.extractHipDigitsIfNumericQuery("Alpha Cen"));
        assertEquals("48915", AstrometricsDatabaseHelper.extractHdDigitsIfHdQuery("HD 48915"));
        assertEquals("48915", AstrometricsDatabaseHelper.extractHdDigitsIfHdQuery("hd48915"));
        assertEquals("", AstrometricsDatabaseHelper.extractHdDigitsIfHdQuery("HIP 32349"));
        assertEquals("alp%cen", AstrometricsDatabaseHelper.normalizeGreekAbbreviationsForSqlLike("Alpha Cen"));
        assertEquals("bet%ori", AstrometricsDatabaseHelper.normalizeGreekAbbreviationsForSqlLike("Beta Ori"));
        assertEquals("GALAXY", QuickSearchBottomSheet.formatCategoryBadge(m31));
        assertEquals("NEBULA", QuickSearchBottomSheet.formatCategoryBadge(m42));
        Dso m45 = new Dso("dso_m45", "M45 (Pleiades)", "M45", "oc", 3.79, 24.1, 1.2, 110.0, "Pleiades");
        assertEquals("CLUSTER", QuickSearchBottomSheet.formatCategoryBadge(m45));
        assertEquals("STAR • SOL", QuickSearchBottomSheet.formatCategoryBadge(new Sun()));
    }

    private static String readAllText(File file) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    private static int countNonEmptyLines(File file) throws Exception {
        assertTrue("Expected asset file: " + file.getName(), file.exists());
        int count = 0;
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int countOccurrences(String text, String token) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(token, idx)) != -1) {
            count++;
            idx += token.length();
        }
        return count;
    }

    @Test
    public void testCanonicalRegistryAndPuppisSelection() {
        // Explicit hardcoded 88-constellation IAU bi-directional registry verification
        assertEquals(88, CanonicalIauRegistry.size());
        assertEquals("PUP", CanonicalIauRegistry.toCanonicalIau("Pup"));
        assertEquals("PUP", CanonicalIauRegistry.toCanonicalIau("PUPPIS"));
        assertEquals("PUP", CanonicalIauRegistry.toCanonicalIau("  puppis "));
        assertEquals("PUPPIS", CanonicalIauRegistry.toCanonicalFullName("Pup"));
        assertEquals("PUPPIS", CanonicalIauRegistry.toCanonicalFullName("PUP"));
        assertEquals("CAR", CanonicalIauRegistry.toCanonicalIau("Carina"));
        assertEquals("CARINA", CanonicalIauRegistry.toCanonicalFullName("Car"));
        assertEquals("VEL", CanonicalIauRegistry.toCanonicalIau("Vela"));
        assertEquals("VELA", CanonicalIauRegistry.toCanonicalFullName("vel"));
        assertEquals("CMA", CanonicalIauRegistry.toCanonicalIau("Canis Major"));
        assertEquals("ORI", CanonicalIauRegistry.toCanonicalIau("Orion"));

        // Replicate boundary-sharing geometry where Carina (index 0) precedes Puppis (index 1)
        // and both share Naos (HIP 39429: RA 8.0596h, Dec -40.003 deg)
        Constellation carina = new Constellation(
                "CAR", "Carina", "CAR", "The Keel",
                8.698, -63.168, 2.0, "",
                Arrays.asList(
                        new Constellation.Node("39429", 8.0596, -40.003), // Naos (shared vertex)
                        new Constellation.Node("45238", 9.2200, -69.717), // Miaplacidus
                        new Constellation.Node("30438", 6.3992, -52.696)  // Canopus
                ),
                Arrays.asList(
                        new Constellation.Edge(0, 1),
                        new Constellation.Edge(1, 2)
                ),
                null
        );
        Constellation puppis = new Constellation(
                "PUP", "Puppis", "PUP", "The Stern",
                7.4629, -37.6327, 2.2, "",
                Arrays.asList(
                        new Constellation.Node("39429", 8.0596, -40.003), // Naos (shared vertex)
                        new Constellation.Node("39757", 8.1256, -24.304), // Rho Puppis
                        new Constellation.Node("38146", 7.8214, -24.860), // Xi Puppis
                        new Constellation.Node("35264", 7.2856, -37.097)  // Pi Puppis
                ),
                Arrays.asList(
                        new Constellation.Edge(0, 1),
                        new Constellation.Edge(1, 2),
                        new Constellation.Edge(2, 3),
                        new Constellation.Edge(3, 0)
                ),
                null
        );

        long transitMillis = Instant.parse("2026-01-15T00:00:00Z").toEpochMilli();
        for (int h = 0; h < 24; h++) {
            long candidate = transitMillis + h * 3_600_000L;
            carina.updateHorizontalCoordinates(-38.0, 0.0, 0.0, candidate);
            puppis.updateHorizontalCoordinates(-38.0, 0.0, 0.0, candidate);
            if (carina.getElevationDeg() > 20.0 && puppis.getElevationDeg() > 20.0) {
                transitMillis = candidate;
                break;
            }
        }

        List<Constellation> list = Arrays.asList(carina, puppis);
        Constellation.Node naosInPuppis = puppis.getNodes().get(0);

        // At shared boundary star Naos, centroid tie-breaker must award focus to Puppis (1), not Carina (0)
        int atNaos = SkyOverlayView.computeClosestConstellationIndex(
                list, naosInPuppis.getAzimuthDeg(), naosInPuppis.getElevationDeg(), 16.0, true, null
        );
        assertEquals("Puppis must win focus at shared Naos vertex", 1, atNaos);

        // Inside Puppis (center), Puppis must win focus cleanly
        int atPuppisCenter = SkyOverlayView.computeClosestConstellationIndex(
                list, puppis.getAzimuthDeg(), puppis.getElevationDeg(), 16.0, true, null
        );
        assertEquals("Puppis must win focus at Puppis center", 1, atPuppisCenter);

        // At Carina's centroid, Carina must still win cleanly
        int atCarinaCenter = SkyOverlayView.computeClosestConstellationIndex(
                list, carina.getAzimuthDeg(), carina.getElevationDeg(), 16.0, true, null
        );
        assertEquals("Carina must win focus at Carina center", 0, atCarinaCenter);

        // From High Arctic (lat = +89 deg), both Carina and Puppis lie completely below 0.0 deg horizon:
        // Visible Only mode must suppress selection (-1), whereas All-Sky X-Ray mode selects cleanly.
        carina.updateHorizontalCoordinates(89.0, 0.0, 0.0, transitMillis);
        puppis.updateHorizontalCoordinates(89.0, 0.0, 0.0, transitMillis);
        assertTrue(carina.getElevationDeg() < 0.0 && puppis.getElevationDeg() < 0.0);
        int suppressedVisibleOnly = SkyOverlayView.computeClosestConstellationIndex(
                list, carina.getAzimuthDeg(), carina.getElevationDeg(), 16.0, true, null
        );
        assertEquals("All-below-horizon constellation must be suppressed in Visible Only", -1, suppressedVisibleOnly);
        int visibleInXray = SkyOverlayView.computeClosestConstellationIndex(
                list, carina.getAzimuthDeg(), carina.getElevationDeg(), 16.0, false, null
        );
        assertEquals("All-Sky X-Ray must still allow below-horizon constellation focus", 0, visibleInXray);
    }

    @Test
    public void testSolarSystem10BodiesClampedElevationAndInstantSearch() throws Exception {
        long utcMillis = Instant.parse("2026-12-03T18:30:00Z").toEpochMilli();
        List<com.kthrn2k08s.chronosky.domain.CelestialBody> solar = SolarSystemCalculator.createAllSolarSystemBodies(
                SolarSystemCalculator.DEFAULT_FALLBACK_LAT_DEG,
                SolarSystemCalculator.DEFAULT_FALLBACK_LON_DEG,
                10.0,
                utcMillis
        );
        assertEquals("Expected 14 sky Solar System bodies (Sun, Moon, Mercury..Neptune + 5 dwarf planets)", 14, solar.size());

        boolean sawSun = false;
        boolean sawMoon = false;
        boolean sawCeres = false;
        boolean sawPluto = false;
        boolean sawHaumea = false;
        boolean sawMakemake = false;
        boolean sawEris = false;
        for (com.kthrn2k08s.chronosky.domain.CelestialBody b : solar) {
            assertTrue("Azimuth out of range for " + b.getName(), b.getAzimuthDeg() >= 0.0 && b.getAzimuthDeg() < 360.0);
            assertTrue("Elevation out of range for " + b.getName(), b.getElevationDeg() >= -90.0 && b.getElevationDeg() <= 90.0);
            if (b instanceof Sun) {
                sawSun = true;
            } else if (b instanceof Moon) {
                sawMoon = true;
                Moon m = (Moon) b;
                assertFalse("Moon phase name must not be empty", m.getPhaseName().trim().isEmpty());
                assertTrue(m.getIlluminationPercent() >= 0.0 && m.getIlluminationPercent() <= 100.0);
            } else if ("planet_ceres".equals(b.getId())) {
                sawCeres = true;
                assertEquals("#A8A39D", ((Planet) b).getColorHex());
            } else if ("planet_pluto".equals(b.getId())) {
                sawPluto = true;
                assertEquals("#C9B39B", ((Planet) b).getColorHex());
                assertTrue("Pluto apparent mag should be realistic ~13-16", b.getMagnitude() > 12.0 && b.getMagnitude() < 16.5);
            } else if ("planet_haumea".equals(b.getId())) {
                sawHaumea = true;
                assertEquals("#E6ECF5", ((Planet) b).getColorHex());
            } else if ("planet_makemake".equals(b.getId())) {
                sawMakemake = true;
                assertEquals("#C88A6B", ((Planet) b).getColorHex());
            } else if ("planet_eris".equals(b.getId())) {
                sawEris = true;
                assertEquals("#DCE3EC", ((Planet) b).getColorHex());
            }
        }
        assertTrue(sawSun && sawMoon && sawCeres && sawPluto && sawHaumea && sawMakemake && sawEris);

        // Exact 3-anchor texture coordinate grid scaling (Andromeda 1024px on 512px .fab grid vs 1:1 512px/256px/128px)
        assertEquals(2.0f, ConstellationArtResolver.computeAnchorTextureScale(1024, 428f, 1024), 0.001f);
        assertEquals(1.0f, ConstellationArtResolver.computeAnchorTextureScale(512, 477f, 512), 0.001f);
        assertEquals(1.0f, ConstellationArtResolver.computeAnchorTextureScale(256, 249f, 256), 0.001f);

        // OrientationFilter elevation telemetry must stay strictly clamped inside [-90, +90]
        float[] uprightNorth = {1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f};
        float[] zenith = {1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, -1f};
        float[] nadir = {1f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 1f};
        float[] steepDown22 = {1f, 0f, 0f, 0f, 0.927f, 0.375f, 0f, -0.375f, 0.927f};

        assertEquals(0f, com.kthrn2k08s.chronosky.sensor.OrientationFilter.computeCameraElevationDeg(uprightNorth), 0.1f);
        assertEquals(90f, com.kthrn2k08s.chronosky.sensor.OrientationFilter.computeCameraElevationDeg(zenith), 0.1f);
        assertEquals(-90f, com.kthrn2k08s.chronosky.sensor.OrientationFilter.computeCameraElevationDeg(nadir), 0.1f);
        float tiltedEl = com.kthrn2k08s.chronosky.sensor.OrientationFilter.computeCameraElevationDeg(steepDown22);
        assertTrue("Elevation must strictly stay in [-90, +90], got " + tiltedEl, tiltedEl >= -90f && tiltedEl <= 90f);

        // Unified search must return Moon, Sun, and Pluto in <5ms even with an empty catalog
        List<com.kthrn2k08s.chronosky.domain.CelestialBody> moonHits = QuickSearchBottomSheet.filterInMemoryCatalog(
                java.util.Collections.emptyList(), "moon", 13.04, 80.05, 10.0, utcMillis
        );
        assertFalse("Searching 'moon' must never return 0 results", moonHits.isEmpty());
        assertEquals("moon_luna", moonHits.get(0).getId());

        List<com.kthrn2k08s.chronosky.domain.CelestialBody> sunHits = QuickSearchBottomSheet.filterInMemoryCatalog(
                java.util.Collections.emptyList(), "sun", 13.04, 80.05, 10.0, utcMillis
        );
        assertFalse("Searching 'sun' must never return 0 results", sunHits.isEmpty());
        assertEquals("sun_sol", sunHits.get(0).getId());

        List<com.kthrn2k08s.chronosky.domain.CelestialBody> plutoHits = QuickSearchBottomSheet.filterInMemoryCatalog(
                java.util.Collections.emptyList(), "pluto", 13.04, 80.05, 10.0, utcMillis
        );
        assertFalse("Searching 'pluto' must never return 0 results", plutoHits.isEmpty());
        assertEquals("planet_pluto", plutoHits.get(0).getId());

        List<com.kthrn2k08s.chronosky.domain.CelestialBody> dwarfHits = QuickSearchBottomSheet.filterInMemoryCatalog(
                java.util.Collections.emptyList(), "dwarf", 13.04, 80.05, 10.0, utcMillis
        );
        assertEquals("Searching 'dwarf' must return all 5 IAU dwarf planets", 5, dwarfHits.size());
        assertFalse(QuickSearchBottomSheet.filterInMemoryCatalog(java.util.Collections.emptyList(), "ceres", 13.04, 80.05, 10.0, utcMillis).isEmpty());
        assertFalse(QuickSearchBottomSheet.filterInMemoryCatalog(java.util.Collections.emptyList(), "haumea", 13.04, 80.05, 10.0, utcMillis).isEmpty());
        assertFalse(QuickSearchBottomSheet.filterInMemoryCatalog(java.util.Collections.emptyList(), "makemake", 13.04, 80.05, 10.0, utcMillis).isEmpty());
        assertFalse(QuickSearchBottomSheet.filterInMemoryCatalog(java.util.Collections.emptyList(), "eris", 13.04, 80.05, 10.0, utcMillis).isEmpty());

        // Version 3.0.0 check
        File gradleFile = new File("build.gradle.kts");
        if (!gradleFile.exists() || !readAllText(gradleFile).contains("versionName")) {
            gradleFile = new File("app/build.gradle.kts");
        }
        String gradleText = readAllText(gradleFile);
        assertTrue("Expected versionCode = 3", gradleText.contains("versionCode = 3"));
        assertTrue("Expected versionName = \"3.0.0\"", gradleText.contains("versionName = \"3.0.0\""));
    }
}
