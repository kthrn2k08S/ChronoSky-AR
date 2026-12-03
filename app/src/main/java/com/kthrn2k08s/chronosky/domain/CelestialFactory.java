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
import java.util.List;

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
        AssetManager assets = context.getAssets();
        List<CelestialBody> catalog = new ArrayList<>(14000);
        catalog.addAll(loadConstellations(assets));
        catalog.addAll(loadStars(assets));
        catalog.addAll(loadDsos(assets));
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

    public static List<Constellation> loadConstellations(AssetManager assets) throws IOException {
        List<Constellation> constellations = new ArrayList<>(88);
        try (InputStream is = assets.open(CONSTELLATIONS_WESTERN_ASSET);
             JsonReader reader = new JsonReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            reader.beginArray();
            while (reader.hasNext()) {
                String id = "";
                String iau = "";
                String name = "";
                String englishName = "";
                double raHours = 0;
                double decDeg = 0;
                double magnitude = 2.0;
                String mythology = "";
                List<Constellation.Node> nodes = new ArrayList<>();
                List<Constellation.Edge> edges = new ArrayList<>();
                ConstellationArt artwork = null;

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
                        case "iau":
                            iau = reader.nextString();
                            break;
                        case "name":
                            name = reader.nextString();
                            break;
                        case "englishName":
                            englishName = reader.nextString();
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
                        case "mythology":
                            mythology = reader.nextString();
                            break;
                        case "nodes":
                            reader.beginArray();
                            while (reader.hasNext()) {
                                int hip = 0;
                                double nRa = 0;
                                double nDec = 0;
                                reader.beginObject();
                                while (reader.hasNext()) {
                                    String nk = reader.nextName();
                                    switch (nk) {
                                        case "hip":
                                            hip = reader.nextInt();
                                            break;
                                        case "raHours":
                                            nRa = reader.nextDouble();
                                            break;
                                        case "decDeg":
                                            nDec = reader.nextDouble();
                                            break;
                                        default:
                                            reader.skipValue();
                                            break;
                                    }
                                }
                                reader.endObject();
                                nodes.add(new Constellation.Node("hip_" + hip, nRa, nDec));
                            }
                            reader.endArray();
                            break;
                        case "edges":
                            reader.beginArray();
                            while (reader.hasNext()) {
                                reader.beginArray();
                                int fromIdx = reader.nextInt();
                                int toIdx = reader.nextInt();
                                reader.endArray();
                                edges.add(new Constellation.Edge(fromIdx, toIdx));
                            }
                            reader.endArray();
                            break;
                        case "image":
                            artwork = readConstellationImage(reader);
                            break;
                        default:
                            reader.skipValue();
                            break;
                    }
                }
                reader.endObject();

                constellations.add(new Constellation(
                        id, name, iau, englishName, raHours, decDeg,
                        magnitude, mythology, nodes, edges, artwork
                ));
            }
            reader.endArray();
        }
        return constellations;
    }

    private static ConstellationArt readConstellationImage(JsonReader reader) throws IOException {
        String file = "";
        int width = 512;
        int height = 512;
        List<ConstellationArt.Anchor> anchors = new ArrayList<>(3);

        reader.beginObject();
        while (reader.hasNext()) {
            String key = reader.nextName();
            switch (key) {
                case "file":
                    file = reader.nextString();
                    break;
                case "width":
                    width = reader.nextInt();
                    break;
                case "height":
                    height = reader.nextInt();
                    break;
                case "anchors":
                    reader.beginArray();
                    while (reader.hasNext()) {
                        int hip = 0;
                        float imgX = 0;
                        float imgY = 0;
                        double ra = 0;
                        double dec = 0;
                        reader.beginObject();
                        while (reader.hasNext()) {
                            String ak = reader.nextName();
                            switch (ak) {
                                case "hip":
                                    hip = reader.nextInt();
                                    break;
                                case "imageX":
                                    imgX = (float) reader.nextDouble();
                                    break;
                                case "imageY":
                                    imgY = (float) reader.nextDouble();
                                    break;
                                case "raHours":
                                    ra = reader.nextDouble();
                                    break;
                                case "decDeg":
                                    dec = reader.nextDouble();
                                    break;
                                default:
                                    reader.skipValue();
                                    break;
                            }
                        }
                        reader.endObject();
                        anchors.add(new ConstellationArt.Anchor(hip, imgX, imgY, ra, dec));
                    }
                    reader.endArray();
                    break;
                default:
                    reader.skipValue();
                    break;
            }
        }
        reader.endObject();

        if (file.isEmpty() || anchors.size() != 3) {
            return null;
        }
        return new ConstellationArt(
                file, width, height, anchors.get(0), anchors.get(1), anchors.get(2)
        );
    }

    public static List<Dso> loadDsos(AssetManager assets) throws IOException {
        List<Dso> dsos = new ArrayList<>(3500);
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
                if (!id.isEmpty()) {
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
