package com.kthrn2k08s.chronosky.domain;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.JsonReader;
import android.util.JsonToken;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Factory responsible for streaming and parsing all offline JSON celestial catalogs
 * (9,400+ stars, 88 Stellarium Western constellations with 3-point HIP PNG anchors,
 * planets, and TLE satellites). Zero external API keys or network calls are used.
 */
public final class CelestialFactory {

    private static final String STARS_ASSET = "stars.json";
    private static final String DSO_ASSET = "dso.json";
    private static final String CONSTELLATIONS_WESTERN_ASSET = "constellations_western.json";
    private static final String SATELLITES_ASSET = "satellites.json";
    private static final String PLANETS_ASSET = "planets.json";

    private CelestialFactory() {
    }

    public static List<CelestialBody> loadAllCatalogs(Context context) throws IOException, JSONException {
        List<CelestialBody> catalog = new ArrayList<>(10500);
        catalog.addAll(loadTier1LandmarkCatalog(context));
        catalog.addAll(loadTier2DeepCatalog(context));
        return catalog;
    }

    /**
     * Ultra-fast Tier-1a startup loader (<40ms): loads Solar System bodies, Satellites,
     * and bright landmark stars (mag <= 3.5) with zero .fab or SQLite blocking.
     */
    public static List<CelestialBody> loadInstantLaunchCatalog(Context context) throws IOException, JSONException {
        AssetManager assets = context.getAssets();
        List<Star> brightStars = loadStars(assets, 3.5, Collections.emptySet());
        List<CelestialBody> instant = new ArrayList<>(brightStars.size() + 24);
        instant.addAll(brightStars);
        instant.addAll(loadPlanets(assets));
        instant.addAll(loadSatellites(assets));
        instant.add(new Sun());
        instant.add(new Moon());
        return instant;
    }

    /**
     * Tier-1b constellation & anchor loader: resolves all 88 IAU constellations from Stellarium
     * .fab files and returns the constellations plus faint (mag > 3.5) anchor HIP stars.
     */
    public static List<CelestialBody> loadConstellationsAndAnchors(Context context) throws IOException {
        AssetManager assets = context.getAssets();
        Set<Integer> requiredAnchorHips = FabConstellationLoader.collectAllAnchorHipIds(assets);
        List<Star> starsWithAnchors = loadStars(assets, 3.5, requiredAnchorHips);

        Map<Integer, double[]> hipCoords = new HashMap<>(starsWithAnchors.size());
        List<Star> faintAnchors = new ArrayList<>(starsWithAnchors.size());
        for (int i = 0; i < starsWithAnchors.size(); i++) {
            Star s = starsWithAnchors.get(i);
            if (s.getHipId() > 0) {
                hipCoords.put(s.getHipId(), new double[]{s.getRaHours(), s.getDecDeg()});
            }
            if (s.getMagnitude() > 3.5) {
                faintAnchors.add(s);
            }
        }

        List<Constellation> constellations = FabConstellationLoader.loadConstellationsFromFab(assets, hipCoords);
        List<CelestialBody> result = new ArrayList<>(constellations.size() + faintAnchors.size());
        result.addAll(constellations);
        result.addAll(faintAnchors);
        return result;
    }

    /**
     * Tier-1 startup loader: loads Solar System bodies, Satellites, bright landmark stars (mag <= 3.5),
     * AND force-includes all ~691 constellation HIP anchor stars so every constellation line and artwork
     * anchor resolves deterministically on frame 1 (<500ms cold start).
     */
    public static List<CelestialBody> loadTier1LandmarkCatalog(Context context) throws IOException, JSONException {
        AssetManager assets = context.getAssets();
        Set<Integer> requiredAnchorHips = FabConstellationLoader.collectAllAnchorHipIds(assets);
        List<Star> tier1Stars = loadStars(assets, 3.5, requiredAnchorHips);

        Map<Integer, double[]> hipCoords = new HashMap<>(tier1Stars.size());
        for (int i = 0; i < tier1Stars.size(); i++) {
            Star s = tier1Stars.get(i);
            if (s.getHipId() > 0) {
                hipCoords.put(s.getHipId(), new double[]{s.getRaHours(), s.getDecDeg()});
            }
        }

        List<Constellation> constellations = FabConstellationLoader.loadConstellationsFromFab(assets, hipCoords);
        List<CelestialBody> tier1 = new ArrayList<>(constellations.size() + tier1Stars.size() + 32);
        tier1.addAll(constellations);
        tier1.addAll(tier1Stars);
        tier1.addAll(loadPlanets(assets));
        tier1.addAll(loadSatellites(assets));
        tier1.add(new Sun());
        tier1.add(new Moon());
        return tier1;
    }

    /**
     * Tier-2 asynchronous loader: streams remaining catalog stars (mag > 3.5 not already loaded
     * as constellation anchors) and purified DSOs.
     */
    public static List<CelestialBody> loadTier2DeepCatalog(Context context) throws IOException {
        AssetManager assets = context.getAssets();
        Set<Integer> anchorHips = FabConstellationLoader.collectAllAnchorHipIds(assets);
        List<Star> allStars = loadStars(assets, 99.0, Collections.emptySet());
        List<CelestialBody> tier2 = new ArrayList<>(allStars.size() + 300);
        for (int i = 0; i < allStars.size(); i++) {
            Star s = allStars.get(i);
            if (s.getMagnitude() > 3.5 && !anchorHips.contains(s.getHipId())) {
                tier2.add(s);
            }
        }
        tier2.addAll(loadDsos(assets));
        return tier2;
    }

    public static List<Star> loadStars(AssetManager assets) throws IOException {
        return loadStars(assets, 99.0, Collections.emptySet());
    }

    public static List<Star> loadStars(
            AssetManager assets,
            double maxMagnitudeCutoff,
            Set<Integer> forceIncludeHips
    ) throws IOException {
        boolean unlimited = maxMagnitudeCutoff >= 90.0;
        List<Star> stars = new ArrayList<>(unlimited ? 9500 : 850);
        Set<Integer> remainingRequired = forceIncludeHips != null && !forceIncludeHips.isEmpty()
                ? new java.util.HashSet<>(forceIncludeHips)
                : Collections.emptySet();
        try (InputStream is = assets.open(STARS_ASSET);
             JsonReader reader = new JsonReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            reader.beginArray();
            while (reader.hasNext()) {
                String id = "";
                int hipId = 0;
                String name = "";
                String properName = "";
                String designation = "";
                double raHours = 0;
                double decDeg = 0;
                double magnitude = 6.0;
                String spectralClass = "A";
                double distanceLy = 0.0;
                String constellation = "";
                String description = "";

                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (reader.peek() == JsonToken.NULL) {
                        reader.skipValue();
                        continue;
                    }
                    switch (key) {
                        case "id":
                            id = reader.nextString();
                            break;
                        case "hipId":
                            hipId = reader.nextInt();
                            break;
                        case "name":
                            name = reader.nextString();
                            break;
                        case "properName":
                            properName = reader.nextString();
                            break;
                        case "designation":
                            designation = reader.nextString();
                            break;
                        case "raHours":
                            raHours = reader.nextDouble();
                            break;
                        case "decDeg":
                            decDeg = reader.nextDouble();
                            break;
                        case "magnitude":
                            magnitude = reader.nextDouble();
                            break;
                        case "spectralClass":
                        case "spectralType":
                            spectralClass = reader.nextString();
                            break;
                        case "distanceLightYears":
                            distanceLy = reader.nextDouble();
                            break;
                        case "constellation":
                            constellation = reader.nextString();
                            break;
                        case "description":
                            description = reader.nextString();
                            break;
                        default:
                            reader.skipValue();
                            break;
                    }
                }
                reader.endObject();

                boolean forceInclude = !remainingRequired.isEmpty() && remainingRequired.remove(hipId);
                if (magnitude > maxMagnitudeCutoff && !forceInclude) {
                    if (remainingRequired.isEmpty()) {
                        // Safe early exit once bright tier & all required constellation HIP anchors are collected
                        break;
                    }
                    continue;
                }
                if (description.isEmpty()) {
                    description = "Catalog star " + designation + " in " + constellation
                            + " (Spectral class " + spectralClass + ").";
                }
                stars.add(new Star(
                        id, hipId, name, properName, designation,
                        raHours, decDeg, magnitude, spectralClass,
                        distanceLy, constellation, description
                ));
            }
            reader.endArray();
        }
        return stars;
    }

    public static List<Constellation> loadConstellations(AssetManager assets) throws IOException {
        return FabConstellationLoader.loadConstellationsFromFab(assets, Collections.emptyMap());
    }

    private static boolean isPurgedUnstructuredDso(String name, String designation, String dsoType) {
        if ("dn".equalsIgnoreCase(dsoType)) {
            return true;
        }
        String upperName = name != null ? name.toUpperCase(java.util.Locale.US) : "";
        String upperDesig = designation != null ? designation.toUpperCase(java.util.Locale.US) : "";
        return upperName.startsWith("LDN") || upperDesig.startsWith("LDN")
                || upperName.startsWith("LBN") || upperDesig.startsWith("LBN")
                || upperName.startsWith("BARNARD") || upperDesig.startsWith("BARNARD")
                || upperName.matches("^B\\s*\\d+.*") || upperDesig.matches("^B\\s*\\d+.*");
    }

    public static List<Dso> loadDsos(AssetManager assets) throws IOException {
        List<Dso> dsos = new ArrayList<>(250);
        try (InputStream is = assets.open(DSO_ASSET);
             JsonReader reader = new JsonReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            reader.beginArray();
            while (reader.hasNext()) {
                String id = "";
                String name = "";
                String designation = "";
                String dsoType = "dso";
                double raHours = 0.0;
                double decDeg = 0.0;
                double magnitude = 9.5;
                double sizeArcmin = 10.0;
                String description = "";

                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (reader.peek() == JsonToken.NULL) {
                        reader.skipValue();
                        continue;
                    }
                    switch (key) {
                        case "id":
                            id = reader.nextString();
                            break;
                        case "name":
                            name = reader.nextString();
                            break;
                        case "designation":
                            designation = reader.nextString();
                            break;
                        case "dsoType":
                            dsoType = reader.nextString();
                            break;
                        case "raHours":
                            raHours = reader.nextDouble();
                            break;
                        case "decDeg":
                            decDeg = reader.nextDouble();
                            break;
                        case "magnitude":
                            magnitude = reader.nextDouble();
                            break;
                        case "sizeArcmin":
                            sizeArcmin = reader.nextDouble();
                            break;
                        case "description":
                            description = reader.nextString();
                            break;
                        default:
                            reader.skipValue();
                            break;
                    }
                }
                reader.endObject();
                if (!id.isEmpty() && !isPurgedUnstructuredDso(name, designation, dsoType)) {
                    dsos.add(new Dso(id, name, designation, dsoType, raHours, decDeg, magnitude, sizeArcmin, description));
                }
            }
            reader.endArray();
        }
        return dsos;
    }

    public static List<Planet> loadPlanets(AssetManager assets) throws IOException, JSONException {
        JSONArray array = new JSONArray(readAssetText(assets, PLANETS_ASSET));
        List<Planet> planets = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.getJSONObject(i);
            planets.add(new Planet(
                    obj.getString("id"),
                    obj.getString("name"),
                    obj.getDouble("magnitude"),
                    obj.getString("colorHex"),
                    obj.getInt("diameterKm"),
                    obj.optDouble("orbitalPeriodDays", 365.25),
                    obj.optInt("moonsCount", 0),
                    obj.optInt("meanTempC", 0),
                    obj.getDouble("semiMajorAxisAu"),
                    obj.getDouble("eccentricity"),
                    obj.getDouble("inclinationDeg"),
                    obj.getDouble("ascendingNodeDeg"),
                    obj.getDouble("argPerihelionDeg"),
                    obj.getDouble("meanAnomalyAtJ2000Deg"),
                    obj.getDouble("meanMotionDegPerDay"),
                    obj.getString("description")
            ));
        }
        return planets;
    }

    public static List<Satellite> loadSatellites(AssetManager assets) throws IOException, JSONException {
        JSONArray array = new JSONArray(readAssetText(assets, SATELLITES_ASSET));
        List<Satellite> satellites = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.getJSONObject(i);
            if (obj.has("tleLine1") && obj.has("tleLine2")) {
                satellites.add(Satellite.fromTle(
                        obj.getString("id"),
                        obj.getString("name"),
                        obj.getInt("noradId"),
                        obj.getString("category"),
                        obj.getString("agency"),
                        obj.getDouble("magnitude"),
                        obj.getString("tleLine1"),
                        obj.getString("tleLine2"),
                        obj.getString("description")
                ));
            } else {
                long epochMillis = Instant.parse(obj.getString("epochUtc")).toEpochMilli();
                satellites.add(new Satellite(
                        obj.getString("id"),
                        obj.getString("name"),
                        obj.getInt("noradId"),
                        obj.getString("category"),
                        obj.getString("agency"),
                        obj.getDouble("magnitude"),
                        epochMillis,
                        obj.getDouble("inclinationDeg"),
                        obj.getDouble("raanDeg"),
                        obj.getDouble("eccentricity"),
                        obj.getDouble("argPerigeeDeg"),
                        obj.getDouble("meanAnomalyDeg"),
                        obj.getDouble("meanMotionRevPerDay"),
                        obj.getString("description")
                ));
            }
        }
        return satellites;
    }

    private static String readAssetText(AssetManager assets, String fileName) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (InputStream is = assets.open(fileName);
             BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }
}
