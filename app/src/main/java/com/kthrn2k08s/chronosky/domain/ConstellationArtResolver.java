package com.kthrn2k08s.chronosky.domain;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Resilient case-insensitive constellation texture resolver indexing
 * {@code assets/constellations_art/} and mapping IAU codes (e.g., "Pup", "Vel", "Ser"),
 * full Latin/English names ("Puppis", "Horologium"), and shared Stellarium Western
 * illustrations ("argonavis.png", "ophiuchus.png") without silent lookup failures.
 */
public final class ConstellationArtResolver {

    private static final String ART_DIR = "constellations_art";
    private static final Map<String, String> ALIAS_MAP = buildAliasMap();

    private final Map<String, String> normalizedAssetMap = new HashMap<>(128);

    public ConstellationArtResolver(@NonNull AssetManager assets) {
        try {
            String[] files = assets.list(ART_DIR);
            if (files != null) {
                for (String file : files) {
                    String norm = normalizeKey(file);
                    if (!norm.isEmpty()) {
                        normalizedAssetMap.put(norm, ART_DIR + "/" + file);
                    }
                }
            }
        } catch (IOException ignored) {
        }
    }

    /**
     * Resolves any constellation texture asset path against the indexed bundle,
     * falling back across IAU abbreviation, constellation name, English name, and aliases.
     */
    @Nullable
    public String resolveAssetPath(
            @Nullable String declaredFilePath,
            @Nullable String iauCode,
            @Nullable String latinName,
            @Nullable String englishName
    ) {
        String match = lookupCandidate(declaredFilePath);
        if (match != null) {
            return match;
        }
        match = lookupCandidate(iauCode);
        if (match != null) {
            return match;
        }
        match = lookupCandidate(latinName);
        if (match != null) {
            return match;
        }
        match = lookupCandidate(englishName);
        if (match != null) {
            return match;
        }
        return declaredFilePath != null && !declaredFilePath.isEmpty() ? declaredFilePath : null;
    }

    @Nullable
    private String lookupCandidate(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        String norm = normalizeKey(raw);
        if (norm.isEmpty()) {
            return null;
        }
        String direct = normalizedAssetMap.get(norm);
        if (direct != null) {
            return direct;
        }
        String alias = ALIAS_MAP.get(norm);
        if (alias != null) {
            return normalizedAssetMap.get(alias);
        }
        String canonicalIau = CanonicalIauRegistry.toCanonicalIau(raw);
        if (!canonicalIau.isEmpty()) {
            String byIau = ALIAS_MAP.get(canonicalIau.toLowerCase(Locale.US));
            if (byIau != null) {
                return normalizedAssetMap.get(byIau);
            }
        }
        return null;
    }

    /**
     * Decodes a constellation PNG at its exact native asset pixel resolution ({@code inScaled = false},
     * {@code inSampleSize = 1}) so {@code bitmap.getWidth()} and {@code bitmap.getHeight()} match the
     * exact coordinate grid in {@code constellationsart.fab} / {@code textures.json}.
     */
    @Nullable
    public static Bitmap decodeConstellationBitmap(
            @NonNull AssetManager assets,
            @NonNull String assetPath
    ) throws IOException {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inScaled = false;
        opts.inSampleSize = 1;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        opts.inMutable = true;
        try (InputStream is = assets.open(assetPath)) {
            return BitmapFactory.decodeStream(is, null, opts);
        }
    }

    /**
     * Computes exact texture coordinate scale mapping declared anchor coordinates onto the
     * unscaled decoded bitmap pixel grid (handling 2x-upscaled 1024px textures whose .fab
     * anchors are defined on a 512px grid such as Andromeda).
     */
    public static float computeAnchorTextureScale(
            int bitmapSizePx,
            float maxAnchorCoordPx,
            int declaredSizePx
    ) {
        if (bitmapSizePx <= 0) {
            return 1.0f;
        }
        if (bitmapSizePx >= 1024 && maxAnchorCoordPx > 0f && maxAnchorCoordPx <= 512f) {
            return bitmapSizePx / 512.0f;
        }
        int base = declaredSizePx > 0 ? declaredSizePx : bitmapSizePx;
        return (float) bitmapSizePx / base;
    }

    /**
     * Pure static alias mapping for unit tests and metadata normalization.
     */
    @Nullable
    public static String resolveCanonicalStem(@Nullable String identifier) {
        if (identifier == null) {
            return null;
        }
        String norm = normalizeKey(identifier);
        if (norm.isEmpty()) {
            return null;
        }
        String mapped = ALIAS_MAP.get(norm);
        return mapped != null ? mapped : norm;
    }

    public static String normalizeKey(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.US);
        int slash = s.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < s.length()) {
            s = s.substring(slash + 1);
        }
        if (s.endsWith(".png")) {
            s = s.substring(0, s.length() - 4);
        } else if (s.endsWith(".webp")) {
            s = s.substring(0, s.length() - 5);
        }
        return s.replaceAll("[\\s\\-_]+", "");
    }

    private static Map<String, String> buildAliasMap() {
        Map<String, String> m = new HashMap<>(128);
        // Composite / spelling aliases
        m.put("pup", "argonavis");
        m.put("puppis", "argonavis");
        m.put("vel", "argonavis");
        m.put("vela", "argonavis");
        m.put("car", "argonavis");
        m.put("carina", "argonavis");
        m.put("ser", "ophiuchus");
        m.put("serpens", "ophiuchus");
        m.put("serpenscaput", "ophiuchus");
        m.put("serpenscauda", "ophiuchus");
        m.put("hor", "horlogium");
        m.put("horologium", "horlogium");

        // All IAU 3-letter codes -> normalized PNG stem
        m.put("and", "andromeda");
        m.put("ant", "antlia");
        m.put("aps", "apus");
        m.put("aqr", "aquarius");
        m.put("aql", "aquila");
        m.put("ara", "ara");
        m.put("ari", "aries");
        m.put("aur", "auriga");
        m.put("boo", "bootes");
        m.put("cae", "caelum");
        m.put("cam", "camelopardalis");
        m.put("cnc", "cancer");
        m.put("cvn", "canesvenatici");
        m.put("cma", "canismajor");
        m.put("cmi", "canisminor");
        m.put("cap", "capricornus");
        m.put("cas", "cassiopeia");
        m.put("cen", "centaurus");
        m.put("cep", "cepheus");
        m.put("cet", "cetus");
        m.put("cha", "chamaeleon");
        m.put("cir", "circinus");
        m.put("col", "columba");
        m.put("com", "comaberenices");
        m.put("cra", "coronaaustralis");
        m.put("crb", "coronaborealis");
        m.put("crv", "corvus");
        m.put("crt", "crater");
        m.put("cru", "crux");
        m.put("cyg", "cygnus");
        m.put("del", "delphinus");
        m.put("dor", "dorado");
        m.put("dra", "draco");
        m.put("equ", "equuleus");
        m.put("eri", "eridanus");
        m.put("for", "fornax");
        m.put("gem", "gemini");
        m.put("gru", "grus");
        m.put("her", "hercules");
        m.put("hya", "hydra");
        m.put("hyi", "hydrus");
        m.put("ind", "indus");
        m.put("lac", "lacerta");
        m.put("leo", "leo");
        m.put("lmi", "leominor");
        m.put("lep", "lepus");
        m.put("lib", "libra");
        m.put("lup", "lupus");
        m.put("lyn", "lynx");
        m.put("lyr", "lyra");
        m.put("men", "mensa");
        m.put("mic", "microscopium");
        m.put("mon", "monoceros");
        m.put("mus", "musca");
        m.put("nor", "norma");
        m.put("oct", "octans");
        m.put("oph", "ophiuchus");
        m.put("ori", "orion");
        m.put("pav", "pavo");
        m.put("peg", "pegasus");
        m.put("per", "perseus");
        m.put("phe", "phoenix");
        m.put("pic", "pictor");
        m.put("psc", "pisces");
        m.put("psa", "piscisaustrinus");
        m.put("pyx", "pyxis");
        m.put("ret", "reticulum");
        m.put("sge", "sagitta");
        m.put("sgr", "sagittarius");
        m.put("sco", "scorpius");
        m.put("scl", "sculptor");
        m.put("sct", "scutum");
        m.put("sex", "sextans");
        m.put("tau", "taurus");
        m.put("tel", "telescopium");
        m.put("tri", "triangulum");
        m.put("tra", "triangulumaustrale");
        m.put("tuc", "tucana");
        m.put("uma", "ursamajor");
        m.put("umi", "ursaminor");
        m.put("vir", "virgo");
        m.put("vol", "volans");
        m.put("vul", "vulpecula");
        return m;
    }
}
