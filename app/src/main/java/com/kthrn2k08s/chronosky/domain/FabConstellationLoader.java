package com.kthrn2k08s.chronosky.domain;

import android.content.res.AssetManager;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads all 88 IAU constellations directly from Stellarium Western {@code .fab} datasets
 * ({@code constellationship.fab}, {@code constellation_names.eng.fab}, {@code constellationsart.fab})
 * with strict {@code trim().toUpperCase(Locale.ROOT)} IAU code normalization, complete HIP coordinate
 * lookup against loaded star tables + JSON metadata, and Logcat diagnostics.
 */
public final class FabConstellationLoader {

    private static final String LOG_TAG = "ChronoSkyConstellations";
    private static final String SHIP_FAB = "constellationship.fab";
    private static final String NAMES_FAB = "constellation_names.eng.fab";
    private static final String ART_FAB = "constellationsart.fab";
    private static final String WESTERN_META_JSON = "constellations_western.json";
    private static final Pattern NAME_LINE_PATTERN = Pattern.compile("^(\\S+)\\s+\"([^\"]+)\"\\s+_\\(\"([^\"]+)\"\\)");

    private static final class WesternMeta {
        final String id;
        final String iauUpper;
        final String name;
        final String englishName;
        final double centerRaHours;
        final double centerDecDeg;
        final double magnitude;
        final String mythology;
        final int artWidth;
        final int artHeight;
        final String artFile;

        WesternMeta(
                String id, String iauUpper, String name, String englishName,
                double centerRaHours, double centerDecDeg, double magnitude,
                String mythology, int artWidth, int artHeight, String artFile
        ) {
            this.id = id;
            this.iauUpper = iauUpper;
            this.name = name;
            this.englishName = englishName;
            this.centerRaHours = centerRaHours;
            this.centerDecDeg = centerDecDeg;
            this.magnitude = magnitude;
            this.mythology = mythology;
            this.artWidth = artWidth;
            this.artHeight = artHeight;
            this.artFile = artFile;
        }
    }

    private static final class ArtFabSpec {
        final String iauUpper;
        final String fileName;
        final float x1, y1;
        final int hip1;
        final float x2, y2;
        final int hip2;
        final float x3, y3;
        final int hip3;

        ArtFabSpec(
                String iauUpper, String fileName,
                float x1, float y1, int hip1,
                float x2, float y2, int hip2,
                float x3, float y3, int hip3
        ) {
            this.iauUpper = iauUpper;
            this.fileName = fileName;
            this.x1 = x1;
            this.y1 = y1;
            this.hip1 = hip1;
            this.x2 = x2;
            this.y2 = y2;
            this.hip2 = hip2;
            this.x3 = x3;
            this.y3 = y3;
            this.hip3 = hip3;
        }
    }

    private FabConstellationLoader() {
    }

    /**
     * Collects every unique HIP ID referenced in {@code constellationship.fab} and
     * {@code constellationsart.fab} so Tier-1 startup can force-include every constellation
     * anchor star immediately (< 500ms cold start).
     */
    @NonNull
    public static Set<Integer> collectAllAnchorHipIds(@NonNull AssetManager assets) throws IOException {
        Set<Integer> hips = new HashSet<>(800);
        try (BufferedReader br = openAssetReader(assets, SHIP_FAB)) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String[] parts = trimmed.split("\\s+");
                for (int i = 2; i < parts.length; i++) {
                    hips.add(parseIntSafe(parts[i], 0));
                }
            }
        }
        try (BufferedReader br = openAssetReader(assets, ART_FAB)) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String[] parts = trimmed.split("\\s+");
                if (parts.length >= 11) {
                    hips.add(parseIntSafe(parts[4], 0));
                    hips.add(parseIntSafe(parts[7], 0));
                    hips.add(parseIntSafe(parts[10], 0));
                }
            }
        }
        hips.remove(0);
        return hips;
    }

    @NonNull
    public static List<Constellation> loadConstellationsFromFab(
            @NonNull AssetManager assets,
            @NonNull Map<Integer, double[]> starHipCoords
    ) throws IOException {
        ConstellationArtResolver artResolver = new ConstellationArtResolver(assets);

        // Build complete HIP coordinate map: live loaded stars + constellations_western.json fallback
        Map<Integer, double[]> hipLookup = new HashMap<>(starHipCoords);
        Map<String, WesternMeta> metaByIau = readWesternMetadataAndSupplementHips(assets, hipLookup);
        Map<String, String[]> namesByIau = readNamesFab(assets);
        Map<String, ArtFabSpec> artByIau = readArtFab(assets);

        List<Constellation> result = new ArrayList<>(88);
        int totalDeclaredEdges = 0;
        int resolvedEdges = 0;
        int boundArtworks = 0;

        try (BufferedReader br = openAssetReader(assets, SHIP_FAB)) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String[] parts = trimmed.split("\\s+");
                if (parts.length < 4) {
                    continue;
                }
                String iauUpper = normalizeIauCode(parts[0]);
                int declaredEdges = parseIntSafe(parts[1], 0);
                totalDeclaredEdges += declaredEdges;

                WesternMeta meta = metaByIau.get(iauUpper);
                String[] fabNames = namesByIau.get(iauUpper);

                String canonicalName = CanonicalIauRegistry.toCanonicalFullName(iauUpper);
                String fullName = fabNames != null ? fabNames[0]
                        : (canonicalName != null && !canonicalName.isEmpty() ? canonicalName
                        : (meta != null ? meta.name : iauUpper));
                String englishName = fabNames != null ? fabNames[1] : (meta != null ? meta.englishName : fullName);
                String id = meta != null ? meta.id : ("const_" + iauUpper.toLowerCase(Locale.ROOT));
                double magnitude = meta != null ? meta.magnitude : 2.5;
                String mythology = meta != null ? meta.mythology : ("IAU Constellation " + fullName);

                List<Constellation.Node> nodes = new ArrayList<>();
                Map<Integer, Integer> nodeIndexByHip = new HashMap<>();
                List<Constellation.Edge> edges = new ArrayList<>(declaredEdges);

                int pairLimit = Math.min(parts.length - 1, 2 + declaredEdges * 2);
                for (int i = 2; i + 1 <= pairLimit; i += 2) {
                    int hipA = parseIntSafe(parts[i], 0);
                    int hipB = parseIntSafe(parts[i + 1], 0);
                    double[] coordA = hipLookup.get(hipA);
                    double[] coordB = hipLookup.get(hipB);
                    if (coordA == null || coordB == null) {
                        continue;
                    }
                    int idxA = getOrAddNodeIndex(nodes, nodeIndexByHip, hipA, coordA);
                    int idxB = getOrAddNodeIndex(nodes, nodeIndexByHip, hipB, coordB);
                    edges.add(new Constellation.Edge(idxA, idxB));
                    resolvedEdges++;
                }

                // Compute geometric centroid directly from resolved vertices if metadata is absent
                double centerRaH = meta != null ? meta.centerRaHours : computeCentroidRaHours(nodes);
                double centerDecDeg = meta != null ? meta.centerDecDeg : computeCentroidDecDeg(nodes);

                ConstellationArt artwork = bindConstellationArtwork(
                        iauUpper, fullName, englishName, meta, artByIau.get(iauUpper), hipLookup, artResolver
                );
                if (artwork != null) {
                    boundArtworks++;
                }

                result.add(new Constellation(
                        id, fullName, iauUpper, englishName,
                        centerRaH, centerDecDeg, magnitude, mythology,
                        nodes, edges, artwork
                ));
            }
        }

        Constellation pupCheck = null;
        for (int i = 0; i < result.size(); i++) {
            Constellation c = result.get(i);
            if ("PUP".equals(c.getAbbreviation())) {
                pupCheck = c;
                break;
            }
        }
        safeLogDebug(String.format(
                Locale.ROOT,
                "Loaded %d constellations (Canonical=%d) from .fab | Resolved %d/%d HIP line segments | Bound %d/%d artwork textures | PUPPIS Check -> edges=%d, artwork=%s",
                result.size(), CanonicalIauRegistry.size(), resolvedEdges, totalDeclaredEdges, boundArtworks, result.size(),
                pupCheck != null ? pupCheck.getEdges().size() : 0,
                pupCheck != null && pupCheck.getArtwork() != null ? pupCheck.getArtwork().getAssetPath() : "NULL"
        ));
        return result;
    }

    @Nullable
    private static ConstellationArt bindConstellationArtwork(
            String iauUpper,
            String fullName,
            String englishName,
            @Nullable WesternMeta meta,
            @Nullable ArtFabSpec artSpec,
            Map<Integer, double[]> hipLookup,
            ConstellationArtResolver artResolver
    ) {
        if (artSpec == null) {
            return null;
        }
        double[] c1 = hipLookup.get(artSpec.hip1);
        double[] c2 = hipLookup.get(artSpec.hip2);
        double[] c3 = hipLookup.get(artSpec.hip3);
        if (c1 == null || c2 == null || c3 == null) {
            return null;
        }
        String declared = meta != null && !meta.artFile.isEmpty() ? meta.artFile : artSpec.fileName;
        String resolvedPath = artResolver.resolveAssetPath(declared, iauUpper, fullName, englishName);
        if (resolvedPath == null || resolvedPath.isEmpty()) {
            return null;
        }
        int width = meta != null ? meta.artWidth : 512;
        int height = meta != null ? meta.artHeight : 512;
        return new ConstellationArt(
                resolvedPath,
                width,
                height,
                new ConstellationArt.Anchor(artSpec.hip1, artSpec.x1, artSpec.y1, c1[0], c1[1]),
                new ConstellationArt.Anchor(artSpec.hip2, artSpec.x2, artSpec.y2, c2[0], c2[1]),
                new ConstellationArt.Anchor(artSpec.hip3, artSpec.x3, artSpec.y3, c3[0], c3[1])
        );
    }

    private static int getOrAddNodeIndex(
            List<Constellation.Node> nodes,
            Map<Integer, Integer> indexMap,
            int hipId,
            double[] raDec
    ) {
        Integer existing = indexMap.get(hipId);
        if (existing != null) {
            return existing;
        }
        int idx = nodes.size();
        nodes.add(new Constellation.Node("hip_" + hipId, raDec[0], raDec[1]));
        indexMap.put(hipId, idx);
        return idx;
    }

    private static Map<String, String[]> readNamesFab(AssetManager assets) {
        Map<String, String[]> map = new HashMap<>(96);
        try (BufferedReader br = openAssetReader(assets, NAMES_FAB)) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                Matcher m = NAME_LINE_PATTERN.matcher(trimmed);
                if (m.find()) {
                    String iau = normalizeIauCode(m.group(1));
                    String full = m.group(2).trim().toUpperCase(Locale.ROOT);
                    String eng = m.group(3).trim();
                    map.put(iau, new String[]{full, eng});
                }
            }
        } catch (IOException ignored) {
        }
        return map;
    }

    private static Map<String, ArtFabSpec> readArtFab(AssetManager assets) throws IOException {
        Map<String, ArtFabSpec> map = new HashMap<>(96);
        try (BufferedReader br = openAssetReader(assets, ART_FAB)) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String[] p = trimmed.split("\\s+");
                if (p.length >= 11) {
                    String iau = normalizeIauCode(p[0]);
                    map.put(iau, new ArtFabSpec(
                            iau, p[1],
                            parseFloatSafe(p[2]), parseFloatSafe(p[3]), parseIntSafe(p[4], 0),
                            parseFloatSafe(p[5]), parseFloatSafe(p[6]), parseIntSafe(p[7], 0),
                            parseFloatSafe(p[8]), parseFloatSafe(p[9]), parseIntSafe(p[10], 0)
                    ));
                }
            }
        }
        return map;
    }

    private static Map<String, WesternMeta> readWesternMetadataAndSupplementHips(
            AssetManager assets,
            Map<Integer, double[]> hipLookup
    ) throws IOException {
        Map<String, WesternMeta> metaMap = new LinkedHashMap<>(96);
        try (InputStream is = assets.open(WESTERN_META_JSON);
             JsonReader reader = new JsonReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            reader.beginArray();
            while (reader.hasNext()) {
                String id = "";
                String iau = "";
                String name = "";
                String englishName = "";
                double raHours = 0;
                double decDeg = 0;
                double magnitude = 2.5;
                String mythology = "";
                int artWidth = 512;
                int artHeight = 512;
                String artFile = "";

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
                            iau = normalizeIauCode(reader.nextString());
                            break;
                        case "name":
                            name = reader.nextString().trim().toUpperCase(Locale.ROOT);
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
                                if (hip > 0 && !hipLookup.containsKey(hip)) {
                                    hipLookup.put(hip, new double[]{nRa, nDec});
                                }
                            }
                            reader.endArray();
                            break;
                        case "image":
                            reader.beginObject();
                            while (reader.hasNext()) {
                                String ik = reader.nextName();
                                switch (ik) {
                                    case "file":
                                        artFile = reader.nextString();
                                        break;
                                    case "width":
                                        artWidth = reader.nextInt();
                                        break;
                                    case "height":
                                        artHeight = reader.nextInt();
                                        break;
                                    case "anchors":
                                        reader.beginArray();
                                        while (reader.hasNext()) {
                                            int hip = 0;
                                            double aRa = 0;
                                            double aDec = 0;
                                            reader.beginObject();
                                            while (reader.hasNext()) {
                                                String ak = reader.nextName();
                                                switch (ak) {
                                                    case "hip":
                                                        hip = reader.nextInt();
                                                        break;
                                                    case "raHours":
                                                        aRa = reader.nextDouble();
                                                        break;
                                                    case "decDeg":
                                                        aDec = reader.nextDouble();
                                                        break;
                                                    default:
                                                        reader.skipValue();
                                                        break;
                                                }
                                            }
                                            reader.endObject();
                                            if (hip > 0 && !hipLookup.containsKey(hip)) {
                                                hipLookup.put(hip, new double[]{aRa, aDec});
                                            }
                                        }
                                        reader.endArray();
                                        break;
                                    default:
                                        reader.skipValue();
                                        break;
                                }
                            }
                            reader.endObject();
                            break;
                        default:
                            reader.skipValue();
                            break;
                    }
                }
                reader.endObject();
                if (!iau.isEmpty()) {
                    metaMap.put(iau, new WesternMeta(
                            id, iau, name, englishName, raHours, decDeg,
                            magnitude, mythology, artWidth, artHeight, artFile
                    ));
                }
            }
            reader.endArray();
        }
        return metaMap;
    }

    public static String normalizeIauCode(@Nullable String rawIau) {
        return CanonicalIauRegistry.toCanonicalIau(rawIau);
    }

    private static double computeCentroidRaHours(List<Constellation.Node> nodes) {
        if (nodes.isEmpty()) {
            return 0.0;
        }
        double sumSin = 0.0;
        double sumCos = 0.0;
        for (Constellation.Node n : nodes) {
            double rad = Math.toRadians(n.getRaHours() * 15.0);
            sumSin += Math.sin(rad);
            sumCos += Math.cos(rad);
        }
        double deg = (Math.toDegrees(Math.atan2(sumSin, sumCos)) % 360.0 + 360.0) % 360.0;
        return deg / 15.0;
    }

    private static double computeCentroidDecDeg(List<Constellation.Node> nodes) {
        if (nodes.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        for (Constellation.Node n : nodes) {
            sum += n.getDecDeg();
        }
        return sum / nodes.size();
    }

    private static BufferedReader openAssetReader(AssetManager assets, String path) throws IOException {
        return new BufferedReader(new InputStreamReader(assets.open(path), StandardCharsets.UTF_8));
    }

    private static int parseIntSafe(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static float parseFloatSafe(String s) {
        try {
            return Float.parseFloat(s.trim());
        } catch (Exception e) {
            return 0f;
        }
    }

    private static void safeLogDebug(String message) {
        try {
            Log.d(LOG_TAG, message);
        } catch (RuntimeException ignored) {
            // Unmocked android.util.Log during local JVM unit tests
        }
    }
}
