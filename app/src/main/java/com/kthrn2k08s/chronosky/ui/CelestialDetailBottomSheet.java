package com.kthrn2k08s.chronosky.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.kthrn2k08s.chronosky.R;
import com.kthrn2k08s.chronosky.data.AstrometricsDatabaseHelper;
import com.kthrn2k08s.chronosky.data.OnlineEnrichmentRepository;
import com.kthrn2k08s.chronosky.domain.CelestialBody;
import com.kthrn2k08s.chronosky.domain.Constellation;
import com.kthrn2k08s.chronosky.domain.Dso;
import com.kthrn2k08s.chronosky.domain.Moon;
import com.kthrn2k08s.chronosky.domain.Planet;
import com.kthrn2k08s.chronosky.domain.Satellite;
import com.kthrn2k08s.chronosky.domain.Star;
import com.kthrn2k08s.chronosky.domain.Sun;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Material 3 Bottom Sheet displaying rich, SQLite-backed astronomical and orbital telemetry
 * for Stars, Constellations, Deep Sky Objects, Planets, Sun, Moon, and Satellites, plus
 * synchronized Online Mode enrichment (SIMBAD TAP, DSS2 imagery, OpenSky) with local caching.
 */
public class CelestialDetailBottomSheet extends BottomSheetDialogFragment {

    public interface OnGuideTargetListener {
        void onGuideTargetRequested(String bodyId, boolean enableGuidance);
    }

    public interface OnOnlineModeSyncListener {
        void onOnlineModeToggled(boolean enabled);
    }

    private static final String ARG_ID = "id";
    private static final String ARG_TITLE = "title";
    private static final String ARG_TYPE = "type";
    private static final String ARG_SUBTITLE = "subtitle";
    private static final String ARG_ABOVE_HORIZON = "above_horizon";
    private static final String ARG_AZ = "az";
    private static final String ARG_EL = "el";
    private static final String ARG_MAG = "mag";
    private static final String ARG_HEADER = "telemetry_header";
    private static final String ARG_METRICS = "metrics";
    private static final String ARG_DESCRIPTION = "description";
    private static final String ARG_IS_GUIDED = "is_guided";
    private static final String ARG_HIP_ID = "hip_id";
    private static final String ARG_IAU_CODE = "iau_code";
    private static final String ARG_ONLINE_ENABLED = "online_enabled";
    private static final String ARG_OBS_LAT = "obs_lat";
    private static final String ARG_OBS_LON = "obs_lon";

    private static final DateTimeFormatter EPOCH_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.US).withZone(ZoneOffset.UTC);

    private OnGuideTargetListener guideTargetListener;
    private OnOnlineModeSyncListener onlineSyncListener;
    @Nullable
    private CelestialBody boundBody;
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor();
    @Nullable
    private OnlineEnrichmentRepository onlineRepo;

    public static CelestialDetailBottomSheet newInstance(
            @NonNull CelestialBody body,
            boolean isCurrentlyGuided,
            boolean onlineModeEnabled,
            double observerLatDeg,
            double observerLonDeg
    ) {
        CelestialDetailBottomSheet sheet = new CelestialDetailBottomSheet();
        sheet.boundBody = body;

        Bundle args = new Bundle();
        args.putString(ARG_ID, body.getId());
        args.putString(ARG_TITLE, body.getName());
        args.putString(ARG_TYPE, body.getBodyType().name());
        args.putBoolean(ARG_IS_GUIDED, isCurrentlyGuided);
        args.putBoolean(ARG_ONLINE_ENABLED, onlineModeEnabled);
        args.putDouble(ARG_OBS_LAT, observerLatDeg);
        args.putDouble(ARG_OBS_LON, observerLonDeg);
        args.putBoolean(ARG_ABOVE_HORIZON, body.isVisibleAboveHorizon());
        args.putString(ARG_AZ, String.format(Locale.US, "%.1f°", body.getAzimuthDeg()));
        args.putString(ARG_EL, String.format(Locale.US, "%+.1f°", body.getElevationDeg()));
        args.putString(ARG_MAG, String.format(Locale.US, "%.2f", body.getMagnitude()));
        args.putString(ARG_DESCRIPTION, body.getDescription());

        if (body instanceof Star) {
            Star s = (Star) body;
            args.putInt(ARG_HIP_ID, s.getHipId());
            args.putString(ARG_SUBTITLE, s.getDesignation() + " • " + s.getConstellation());
            args.putString(ARG_HEADER, "STELLAR ASTROMETRY");
            args.putString(ARG_METRICS, String.format(
                    Locale.US,
                    "Right Ascension : %.4f h\nDeclination     : %+.4f°\nSpectral Class  : %s\nDistance        : %.2f light-years",
                    s.getRaHours(), s.getDecDeg(), s.getSpectralType(), s.getDistanceLightYears()
            ));
        } else if (body instanceof Constellation) {
            Constellation c = (Constellation) body;
            args.putString(ARG_IAU_CODE, c.getAbbreviation());
            args.putString(ARG_SUBTITLE, "IAU Code: " + c.getAbbreviation() + " • Sky Asterism");
            args.putString(ARG_HEADER, "CONSTELLATION GEOMETRY");
            args.putString(ARG_METRICS, String.format(
                    Locale.US,
                    "Center RA       : %.2f h\nCenter Dec      : %+.2f°\nPrimary Stars   : %d nodes\nStick Segments  : %d edges",
                    c.getCenterRaHours(), c.getCenterDecDeg(), c.getNodes().size(), c.getEdges().size()
            ));
        } else if (body instanceof Dso) {
            Dso dso = (Dso) body;
            args.putString(ARG_SUBTITLE, dso.getDesignation() + " • " + dso.getHumanTypeLabel());
            args.putString(ARG_HEADER, "DEEP SKY ASTROMETRY");
            args.putString(ARG_METRICS, String.format(
                    Locale.US,
                    "Right Ascension : %.4f h\nDeclination     : %+.4f°\nAngular Size    : %.1f arcmin\nCatalog ID      : %s",
                    dso.getRaHours(), dso.getDecDeg(), dso.getSizeArcmin(), dso.getDesignation()
            ));
        } else if (body instanceof Planet) {
            Planet p = (Planet) body;
            args.putString(ARG_SUBTITLE, "Solar System Planet • Ecliptic Plane");
            args.putString(ARG_HEADER, "PLANETARY EPHEMERIS");
            args.putString(ARG_METRICS, String.format(
                    Locale.US,
                    "Geocentric RA   : %.4f h\nGeocentric Dec  : %+.4f°\nEarth Distance  : %.3f AU\nSemi-Major Axis : %.3f AU\nOrbital Period  : %.2f days\nDiameter        : %,d km\nKnown Moons     : %d\nMean Temp       : %d °C",
                    p.getRaHours(), p.getDecDeg(), p.getDistanceAu(), p.getSemiMajorAxisAu(),
                    p.getOrbitalPeriodDays(), p.getDiameterKm(), p.getMoonsCount(), p.getMeanTempC()
            ));
        } else if (body instanceof Sun) {
            Sun sun = (Sun) body;
            args.putString(ARG_SUBTITLE, "G2V Star • Solar System Anchor");
            args.putString(ARG_HEADER, "SOLAR EPHEMERIS");
            args.putString(ARG_METRICS, String.format(
                    Locale.US,
                    "Right Ascension : %.4f h\nDeclination     : %+.4f°\nEcliptic Lon    : %.2f°\nEarth Distance  : %.5f AU",
                    sun.getRaHours(), sun.getDecDeg(), sun.getEclipticLonDeg(), sun.getDistanceAu()
            ));
        } else if (body instanceof Moon) {
            Moon moon = (Moon) body;
            args.putString(ARG_SUBTITLE, moon.getPhaseName() + " • " + (moon.isWaxing() ? "Waxing Cycle" : "Waning Cycle"));
            args.putString(ARG_HEADER, "TOPOCENTRIC LUNAR EPHEMERIS");
            args.putString(ARG_METRICS, String.format(
                    Locale.US,
                    "Phase           : %s\nIllumination    : %.1f%%\nElongation      : %.1f°\nLimb Angle      : %.1f° (from Zenith)\nEarth Distance  : %,.0f km\nRight Ascension : %.4f h\nDeclination     : %+.4f°",
                    moon.getPhaseName(),
                    moon.getIlluminationPercent(),
                    moon.getElongationDeg(),
                    moon.getBrightLimbAngleFromZenithDeg(),
                    moon.getDistanceKm(),
                    moon.getRaHours(),
                    moon.getDecDeg()
            ));
        } else if (body instanceof Satellite) {
            Satellite sat = (Satellite) body;
            args.putString(ARG_SUBTITLE, sat.getCategory() + " • " + sat.getAgency());
            args.putString(ARG_HEADER, "KEPLERIAN TLE PROPAGATION");
            String epochStr = EPOCH_FMT.format(Instant.ofEpochMilli(sat.getEpochMillis()));
            args.putString(ARG_METRICS, String.format(
                    Locale.US,
                    "NORAD Catalog   : #%d\nAltitude        : %.1f km\nSlant Range     : %.1f km\nOrbital Speed   : %.2f km/s\nInclination     : %.4f°\nMean Motion     : %.4f rev/day\nTLE Epoch       : %s",
                    sat.getNoradId(),
                    sat.getAltitudeKm(),
                    sat.getSlantRangeKm(),
                    sat.getVelocityKmS(),
                    sat.getInclinationDeg(),
                    sat.getMeanMotionRevPerDay(),
                    epochStr
            ));
        }

        sheet.setArguments(args);
        return sheet;
    }

    public static CelestialDetailBottomSheet newInstance(@NonNull CelestialBody body, boolean isCurrentlyGuided) {
        return newInstance(body, isCurrentlyGuided, false, 0.0, 0.0);
    }

    public void setOnGuideTargetListener(@Nullable OnGuideTargetListener listener) {
        this.guideTargetListener = listener;
    }

    public void setOnOnlineModeSyncListener(@Nullable OnOnlineModeSyncListener listener) {
        this.onlineSyncListener = listener;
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
        return inflater.inflate(R.layout.bottom_sheet_celestial_detail, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Bundle args = getArguments();
        if (args == null) {
            return;
        }
        String bodyId = args.getString(ARG_ID, "");
        String bodyType = args.getString(ARG_TYPE, "");
        int hipId = args.getInt(ARG_HIP_ID, 0);
        String iauCode = args.getString(ARG_IAU_CODE, "");
        boolean isGuided = args.getBoolean(ARG_IS_GUIDED, false);
        boolean onlineEnabled = args.getBoolean(ARG_ONLINE_ENABLED, false);
        double obsLat = args.getDouble(ARG_OBS_LAT, 0.0);
        double obsLon = args.getDouble(ARG_OBS_LON, 0.0);
        boolean aboveHorizon = args.getBoolean(ARG_ABOVE_HORIZON, true);

        TextView tvTitle = view.findViewById(R.id.tvDetailTitle);
        TextView tvSubtitle = view.findViewById(R.id.tvDetailSubtitle);
        TextView tvMetrics = view.findViewById(R.id.tvDetailMetrics);
        TextView tvDescription = view.findViewById(R.id.tvDetailDescription);
        TextView tvOnlineBadge = view.findViewById(R.id.tvOnlineSourceBadge);
        TextView tvOnlineMeta = view.findViewById(R.id.tvOnlineMeta);
        ImageView ivCutout = view.findViewById(R.id.ivDeepSkyCutout);
        MaterialSwitch switchOnline = view.findViewById(R.id.switchDetailOnlineMode);

        tvTitle.setText(args.getString(ARG_TITLE, ""));
        ((TextView) view.findViewById(R.id.tvDetailTypeBadge)).setText(bodyType);
        tvSubtitle.setText(args.getString(ARG_SUBTITLE, ""));

        TextView tvHorizon = view.findViewById(R.id.tvHorizonStatus);
        tvHorizon.setText(aboveHorizon ? "● ABOVE HORIZON" : "○ BELOW HORIZON");
        tvHorizon.setTextColor(ContextCompat.getColor(
                requireContext(),
                aboveHorizon ? R.color.orbital_emerald : R.color.starlight_muted
        ));

        ((TextView) view.findViewById(R.id.tvMetricAzimuth)).setText(args.getString(ARG_AZ, "---"));
        ((TextView) view.findViewById(R.id.tvMetricElevation)).setText(args.getString(ARG_EL, "---"));
        ((TextView) view.findViewById(R.id.tvMetricMagnitude)).setText(args.getString(ARG_MAG, "---"));
        ((TextView) view.findViewById(R.id.tvTelemetryHeader)).setText(args.getString(ARG_HEADER, "TELEMETRY"));
        tvMetrics.setText(args.getString(ARG_METRICS, ""));
        tvDescription.setText(args.getString(ARG_DESCRIPTION, ""));

        onlineRepo = new OnlineEnrichmentRepository(requireContext());

        // Async offline SQLite astrometric enrichment (prevents thin info cards)
        dbExecutor.execute(() -> {
            AstrometricsDatabaseHelper db = AstrometricsDatabaseHelper.getInstance(requireContext());
            if ("STAR".equals(bodyType)) {
                AstrometricsDatabaseHelper.StarAstrometrics ast = null;
                if (hipId > 0) {
                    ast = db.getStarByHip(hipId);
                } else if (bodyId.startsWith("star_tyc_")) {
                    ast = db.getStarByTyc(bodyId.substring("star_tyc_".length()).replace('_', ' '));
                }
                if (ast != null && isAdded()) {
                    final AstrometricsDatabaseHelper.StarAstrometrics found = ast;
                    requireActivity().runOnUiThread(() -> {
                        String catalogId = found.hipId > 0
                                ? "HIP " + found.hipId
                                : (!found.tycId.isEmpty() ? found.tycId : "Tycho-2");
                        String subtitleName = !found.properName.isEmpty()
                                ? (!found.bayerFlam.isEmpty() ? found.bayerFlam : catalogId)
                                : (!found.bayerFlam.isEmpty() ? found.bayerFlam : catalogId);
                        tvSubtitle.setText(subtitleName + " • " + found.constellation);
                        String distLine = found.distanceLy > 0.0
                                ? String.format(Locale.US, "%.1f light-years", found.distanceLy)
                                : "Tycho-2 Astrometric Position";
                        tvMetrics.setText(String.format(
                                Locale.US,
                                "Right Ascension : %.4f h\nDeclination     : %+.4f°\nSpectral Class  : %s (B-V %+.2f)\nPhotosphere     : %,d K\nDistance        : %s\nAbs. Magnitude  : %+.2f (%.2f L☉)\nRadial Velocity : %+.1f km/s",
                                found.raHours, found.decDeg, found.spectralClass, found.colorIndexBv,
                                found.effectiveTempK, distLine, found.absMag, found.luminositySolar, found.radialVelKms
                        ));
                        tvDescription.setText(found.description);
                    });
                }
            } else if ("CONSTELLATION".equals(bodyType) && !iauCode.isEmpty()) {
                String myth = db.getConstellationMythology(iauCode);
                if (myth != null && !myth.isEmpty() && isAdded()) {
                    requireActivity().runOnUiThread(() -> tvDescription.setText(myth));
                }
            } else if ("DSO".equals(bodyType) && !bodyId.isEmpty()) {
                String dsoDesc = db.getDsoDescription(bodyId);
                if (dsoDesc != null && !dsoDesc.isEmpty() && isAdded()) {
                    requireActivity().runOnUiThread(() -> tvDescription.setText(dsoDesc));
                }
            }
        });

        // Synchronized Online Toggle Switch inside Detail Sheet
        switchOnline.setChecked(onlineEnabled);
        triggerOnlineLookup(onlineEnabled, obsLat, obsLon, tvOnlineBadge, tvOnlineMeta, ivCutout);
        switchOnline.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (onlineSyncListener != null) {
                onlineSyncListener.onOnlineModeToggled(isChecked);
            }
            triggerOnlineLookup(isChecked, obsLat, obsLon, tvOnlineBadge, tvOnlineMeta, ivCutout);
        });

        MaterialButton btnGuide = view.findViewById(R.id.btnGuideTarget);
        btnGuide.setText(isGuided ? "Clear Target Guidance" : "Activate Target Finder Arrow");
        btnGuide.setOnClickListener(v -> {
            if (guideTargetListener != null) {
                guideTargetListener.onGuideTargetRequested(bodyId, !isGuided);
            }
            dismiss();
        });
    }

    private void triggerOnlineLookup(
            boolean onlineEnabled,
            double obsLat,
            double obsLon,
            TextView tvBadge,
            TextView tvMeta,
            ImageView ivCutout
    ) {
        if (onlineRepo == null || boundBody == null) {
            return;
        }
        tvBadge.setText(onlineEnabled ? "SYNCING SIMBAD / DSS2…" : "OFFLINE SQLITE CORE");
        onlineRepo.fetchOrLoadCached(boundBody, onlineEnabled, obsLat, obsLon, (entry, fromNetwork) -> {
            if (!isAdded()) {
                return;
            }
            if (entry == null) {
                requireActivity().runOnUiThread(() -> {
                    if (!isAdded()) {
                        return;
                    }
                    ivCutout.setVisibility(View.GONE);
                    tvBadge.setText(onlineEnabled ? "ONLINE (NO REMOTE DATA)" : "OFFLINE SQLITE CORE");
                    tvMeta.setText(onlineEnabled
                            ? "No extended record returned from remote archive (device may be offline)."
                            : "Offline core active. Toggle Online API above or on HUD to fetch DSS2 cutouts & SIMBAD metadata.");
                });
                return;
            }
            if (!dbExecutor.isShutdown()) {
                dbExecutor.execute(() -> {
                    final Bitmap decodedCutout = !entry.imagePath.isEmpty()
                            ? BitmapFactory.decodeFile(entry.imagePath)
                            : null;
                    if (!isAdded()) {
                        return;
                    }
                    requireActivity().runOnUiThread(() -> {
                        if (!isAdded()) {
                            return;
                        }
                        tvBadge.setText(fromNetwork ? ("ONLINE SYNC • " + entry.source) : ("CACHED LOCAL • " + entry.source));
                        tvMeta.setText(entry.extendedSummary);
                        if (decodedCutout != null) {
                            ivCutout.setImageBitmap(decodedCutout);
                            ivCutout.setVisibility(View.VISIBLE);
                        } else {
                            ivCutout.setVisibility(View.GONE);
                        }
                    });
                });
            }
        });
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        dbExecutor.shutdownNow();
        if (onlineRepo != null) {
            onlineRepo.shutdown();
        }
    }
}
