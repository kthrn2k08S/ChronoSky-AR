package com.kthrn2k08s.chronosky.domain;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Hardcoded canonical bi-directional registry for all 88 IAU constellations
 * ({@code IAU_CODE <-> FULL_NAME}), normalized via {@code trim().toUpperCase(Locale.ROOT)}.
 * Prevents any silent lookup mismatch between {@code constellationship.fab},
 * {@code constellation_names.eng.fab}, {@code constellationsart.fab}, and texture assets.
 */
public final class CanonicalIauRegistry {

    private static final String[][] IAU_ENTRIES = {
            {"AND", "ANDROMEDA"},
            {"ANT", "ANTLIA"},
            {"APS", "APUS"},
            {"AQL", "AQUILA"},
            {"AQR", "AQUARIUS"},
            {"ARA", "ARA"},
            {"ARI", "ARIES"},
            {"AUR", "AURIGA"},
            {"BOO", "BOOTES"},
            {"CAE", "CAELUM"},
            {"CAM", "CAMELOPARDALIS"},
            {"CAP", "CAPRICORNUS"},
            {"CAR", "CARINA"},
            {"CAS", "CASSIOPEIA"},
            {"CEN", "CENTAURUS"},
            {"CEP", "CEPHEUS"},
            {"CET", "CETUS"},
            {"CHA", "CHAMAELEON"},
            {"CIR", "CIRCINUS"},
            {"CMA", "CANIS MAJOR"},
            {"CMI", "CANIS MINOR"},
            {"CNC", "CANCER"},
            {"COL", "COLUMBA"},
            {"COM", "COMA BERENICES"},
            {"CRA", "CORONA AUSTRALIS"},
            {"CRB", "CORONA BOREALIS"},
            {"CRT", "CRATER"},
            {"CRU", "CRUX"},
            {"CRV", "CORVUS"},
            {"CVN", "CANES VENATICI"},
            {"CYG", "CYGNUS"},
            {"DEL", "DELPHINUS"},
            {"DOR", "DORADO"},
            {"DRA", "DRACO"},
            {"EQU", "EQUULEUS"},
            {"ERI", "ERIDANUS"},
            {"FOR", "FORNAX"},
            {"GEM", "GEMINI"},
            {"GRU", "GRUS"},
            {"HER", "HERCULES"},
            {"HOR", "HOROLOGIUM"},
            {"HYA", "HYDRA"},
            {"HYI", "HYDRUS"},
            {"IND", "INDUS"},
            {"LAC", "LACERTA"},
            {"LEO", "LEO"},
            {"LEP", "LEPUS"},
            {"LIB", "LIBRA"},
            {"LMI", "LEO MINOR"},
            {"LUP", "LUPUS"},
            {"LYN", "LYNX"},
            {"LYR", "LYRA"},
            {"MEN", "MENSA"},
            {"MIC", "MICROSCOPIUM"},
            {"MON", "MONOCEROS"},
            {"MUS", "MUSCA"},
            {"NOR", "NORMA"},
            {"OCT", "OCTANS"},
            {"OPH", "OPHIUCHUS"},
            {"ORI", "ORION"},
            {"PAV", "PAVO"},
            {"PEG", "PEGASUS"},
            {"PER", "PERSEUS"},
            {"PHE", "PHOENIX"},
            {"PIC", "PICTOR"},
            {"PSA", "PISCIS AUSTRINUS"},
            {"PSC", "PISCES"},
            {"PUP", "PUPPIS"},
            {"PYX", "PYXIS"},
            {"RET", "RETICULUM"},
            {"SCL", "SCULPTOR"},
            {"SCO", "SCORPIUS"},
            {"SCT", "SCUTUM"},
            {"SER", "SERPENS"},
            {"SEX", "SEXTANS"},
            {"SGE", "SAGITTA"},
            {"SGR", "SAGITTARIUS"},
            {"TAU", "TAURUS"},
            {"TEL", "TELESCOPIUM"},
            {"TRA", "TRIANGULUM AUSTRALE"},
            {"TRI", "TRIANGULUM"},
            {"TUC", "TUCANA"},
            {"UMA", "URSA MAJOR"},
            {"UMI", "URSA MINOR"},
            {"VEL", "VELA"},
            {"VIR", "VIRGO"},
            {"VOL", "VOLANS"},
            {"VUL", "VULPECULA"}
    };

    public static final Map<String, String> IAU_TO_FULL_NAME;
    public static final Map<String, String> FULL_NAME_TO_IAU;
    private static final Map<String, String> COMPACT_TO_IAU;

    static {
        Map<String, String> toFull = new HashMap<>(128);
        Map<String, String> toIau = new HashMap<>(128);
        Map<String, String> compact = new HashMap<>(256);

        for (String[] pair : IAU_ENTRIES) {
            String iau = pair[0];
            String full = pair[1];
            toFull.put(iau, full);
            toIau.put(full, iau);
            compact.put(iau, iau);
            compact.put(full.replaceAll("[\\s\\-_]+", ""), iau);
        }

        // Additional Stellarium / Latin genitive & partition aliases
        compact.put("SERPENSCAPUT", "SER");
        compact.put("SERPENSCAUDA", "SER");
        compact.put("ARGONAVISPUPPIS", "PUP");
        compact.put("BOOTES", "BOO");

        IAU_TO_FULL_NAME = Collections.unmodifiableMap(toFull);
        FULL_NAME_TO_IAU = Collections.unmodifiableMap(toIau);
        COMPACT_TO_IAU = Collections.unmodifiableMap(compact);
    }

    private CanonicalIauRegistry() {
    }

    /**
     * Resolves any raw constellation code or name (e.g., "Pup", "PUPPIS", "Canis Major")
     * to its canonical uppercase 3-letter IAU code (e.g., "PUP", "CMA"), falling back to
     * {@code trim().toUpperCase(Locale.ROOT)} if unrecognized.
     */
    @NonNull
    public static String toCanonicalIau(@Nullable String rawIdentifier) {
        if (rawIdentifier == null) {
            return "";
        }
        String norm = rawIdentifier.trim().toUpperCase(Locale.ROOT);
        if (norm.isEmpty()) {
            return "";
        }
        if (IAU_TO_FULL_NAME.containsKey(norm)) {
            return norm;
        }
        String fromFull = FULL_NAME_TO_IAU.get(norm);
        if (fromFull != null) {
            return fromFull;
        }
        String fromCompact = COMPACT_TO_IAU.get(norm.replaceAll("[\\s\\-_]+", ""));
        return fromCompact != null ? fromCompact : norm;
    }

    /**
     * Returns the canonical uppercase full name (e.g., "PUPPIS" for "Pup" / "PUP").
     */
    @NonNull
    public static String toCanonicalFullName(@Nullable String rawIdentifier) {
        String iau = toCanonicalIau(rawIdentifier);
        String full = IAU_TO_FULL_NAME.get(iau);
        return full != null ? full : iau;
    }

    public static int size() {
        return IAU_TO_FULL_NAME.size();
    }
}
