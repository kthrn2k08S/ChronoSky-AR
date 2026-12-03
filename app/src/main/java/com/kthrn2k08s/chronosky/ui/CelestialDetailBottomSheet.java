package com.kthrn2k08s.chronosky.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.kthrn2k08s.chronosky.R;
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

/**
 * Material 3 Bottom Sheet displaying rich, card-formatted astronomical and orbital telemetry
 * for Planets, Constellations, Stars, and the tracked Space Station / Satellites.
 */
public class CelestialDetailBottomSheet extends BottomSheetDialogFragment {

    public interface OnGuideTargetListener {
        void onGuideTargetRequested(String bodyId, boolean enableGuidance);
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

    private static final DateTimeFormatter EPOCH_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.US).withZone(ZoneOffset.UTC);

    private OnGuideTargetListener guideTargetListener;

    public static CelestialDetailBottomSheet newInstance(@NonNull CelestialBody body, boolean isCurrentlyGuided) {
        CelestialDetailBottomSheet sheet = new CelestialDetailBottomSheet();
        Bundle args = new Bundle();
        args.putString(ARG_ID, body.getId());
        args.putString(ARG_TITLE, body.getName());
        args.putString(ARG_TYPE, body.getBodyType().name());
        args.putBoolean(ARG_IS_GUIDED, isCurrentlyGuided);
        args.putBoolean(ARG_ABOVE_HORIZON, body.isVisibleAboveHorizon());
        args.putString(ARG_AZ, String.format(Locale.US, "%.1f°", body.getAzimuthDeg()));
        args.putString(ARG_EL, String.format(Locale.US, "%+.1f°", body.getElevationDeg()));
        args.putString(ARG_MAG, String.format(Locale.US, "%.2f", body.getMagnitude()));
        args.putString(ARG_DESCRIPTION, body.getDescription());

        if (body instanceof Star) {
            Star s = (Star) body;
            args.putString(ARG_SUBTITLE, s.getDesignation() + " • " + s.getConstellation());
            args.putString(ARG_HEADER, "STELLAR ASTROMETRY");
            args.putString(ARG_METRICS, String.format(
                    Locale.US,
                    "Right Ascension : %.4f h\nDeclination     : %+.4f°\nSpectral Class  : %s\nDistance        : %.2f light-years",
                    s.getRaHours(), s.getDecDeg(), s.getSpectralType(), s.getDistanceLightYears()
            ));
        } else if (body instanceof Constellation) {
            Constellation c = (Constellation) body;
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
            args.putString(ARG_SUBTITLE, "Earth's Natural Satellite");
            args.putString(ARG_HEADER, "LUNAR EPHEMERIS");
            args.putString(ARG_METRICS, String.format(
                    Locale.US,
                    "Right Ascension : %.4f h\nDeclination     : %+.4f°\nIllumination    : %.1f%%",
                    moon.getRaHours(), moon.getDecDeg(), moon.getIlluminationPercent()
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

    public void setOnGuideTargetListener(@Nullable OnGuideTargetListener listener) {
        this.guideTargetListener = listener;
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
        boolean isGuided = args.getBoolean(ARG_IS_GUIDED, false);
        boolean aboveHorizon = args.getBoolean(ARG_ABOVE_HORIZON, true);

        ((TextView) view.findViewById(R.id.tvDetailTitle)).setText(args.getString(ARG_TITLE, ""));
        ((TextView) view.findViewById(R.id.tvDetailTypeBadge)).setText(args.getString(ARG_TYPE, ""));
        ((TextView) view.findViewById(R.id.tvDetailSubtitle)).setText(args.getString(ARG_SUBTITLE, ""));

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
        ((TextView) view.findViewById(R.id.tvDetailMetrics)).setText(args.getString(ARG_METRICS, ""));
        ((TextView) view.findViewById(R.id.tvDetailDescription)).setText(args.getString(ARG_DESCRIPTION, ""));

        MaterialButton btnGuide = view.findViewById(R.id.btnGuideTarget);
        btnGuide.setText(isGuided ? "Clear Target Guidance" : "Activate Target Finder Arrow");
        btnGuide.setOnClickListener(v -> {
            if (guideTargetListener != null) {
                guideTargetListener.onGuideTargetRequested(bodyId, !isGuided);
            }
            dismiss();
        });
    }
}
