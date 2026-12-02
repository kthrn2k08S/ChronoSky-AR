package com.kthrn2k08s.chronosky.domain;

import android.content.Context;
import android.content.res.AssetManager;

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
 * Factory responsible for loading and parsing all celestial catalogs from local JSON assets.
 * Zero external network calls or API keys are used.
 */
public final class CelestialFactory {

    private static final String STARS_ASSET = "stars.json";
    private static final String CONSTELLATIONS_ASSET = "constellations.json";
    private static final String SATELLITES_ASSET = "satellites.json";
    private static final String PLANETS_ASSET = "planets.json";

    private CelestialFactory() {
    }

    public static List<CelestialBody> loadAllCatalogs(Context context) throws IOException, JSONException {
        AssetManager assets = context.getAssets();
        List<CelestialBody> catalog = new ArrayList<>();
        catalog.addAll(loadConstellations(assets));
        catalog.addAll(loadStars(assets));
        catalog.addAll(loadPlanets(assets));
        catalog.addAll(loadSatellites(assets));
        return catalog;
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

    public static List<Star> loadStars(AssetManager assets) throws IOException, JSONException {
        JSONArray array = new JSONArray(readAssetText(assets, STARS_ASSET));
        List<Star> stars = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.getJSONObject(i);
            stars.add(new Star(
                    obj.getString("id"),
                    obj.getString("name"),
                    obj.getString("designation"),
                    obj.getDouble("raHours"),
                    obj.getDouble("decDeg"),
                    obj.getDouble("magnitude"),
                    obj.getString("spectralType"),
                    obj.getDouble("distanceLightYears"),
                    obj.getString("constellation"),
                    obj.getString("description")
            ));
        }
        return stars;
    }

    public static List<Constellation> loadConstellations(AssetManager assets) throws IOException, JSONException {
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
                Integer fromIdx = nodeIndexMap.get(pair.getString(0));
                Integer toIdx = nodeIndexMap.get(pair.getString(1));
                if (fromIdx != null && toIdx != null) {
                    edges.add(new Constellation.Edge(fromIdx, toIdx));
                }
            }

            constellations.add(new Constellation(
                    obj.getString("id"),
                    obj.getString("name"),
                    obj.getString("abbreviation"),
                    obj.getDouble("raHours"),
                    obj.getDouble("decDeg"),
                    obj.getDouble("magnitude"),
                    obj.getString("mythology"),
                    nodes,
                    edges
            ));
        }
        return constellations;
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
