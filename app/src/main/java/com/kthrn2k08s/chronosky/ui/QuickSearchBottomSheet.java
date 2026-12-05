package com.kthrn2k08s.chronosky.ui;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.textfield.TextInputEditText;
import com.kthrn2k08s.chronosky.R;
import com.kthrn2k08s.chronosky.data.AstrometricsDatabaseHelper;
import com.kthrn2k08s.chronosky.domain.CanonicalIauRegistry;
import com.kthrn2k08s.chronosky.domain.CelestialBody;
import com.kthrn2k08s.chronosky.domain.Constellation;
import com.kthrn2k08s.chronosky.domain.Dso;
import com.kthrn2k08s.chronosky.domain.Moon;
import com.kthrn2k08s.chronosky.domain.Planet;
import com.kthrn2k08s.chronosky.domain.Satellite;
import com.kthrn2k08s.chronosky.domain.Star;
import com.kthrn2k08s.chronosky.domain.Sun;
import com.kthrn2k08s.chronosky.math.SolarSystemCalculator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Unified "Search Everything" Material 3 Bottom Sheet spanning all 5 astronomical catalogs:
 * Solar System (Sun, Moon phase, 7 major planets + 5 dwarf planets), 88 IAU Constellations (name + code),
 * 215 verified Galaxies/Nebulae/Clusters, 525,000 SQLite stars (name, Bayer/Flamsteed, HIP, TYC, HD),
 * and tracked Satellites, with <50ms debounced query updates.
 */
public class QuickSearchBottomSheet extends BottomSheetDialogFragment {

    public interface OnTargetSelectedListener {
        void onTargetSelected(@NonNull CelestialBody body);
    }

    private static final long SEARCH_DEBOUNCE_MS = 40L;
    private static final int MAX_RESULTS = 90;

    private List<CelestialBody> catalog = Collections.emptyList();
    private final List<CelestialBody> filtered = new ArrayList<>();
    private OnTargetSelectedListener listener;
    private ArrayAdapter<CelestialBody> adapter;

    private double observerLatDeg = SolarSystemCalculator.DEFAULT_FALLBACK_LAT_DEG;
    private double observerLonDeg = SolarSystemCalculator.DEFAULT_FALLBACK_LON_DEG;
    private double observerAltMeters = 0.0;
    private long targetUtcMillis = System.currentTimeMillis();

    private final Handler debounceHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService searchExecutor = Executors.newSingleThreadExecutor();
    private final AtomicInteger searchGeneration = new AtomicInteger(0);
    private Runnable pendingSearchRunnable;

    public void setCatalog(@NonNull List<CelestialBody> catalog) {
        this.catalog = catalog;
    }

    public void setObserverContext(double latDeg, double lonDeg, double altMeters, long utcMillis) {
        this.observerLatDeg = latDeg;
        this.observerLonDeg = lonDeg;
        this.observerAltMeters = altMeters;
        this.targetUtcMillis = utcMillis;
    }

    public void setOnTargetSelectedListener(@Nullable OnTargetSelectedListener listener) {
        this.listener = listener;
    }

    @Override
    public int getTheme() {
        return R.style.ThemeOverlay_ChronoSkyAR_BottomSheet;
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.bottom_sheet_quick_search, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        TextInputEditText etSearch = view.findViewById(R.id.etQuickSearch);
        ListView lvResults = view.findViewById(R.id.lvSearchResults);

        adapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_2, android.R.id.text1, filtered) {
            @NonNull
            @Override
            public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                View row = super.getView(position, convertView, parent);
                CelestialBody body = filtered.get(position);
                TextView t1 = row.findViewById(android.R.id.text1);
                TextView t2 = row.findViewById(android.R.id.text2);

                String badge = formatCategoryBadge(body);
                t1.setText(body.getName() + "  [" + badge + "]");
                t1.setTextColor(requireContext().getColor(R.color.starlight_white));

                String horizonTag = body.isVisibleAboveHorizon() ? "ABOVE HORIZON" : "BELOW HORIZON";
                t2.setText(String.format(
                        Locale.US,
                        "AZ %.1f° • EL %+.1f° • %s",
                        body.getAzimuthDeg(),
                        body.getElevationDeg(),
                        horizonTag
                ));
                t2.setTextColor(requireContext().getColor(
                        body.isVisibleAboveHorizon() ? R.color.sky_cyan : R.color.starlight_muted
                ));
                return row;
            }
        };
        lvResults.setAdapter(adapter);

        executeUnifiedSearch("");

        lvResults.setOnItemClickListener((parent, itemView, position, id) -> {
            CelestialBody selected = filtered.get(position);
            if (listener != null) {
                listener.onTargetSelected(selected);
            }
            dismiss();
        });

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String q = s != null ? s.toString() : "";
                if (pendingSearchRunnable != null) {
                    debounceHandler.removeCallbacks(pendingSearchRunnable);
                }
                pendingSearchRunnable = () -> executeUnifiedSearch(q);
                debounceHandler.postDelayed(pendingSearchRunnable, SEARCH_DEBOUNCE_MS);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
    }

    @NonNull
    public static String formatCategoryBadge(@NonNull CelestialBody body) {
        if (body instanceof Sun) {
            return "STAR • SOL";
        }
        if (body instanceof Moon) {
            Moon m = (Moon) body;
            return String.format(Locale.US, "MOON • %s %.0f%%", m.getPhaseName(), m.getIlluminationPercent());
        }
        if (body instanceof Planet) {
            return isDwarfPlanetId(body.getId()) ? "DWARF PLANET" : "PLANET";
        }
        if (body instanceof Constellation) {
            Constellation c = (Constellation) body;
            return "CONSTELLATION • " + c.getAbbreviation();
        }
        if (body instanceof Dso) {
            Dso d = (Dso) body;
            String dtype = d.getDsoType();
            if (d.isGalaxy()) {
                return "GALAXY";
            }
            if ("gc".equals(dtype) || "oc".equals(dtype) || "sfr".equals(dtype)) {
                return "CLUSTER";
            }
            return "NEBULA";
        }
        if (body instanceof Satellite) {
            return "SATELLITE";
        }
        return "STAR";
    }

    /**
     * Pure in-memory unified search helper covering all 10 Solar System bodies (sourced directly
     * from {@link SolarSystemCalculator} whenever absent from {@code catalog}), constellations,
     * DSOs, satellites, and loaded bright stars in <5ms with zero database dependency.
     */
    @NonNull
    public static List<CelestialBody> filterInMemoryCatalog(
            @Nullable List<CelestialBody> catalog,
            @NonNull String rawQuery,
            double latDeg,
            double lonDeg,
            double altMeters,
            long utcMillis
    ) {
        List<CelestialBody> solarMatches = new ArrayList<>();
        List<CelestialBody> constellationMatches = new ArrayList<>();
        List<CelestialBody> dsoMatches = new ArrayList<>();
        List<CelestialBody> satMatches = new ArrayList<>();
        List<CelestialBody> memStarMatches = new ArrayList<>();
        Set<Integer> seenHipIds = new HashSet<>();

        collectInMemoryBuckets(
                catalog, rawQuery, latDeg, lonDeg, altMeters, utcMillis,
                solarMatches, constellationMatches, dsoMatches, satMatches, memStarMatches, seenHipIds
        );
        return mergeBuckets(solarMatches, constellationMatches, dsoMatches, satMatches, memStarMatches);
    }

    private static void collectInMemoryBuckets(
            @Nullable List<CelestialBody> sourceCatalog,
            @NonNull String rawQuery,
            double latDeg,
            double lonDeg,
            double altMeters,
            long utcMillis,
            List<CelestialBody> solarMatches,
            List<CelestialBody> constellationMatches,
            List<CelestialBody> dsoMatches,
            List<CelestialBody> satMatches,
            List<CelestialBody> memStarMatches,
            Set<Integer> seenHipIds
    ) {
        String q = rawQuery.trim();
        String qLower = q.toLowerCase(Locale.ROOT);
        String qNormalized = AstrometricsDatabaseHelper.normalizeGreekAbbreviationsForSqlLike(q)
                .replace("%", " ");

        Set<String> seenSolarIds = new HashSet<>(16);
        List<CelestialBody> safeCatalog = sourceCatalog != null ? sourceCatalog : Collections.emptyList();

        for (int i = 0; i < safeCatalog.size(); i++) {
            CelestialBody body = safeCatalog.get(i);
            if (body instanceof Sun || body instanceof Moon || body instanceof Planet) {
                if (!seenSolarIds.add(body.getId())) {
                    continue;
                }
            }
            if (q.isEmpty()) {
                if (body instanceof Sun || body instanceof Moon || body instanceof Planet || body instanceof Satellite) {
                    addToBucket(body, solarMatches, constellationMatches, dsoMatches, satMatches, memStarMatches);
                } else if (body instanceof Constellation && constellationMatches.size() < 12) {
                    constellationMatches.add(body);
                } else if (body instanceof Dso && body.getMagnitude() <= 4.3) {
                    dsoMatches.add(body);
                } else if (body instanceof Star && ((Star) body).hasProperName() && body.getMagnitude() <= 1.8) {
                    memStarMatches.add(body);
                    if (((Star) body).getHipId() > 0) {
                        seenHipIds.add(((Star) body).getHipId());
                    }
                }
                continue;
            }

            if (matchesInMemoryBody(body, qLower, qNormalized)) {
                addToBucket(body, solarMatches, constellationMatches, dsoMatches, satMatches, memStarMatches);
                if (body instanceof Star && ((Star) body).getHipId() > 0) {
                    seenHipIds.add(((Star) body).getHipId());
                }
            }
        }

        // Guarantee all 15 Solar System bodies (Sun, Moon, 8 planets + 5 dwarf planets:
        // Ceres, Pluto, Haumea, Makemake, Eris) are always searchable in memory.
        if (seenSolarIds.size() < SolarSystemCalculator.SOLAR_SYSTEM_BODY_COUNT) {
            List<CelestialBody> fallbackSolar = SolarSystemCalculator.createAllSolarSystemBodies(
                    latDeg, lonDeg, altMeters, utcMillis
            );
            for (int i = 0; i < fallbackSolar.size(); i++) {
                CelestialBody sb = fallbackSolar.get(i);
                if (!seenSolarIds.add(sb.getId())) {
                    continue;
                }
                if (q.isEmpty() || matchesInMemoryBody(sb, qLower, qNormalized)) {
                    solarMatches.add(sb);
                }
            }
        }
    }

    private void executeUnifiedSearch(@NonNull String rawQuery) {
        int gen = searchGeneration.incrementAndGet();
        String q = rawQuery.trim();

        List<CelestialBody> solarMatches = new ArrayList<>();
        List<CelestialBody> constellationMatches = new ArrayList<>();
        List<CelestialBody> dsoMatches = new ArrayList<>();
        List<CelestialBody> satMatches = new ArrayList<>();
        List<CelestialBody> memStarMatches = new ArrayList<>();
        Set<Integer> seenHipIds = new HashSet<>();

        collectInMemoryBuckets(
                catalog, rawQuery,
                observerLatDeg, observerLonDeg, observerAltMeters, targetUtcMillis,
                solarMatches, constellationMatches, dsoMatches, satMatches, memStarMatches, seenHipIds
        );

        List<CelestialBody> immediateResults = mergeBuckets(
                solarMatches, constellationMatches, dsoMatches, satMatches, memStarMatches
        );
        applySearchResults(immediateResults);

        if (q.length() < 2 || getContext() == null || searchExecutor.isShutdown()) {
            return;
        }
        final android.content.Context appCtx = getContext().getApplicationContext();
        final double lat = observerLatDeg;
        final double lon = observerLonDeg;
        final double alt = observerAltMeters;
        final long utc = targetUtcMillis;

        searchExecutor.execute(() -> {
            AstrometricsDatabaseHelper dbHelper = AstrometricsDatabaseHelper.getInstance(appCtx);
            List<AstrometricsDatabaseHelper.StarAstrometrics> rows = dbHelper.searchStars(q, 45);
            if (gen != searchGeneration.get()) {
                return;
            }
            List<CelestialBody> dbConstellations = constellationMatches.isEmpty()
                    ? queryConstellationsFallback(dbHelper, q, lat, lon, alt, utc)
                    : constellationMatches;
            List<CelestialBody> dbDsos = dsoMatches.isEmpty()
                    ? queryDsosFallback(dbHelper, q, lat, lon, alt, utc)
                    : dsoMatches;
            List<CelestialBody> combinedStars = new ArrayList<>(memStarMatches);
            Set<String> seenTycIds = new HashSet<>();
            for (int i = 0; i < rows.size(); i++) {
                AstrometricsDatabaseHelper.StarAstrometrics r = rows.get(i);
                if (r.hipId > 0) {
                    if (!seenHipIds.add(r.hipId)) {
                        continue;
                    }
                } else if (!r.tycId.isEmpty() && !seenTycIds.add(r.tycId)) {
                    continue;
                }
                String catalogTag = r.hipId > 0
                        ? ("HIP " + r.hipId + (r.hdId > 0 ? " • HD " + r.hdId : ""))
                        : (!r.tycId.isEmpty() ? r.tycId : (r.hdId > 0 ? "HD " + r.hdId : "Catalog Star"));
                String displayName = !r.properName.isEmpty()
                        ? r.properName
                        : (!r.bayerFlam.isEmpty() ? r.bayerFlam : catalogTag);
                String desig = !r.bayerFlam.isEmpty()
                        ? (r.bayerFlam + " (" + catalogTag + ")")
                        : catalogTag;
                String starId = r.hipId > 0
                        ? ("star_hip_" + r.hipId)
                        : ("star_tyc_" + r.tycId.replace(' ', '_'));
                Star star = new Star(
                        starId,
                        r.hipId,
                        displayName,
                        r.properName,
                        desig,
                        r.raHours,
                        r.decDeg,
                        r.magnitude,
                        r.spectralClass,
                        r.distanceLy,
                        r.constellation,
                        r.description
                );
                star.updateHorizontalCoordinates(lat, lon, alt, utc);
                combinedStars.add(star);
            }
            List<CelestialBody> fullMerged = mergeBuckets(
                    solarMatches, dbConstellations, dbDsos, satMatches, combinedStars
            );
            debounceHandler.post(() -> {
                if (gen == searchGeneration.get() && isAdded()) {
                    applySearchResults(fullMerged);
                }
            });
        });
    }

    private void applySearchResults(@NonNull List<CelestialBody> results) {
        filtered.clear();
        filtered.addAll(results);
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    private static void addToBucket(
            CelestialBody body,
            List<CelestialBody> solar,
            List<CelestialBody> constellations,
            List<CelestialBody> dsos,
            List<CelestialBody> sats,
            List<CelestialBody> stars
    ) {
        if (body instanceof Sun || body instanceof Moon || body instanceof Planet) {
            solar.add(body);
        } else if (body instanceof Constellation) {
            constellations.add(body);
        } else if (body instanceof Dso) {
            dsos.add(body);
        } else if (body instanceof Satellite) {
            sats.add(body);
        } else if (body instanceof Star) {
            stars.add(body);
        }
    }

    @NonNull
    private static List<CelestialBody> mergeBuckets(
            List<CelestialBody> solar,
            List<CelestialBody> constellations,
            List<CelestialBody> dsos,
            List<CelestialBody> sats,
            List<CelestialBody> stars
    ) {
        List<CelestialBody> out = new ArrayList<>(MAX_RESULTS);
        appendUpToCap(out, solar, MAX_RESULTS);
        appendUpToCap(out, constellations, MAX_RESULTS);
        appendUpToCap(out, dsos, MAX_RESULTS);
        appendUpToCap(out, sats, MAX_RESULTS);
        appendUpToCap(out, stars, MAX_RESULTS);
        return out;
    }

    private static void appendUpToCap(List<CelestialBody> dst, List<CelestialBody> src, int cap) {
        for (int i = 0; i < src.size() && dst.size() < cap; i++) {
            dst.add(src.get(i));
        }
    }

    private static boolean isDwarfPlanetId(@Nullable String id) {
        return "planet_ceres".equals(id)
                || "planet_pluto".equals(id)
                || "planet_haumea".equals(id)
                || "planet_makemake".equals(id)
                || "planet_eris".equals(id);
    }

    @NonNull
    private static List<CelestialBody> queryConstellationsFallback(
            @NonNull AstrometricsDatabaseHelper dbHelper,
            @NonNull String rawQuery,
            double lat, double lon, double alt, long utc
    ) {
        List<CelestialBody> matches = new ArrayList<>();
        String qLike = "%" + rawQuery.trim() + "%";
        String canonicalIau = CanonicalIauRegistry.toCanonicalIau(rawQuery);
        try {
            SQLiteDatabase db = dbHelper.getDatabase();
            try (Cursor c = db.rawQuery(
                    "SELECT iau, name, english_name, ra_hours, dec_deg, magnitude, mythology "
                            + "FROM constellations_meta "
                            + "WHERE iau = ? OR iau LIKE ? OR name LIKE ? OR english_name LIKE ? "
                            + "ORDER BY name ASC LIMIT 20",
                    new String[]{canonicalIau, qLike, qLike, qLike})) {
                while (c.moveToNext()) {
                    String iau = c.getString(0);
                    Constellation con = new Constellation(
                            "const_" + iau.toLowerCase(Locale.ROOT),
                            c.getString(1), iau, c.getString(2),
                            c.getDouble(3), c.getDouble(4), c.getDouble(5), c.getString(6),
                            Collections.emptyList(), Collections.emptyList(), null
                    );
                    con.updateHorizontalCoordinates(lat, lon, alt, utc);
                    matches.add(con);
                }
            }
        } catch (Exception ignored) {
        }
        return matches;
    }

    @NonNull
    private static List<CelestialBody> queryDsosFallback(
            @NonNull AstrometricsDatabaseHelper dbHelper,
            @NonNull String rawQuery,
            double lat, double lon, double alt, long utc
    ) {
        List<CelestialBody> matches = new ArrayList<>();
        String qLike = "%" + rawQuery.trim() + "%";
        try {
            SQLiteDatabase db = dbHelper.getDatabase();
            try (Cursor c = db.rawQuery(
                    "SELECT id, name, designation, dso_type, ra_hours, dec_deg, magnitude, size_arcmin, description "
                            + "FROM dsos_meta "
                            + "WHERE name LIKE ? OR designation LIKE ? OR dso_type LIKE ? "
                            + "ORDER BY magnitude ASC LIMIT 25",
                    new String[]{qLike, qLike, qLike})) {
                while (c.moveToNext()) {
                    Dso dso = new Dso(
                            c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                            c.getDouble(4), c.getDouble(5), c.getDouble(6), c.getDouble(7), c.getString(8)
                    );
                    dso.updateHorizontalCoordinates(lat, lon, alt, utc);
                    matches.add(dso);
                }
            }
        } catch (Exception ignored) {
        }
        return matches;
    }

    private static boolean matchesInMemoryBody(
            @NonNull CelestialBody body,
            @NonNull String qLower,
            @NonNull String qNormalized
    ) {
        String name = body.getName().toLowerCase(Locale.ROOT);
        if (name.contains(qLower) || body.getBodyType().name().toLowerCase(Locale.ROOT).contains(qLower)) {
            return true;
        }
        if (body instanceof Moon && ("phase".contains(qLower) || ((Moon) body).getPhaseName().toLowerCase(Locale.ROOT).contains(qLower))) {
            return true;
        }
        if (body instanceof Planet) {
            if ("solar".contains(qLower) || "planets".contains(qLower)) {
                return true;
            }
            if (isDwarfPlanetId(body.getId()) && ("dwarf".contains(qLower) || "dwarf planets".contains(qLower))) {
                return true;
            }
        }
        if (body instanceof Constellation) {
            Constellation c = (Constellation) body;
            String qIau = CanonicalIauRegistry.toCanonicalIau(qLower);
            return c.getAbbreviation().toLowerCase(Locale.ROOT).contains(qLower)
                    || (!qIau.isEmpty() && c.getAbbreviation().equalsIgnoreCase(qIau))
                    || c.getEnglishName().toLowerCase(Locale.ROOT).contains(qLower)
                    || "constellations".contains(qLower);
        }
        if (body instanceof Dso) {
            Dso d = (Dso) body;
            String humanType = d.getHumanTypeLabel().toLowerCase(Locale.ROOT);
            return d.getDesignation().toLowerCase(Locale.ROOT).contains(qLower)
                    || humanType.contains(qLower)
                    || (d.isGalaxy() && "galaxies".contains(qLower));
        }
        if (body instanceof Satellite) {
            Satellite sat = (Satellite) body;
            return sat.getCategory().toLowerCase(Locale.ROOT).contains(qLower)
                    || String.valueOf(sat.getNoradId()).contains(qLower);
        }
        if (body instanceof Star) {
            Star s = (Star) body;
            String desig = s.getDesignation() != null ? s.getDesignation().toLowerCase(Locale.ROOT) : "";
            String proper = s.getProperName().toLowerCase(Locale.ROOT);
            String hipStr = s.getHipId() > 0 ? ("hip " + s.getHipId()) : "";
            return proper.contains(qLower)
                    || desig.contains(qLower)
                    || desig.contains(qNormalized)
                    || hipStr.contains(qLower);
        }
        return false;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        debounceHandler.removeCallbacksAndMessages(null);
        searchExecutor.shutdownNow();
    }
}
