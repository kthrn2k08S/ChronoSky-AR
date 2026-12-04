package com.kthrn2k08s.chronosky.data;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.kthrn2k08s.chronosky.domain.CelestialBody;
import com.kthrn2k08s.chronosky.domain.Constellation;
import com.kthrn2k08s.chronosky.domain.Dso;
import com.kthrn2k08s.chronosky.domain.Satellite;
import com.kthrn2k08s.chronosky.domain.Star;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dual-mode repository enforcing an offline-first core while optionally querying
 * public open-access astronomy & airspace APIs (SIMBAD TAP, CDS HiPS2FITS DSS2, OpenSky)
 * only when the synchronized Online Mode toggle is explicitly enabled by the user.
 * All fetched metadata and deep-sky imagery are cached locally in SQLite + disk.
 */
public final class OnlineEnrichmentRepository {

    public interface Callback {
        void onEnrichmentReady(@Nullable AstrometricsDatabaseHelper.RemoteCacheEntry entry, boolean fromNetwork);
    }

    private static final long SIMBAD_CACHE_TTL_MS = 7L * 24L * 3600L * 1000L;
    private static final long OPENSKY_CACHE_TTL_MS = 5L * 60L * 1000L;

    private final Context appContext;
    private final AstrometricsDatabaseHelper dbHelper;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public OnlineEnrichmentRepository(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.dbHelper = AstrometricsDatabaseHelper.getInstance(appContext);
    }

    public void fetchOrLoadCached(
            @NonNull CelestialBody body,
            boolean onlineModeEnabled,
            double observerLatDeg,
            double observerLonDeg,
            @NonNull Callback callback
    ) {
        executor.execute(() -> {
            String cacheKey = buildCacheKey(body);
            AstrometricsDatabaseHelper.RemoteCacheEntry cached = dbHelper.getRemoteCache(cacheKey);
            long now = System.currentTimeMillis();
            long ttl = (body instanceof Satellite) ? OPENSKY_CACHE_TTL_MS : SIMBAD_CACHE_TTL_MS;

            boolean hasValidImage = cached == null || cached.imagePath.isEmpty() || new File(cached.imagePath).exists();
            if (cached != null && hasValidImage && (!onlineModeEnabled || (now - cached.updatedAtMs) < ttl)) {
                callback.onEnrichmentReady(cached, false);
                return;
            }

            if (!onlineModeEnabled || !isNetworkConnected()) {
                callback.onEnrichmentReady(cached, false);
                return;
            }

            AstrometricsDatabaseHelper.RemoteCacheEntry fresh = null;
            if (body instanceof Satellite) {
                fresh = fetchOpenSkyAndCelestrak((Satellite) body, cacheKey, observerLatDeg, observerLonDeg, now);
            } else {
                fresh = fetchSimbadAndDeepSkyCutout(body, cacheKey, now);
            }

            if (fresh != null) {
                dbHelper.upsertRemoteCache(fresh);
                callback.onEnrichmentReady(fresh, true);
            } else {
                callback.onEnrichmentReady(cached, false);
            }
        });
    }

    private String buildCacheKey(@NonNull CelestialBody body) {
        if (body instanceof Star && ((Star) body).getHipId() > 0) {
            return "star_hip_" + ((Star) body).getHipId();
        }
        return "body_" + body.getId().replaceAll("[^a-zA-Z0-9_]", "_");
    }

    @Nullable
    private AstrometricsDatabaseHelper.RemoteCacheEntry fetchSimbadAndDeepSkyCutout(
            CelestialBody body,
            String cacheKey,
            long nowMs
    ) {
        String simbadIdent = resolveSimbadIdentifier(body);
        double[] raDecDeg = resolveRaDecDeg(body);
        if (simbadIdent == null && raDecDeg == null) {
            return null;
        }

        String mainId = "";
        String objectType = "";
        String spectralType = "";
        String parallax = "";
        String radialVelocity = "";
        String summary = "";

        try {
            if (simbadIdent != null) {
                String adql = "SELECT TOP 1 b.main_id, b.otype_txt, b.sp_type, b.plx_value, b.rvz_radvel "
                        + "FROM ident i JOIN basic b ON i.oidref = b.oid "
                        + "WHERE i.id = '" + simbadIdent.replace("'", "") + "'";
                String url = "https://simbad.cds.unistra.fr/simbad/sim-tap/sync?request=doQuery&lang=adql&format=json&query="
                        + URLEncoder.encode(adql, "UTF-8");
                String raw = httpGetText(url);
                if (raw != null) {
                    JSONObject json = new JSONObject(raw);
                    JSONArray data = json.optJSONArray("data");
                    if (data != null && data.length() > 0) {
                        JSONArray row = data.getJSONArray(0);
                        mainId = optStringCell(row, 0);
                        objectType = optStringCell(row, 1);
                        spectralType = optStringCell(row, 2);
                        parallax = row.isNull(3) ? "" : String.format(Locale.US, "%.2f mas", row.optDouble(3));
                        radialVelocity = row.isNull(4) ? "" : String.format(Locale.US, "%.2f km/s", row.optDouble(4));
                        summary = String.format(
                                Locale.US,
                                "SIMBAD ID: %s • Class: %s%s%s",
                                mainId.isEmpty() ? simbadIdent : mainId,
                                objectType.isEmpty() ? "Astronomical Source" : objectType,
                                parallax.isEmpty() ? "" : " • Parallax " + parallax,
                                radialVelocity.isEmpty() ? "" : " • RV " + radialVelocity
                        );
                    }
                }
            }
        } catch (Exception ignored) {
        }

        String imagePath = "";
        if (raDecDeg != null) {
            double fovDeg = (body instanceof Dso) ? 0.55 : ((body instanceof Constellation) ? 8.0 : 0.25);
            String hipsUrl = String.format(
                    Locale.US,
                    "https://alasky.cds.unistra.fr/hips-to-fits/hips2fits?hips=CDS/P/DSS2/color&ra=%.5f&dec=%.5f&fov=%.2f&width=480&height=260&format=jpg",
                    raDecDeg[0], raDecDeg[1], fovDeg
            );
            imagePath = downloadAndCacheImage(hipsUrl, cacheKey + "_dss2.jpg");
        }

        if (summary.isEmpty() && imagePath.isEmpty()) {
            return null;
        }
        if (summary.isEmpty()) {
            summary = "DSS2 optical color survey cutout cached from CDS HiPS2FITS.";
        }
        return new AstrometricsDatabaseHelper.RemoteCacheEntry(
                cacheKey, "SIMBAD + DSS2", objectType, spectralType, parallax, radialVelocity,
                summary, imagePath, nowMs
        );
    }

    @Nullable
    private AstrometricsDatabaseHelper.RemoteCacheEntry fetchOpenSkyAndCelestrak(
            Satellite sat,
            String cacheKey,
            double observerLatDeg,
            double observerLonDeg,
            long nowMs
    ) {
        StringBuilder summary = new StringBuilder();
        try {
            double d = 3.0;
            String openSkyUrl = String.format(
                    Locale.US,
                    "https://opensky-network.org/api/states/all?lamin=%.3f&lomin=%.3f&lamax=%.3f&lomax=%.3f",
                    observerLatDeg - d, observerLonDeg - d, observerLatDeg + d, observerLonDeg + d
            );
            String raw = httpGetText(openSkyUrl);
            if (raw != null) {
                JSONObject obj = new JSONObject(raw);
                JSONArray states = obj.optJSONArray("states");
                int activeCount = states != null ? states.length() : 0;
                summary.append(String.format(
                        Locale.US,
                        "OpenSky Live Airspace (±3°): %d active ADS-B transponders nearby. ",
                        activeCount
                ));
            }
        } catch (Exception ignored) {
        }

        try {
            String gpUrl = "https://celestrak.org/NORAD/elements/gp.php?CATNR=" + sat.getNoradId() + "&FORMAT=json";
            String rawGp = httpGetText(gpUrl);
            if (rawGp != null && rawGp.startsWith("[")) {
                JSONArray arr = new JSONArray(rawGp);
                if (arr.length() > 0) {
                    JSONObject gp = arr.getJSONObject(0);
                    summary.append(String.format(
                            Locale.US,
                            "CelesTrak GP Epoch: %s • Mean Motion: %.4f rev/d.",
                            gp.optString("EPOCH", ""),
                            gp.optDouble("MEAN_MOTION", sat.getMeanMotionRevPerDay())
                    ));
                }
            }
        } catch (Exception ignored) {
        }

        if (summary.length() == 0) {
            return null;
        }
        return new AstrometricsDatabaseHelper.RemoteCacheEntry(
                cacheKey, "OpenSky + CelesTrak", "Orbital / Airspace", "", "",
                String.format(Locale.US, "%.2f km/s", sat.getVelocityKmS()),
                summary.toString(), "", nowMs
        );
    }

    @Nullable
    private String resolveSimbadIdentifier(CelestialBody body) {
        if (body instanceof Star) {
            Star s = (Star) body;
            if (s.getHipId() > 0) {
                return "HIP " + s.getHipId();
            }
            return s.getName();
        }
        if (body instanceof Dso) {
            Dso d = (Dso) body;
            return d.getDesignation();
        }
        return null;
    }

    @Nullable
    private double[] resolveRaDecDeg(CelestialBody body) {
        if (body instanceof Star) {
            Star s = (Star) body;
            return new double[]{s.getRaHours() * 15.0, s.getDecDeg()};
        }
        if (body instanceof Dso) {
            Dso d = (Dso) body;
            return new double[]{d.getRaHours() * 15.0, d.getDecDeg()};
        }
        if (body instanceof Constellation) {
            Constellation c = (Constellation) body;
            return new double[]{c.getCenterRaHours() * 15.0, c.getCenterDecDeg()};
        }
        return null;
    }

    @Nullable
    private String httpGetText(String urlString) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(6500);
            conn.setRequestProperty("User-Agent", "ChronoSkyAR-Android/3.0.0");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private String downloadAndCacheImage(String urlString, String fileName) {
        HttpURLConnection conn = null;
        try {
            File cacheDir = new File(appContext.getCacheDir(), "sky_images");
            if (!cacheDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                cacheDir.mkdirs();
            }
            File outFile = new File(cacheDir, fileName);
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(7500);
            conn.setRequestProperty("User-Agent", "ChronoSkyAR-Android/3.0.0");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return "";
            }
            try (InputStream is = conn.getInputStream();
                 FileOutputStream fos = new FileOutputStream(outFile)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) != -1) {
                    fos.write(buf, 0, n);
                }
                fos.flush();
            }
            return outFile.length() > 512L ? outFile.getAbsolutePath() : "";
        } catch (Exception e) {
            return "";
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private boolean isNetworkConnected() {
        ConnectivityManager cm = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return false;
        }
        Network active = cm.getActiveNetwork();
        if (active == null) {
            return false;
        }
        NetworkCapabilities caps = cm.getNetworkCapabilities(active);
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private static String optStringCell(JSONArray row, int idx) {
        if (idx >= row.length() || row.isNull(idx)) {
            return "";
        }
        return row.optString(idx, "").trim();
    }

    public void shutdown() {
        executor.shutdownNow();
    }
}
