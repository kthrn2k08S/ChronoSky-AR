package com.kthrn2k08s.chronosky.domain;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.JsonReader;
import android.util.JsonToken;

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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Factory responsible for streaming and parsing all offline JSON celestial catalogs
 * (9,400+ stars, 88 constellations, 88 vector art silhouettes, planets, and TLE satellites).
 * Zero external network calls or API keys are used.
 */
public final class CelestialFactory {

    private static final String STARS_ASSET = "stars.json";
    private static final String CONSTELLATIONS_ASSET = "constellations.json";
    private static final String CONSTELLATION_ART_ASSET = "constellation_art.json";
    private static final String SATELLITES_ASSET = "satellites.json";
    private static final String PLANETS_ASSET = "planets.json";

    private CelestialFactory() {
    }

    public static List<CelestialBody> loadAllCatalogs(Context context) throws IOException, JSONException {
        AssetManager assets = context.getAssets();
        List<CelestialBody> catalog = new ArrayList<>(10000);
        Map<String, ConstellationArt> artMap = loadConstellationArt(assets);
        catalog.addAll(loadConstellations(assets, artMap));
        catalog.addAll(loadStars(assets));
        catalog.addAll(loadPlanets(assets));
        catalog.addAll(loadSatellites(assets));
        catalog.add(new Sun());
        catalog.add(new Moon());
        return catalog;
    }

    public static List<Star> loadStars(AssetManager assets) throws IOException {
        List<Star> stars = new ArrayList<>(9500);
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

    public static Map<String, ConstellationArt> loadConstellationArt(AssetManager assets) throws IOException {
        Map<String, ConstellationArt> map = new HashMap<>(96);
        try (InputStream is = assets.open(CONSTELLATION_ART_ASSET);
             JsonReader reader = new JsonReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            reader.beginArray();
            while (reader.hasNext()) {
                String abbr = "";
                double a1Ra = 0, a1Dec = 0, a2Ra = 0, a2Dec = 0;
                float l1x = 0, l1y = 0, l2x = 100, l2y = 100;
                String svgPath = "";

                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    switch (key) {
                        case "abbreviation":
                            abbr = reader.nextString();
                            break;
                        case "anchorStar1":
                            reader.beginArray();
                            a1Ra = reader.nextDouble();
                            a1Dec = reader.nextDouble();
                            reader.endArray();
                            break;
                        case "anchorStar2":
                            reader.beginArray();
                            a2Ra = reader.nextDouble();
                            a2Dec = reader.nextDouble();
                            reader.endArray();
                            break;
                        case "anchorLocal1":
                            reader.beginArray();
                            l1x = (float) reader.nextDouble();
                            l1y = (float) reader.nextDouble();
                            reader.endArray();
                            break;
                        case "anchorLocal2":
                            reader.beginArray();
                            l2x = (float) reader.nextDouble();
                            l2y = (float) reader.nextDouble();
                            reader.endArray();
                            break;
                        case "svgPath":
                            svgPath = reader.nextString();
                            break;
                        default:
                            reader.skipValue();
                            break;
                    }
                }
                reader.endObject();

                if (!abbr.isEmpty() && !svgPath.isEmpty()) {
                    map.put(abbr, new ConstellationArt(
                            abbr, a1Ra, a1Dec, a2Ra, a2Dec, l1x, l1y, l2x, l2y, svgPath
                    ));
                }
            }
            reader.endArray();
        }
        return map;
    }

    public static List<Constellation> loadConstellations(
            AssetManager assets,
            Map<String, ConstellationArt> artMap
    ) throws IOException, JSONException {
        JSONArray array = new JSONArray(readAssetText(assets, CONSTELLATIONS_ASSET));
        List<Constellation> constellations = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.getJSONObject(i);
            JSONArray nodesJson = obj.getJSONArray("nodes");
            List<Constellation.Node> nodes = new ArrayList<>(nodesJson.length());
            Map<String, Integer> nodeIndexMap = new HashMap<>();

            for (int j = 0; j < nodesJson.length(); j++) {
                JSONObject n = nodesJson.getJSONObject(j);
                String nodeId = n.getString("id");
                nodeIndexMap.put(nodeId, j);
                nodes.add(new Constellation.Node(
                        nodeId,
                        n.getDouble("raHours"),
                        n.getDouble("decDeg")
                ));
            }

            JSONArray edgesJson = obj.getJSONArray("edges");
            List<Constellation.Edge> edges = new ArrayList<>(edgesJson.length());
            for (int j = 0; j < edgesJson.length(); j++) {
                JSONArray pair = edgesJson.getJSONArray(j);
                Object first = pair.get(0);
                Object second = pair.get(1);
                Integer fromIdx = first instanceof Number ? ((Number) first).intValue() : nodeIndexMap.get(first.toString());
                Integer toIdx = second instanceof Number ? ((Number) second).intValue() : nodeIndexMap.get(second.toString());
                if (fromIdx != null && toIdx != null && fromIdx < nodes.size() && toIdx < nodes.size()) {
                    edges.add(new Constellation.Edge(fromIdx, toIdx));
                }
            }

            List<Constellation.Node> boundary = new ArrayList<>();
            if (obj.has("boundary")) {
                JSONArray boundaryJson = obj.getJSONArray("boundary");
                for (int j = 0; j < boundaryJson.length(); j++) {
                    JSONArray pt = boundaryJson.getJSONArray(j);
                    boundary.add(new Constellation.Node("b_" + j, pt.getDouble(0), pt.getDouble(1)));
                }
            }

            String abbr = obj.getString("abbreviation");
            constellations.add(new Constellation(
                    obj.getString("id"),
                    obj.getString("name"),
                    abbr,
                    obj.getDouble("raHours"),
                    obj.getDouble("decDeg"),
                    obj.getDouble("magnitude"),
                    obj.getString("mythology"),
                    nodes,
                    edges,
                    boundary,
                    artMap.get(abbr)
            ));
        }
        return constellations;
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
