package com.kthrn2k08s.chronosky.data;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;

/**
 * Offline-first SQLite engine backed by pre-populated {@code assets/chronosky_astrometrics.db}
 * containing HYG Hipparcos/Tycho-2 star astrometrics (parallax distance, spectral class,
 * effective Kelvin temperature, luminosity), 88 IAU constellation mythologies, 3,403 DSOs,
 * and a persistent local cache for optional Online Mode queries.
 */
public final class AstrometricsDatabaseHelper {

    public static final class StarAstrometrics {
        public final int hipId;
        public final String properName;
        public final String bayerFlam;
        public final String constellation;
        public final double raHours;
        public final double decDeg;
        public final double magnitude;
        public final double absMag;
        public final String spectralClass;
        public final double colorIndexBv;
        public final int effectiveTempK;
        public final double distanceLy;
        public final double luminositySolar;
        public final double radialVelKms;
        public final String description;

        StarAstrometrics(
                int hipId, String properName, String bayerFlam, String constellation,
                double raHours, double decDeg, double magnitude, double absMag,
                String spectralClass, double colorIndexBv, int effectiveTempK,
                double distanceLy, double luminositySolar, double radialVelKms, String description
        ) {
            this.hipId = hipId;
            this.properName = properName;
            this.bayerFlam = bayerFlam;
            this.constellation = constellation;
            this.raHours = raHours;
            this.decDeg = decDeg;
            this.magnitude = magnitude;
            this.absMag = absMag;
            this.spectralClass = spectralClass;
            this.colorIndexBv = colorIndexBv;
            this.effectiveTempK = effectiveTempK;
            this.distanceLy = distanceLy;
            this.luminositySolar = luminositySolar;
            this.radialVelKms = radialVelKms;
            this.description = description;
        }
    }

    public static final class RemoteCacheEntry {
        public final String cacheKey;
        public final String source;
        public final String objectType;
        public final String spectralType;
        public final String parallax;
        public final String radialVelocity;
        public final String extendedSummary;
        public final String imagePath;
        public final long updatedAtMs;

        public RemoteCacheEntry(
                String cacheKey, String source, String objectType, String spectralType,
                String parallax, String radialVelocity, String extendedSummary,
                String imagePath, long updatedAtMs
        ) {
            this.cacheKey = cacheKey;
            this.source = source;
            this.objectType = objectType;
            this.spectralType = spectralType;
            this.parallax = parallax;
            this.radialVelocity = radialVelocity;
            this.extendedSummary = extendedSummary;
            this.imagePath = imagePath;
            this.updatedAtMs = updatedAtMs;
        }
    }

    private static final String ASSET_DB_NAME = "chronosky_astrometrics.db";
    private static final String LOCAL_DB_NAME = "chronosky_astrometrics_v3.db";
    private static final String PREF_NAME = "chronosky_db_prefs";
    private static final String PREF_DB_READY_KEY = "db_extracted_v3";

    private static volatile AstrometricsDatabaseHelper instance;
    private final Context appContext;
    private SQLiteDatabase database;

    private AstrometricsDatabaseHelper(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
    }

    public static AstrometricsDatabaseHelper getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (AstrometricsDatabaseHelper.class) {
                if (instance == null) {
                    instance = new AstrometricsDatabaseHelper(context);
                }
            }
        }
        return instance;
    }

    /**
     * Fast-path readiness check (sub-millisecond on subsequent launches).
     */
    public boolean isFastPathReady() {
        SharedPreferences prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(PREF_DB_READY_KEY, false)) {
            return false;
        }
        File dbFile = appContext.getDatabasePath(LOCAL_DB_NAME);
        return dbFile.exists() && dbFile.length() > 10_000_000L;
    }

    /**
     * Extracts and opens the pre-populated SQLite database on a background thread pool so
     * cold launch on the main UI thread incurs zero blocking I/O.
     */
    public void warmupAsync(@NonNull ExecutorService executor, @Nullable Runnable onReady) {
        if (database != null && database.isOpen()) {
            if (onReady != null) {
                onReady.run();
            }
            return;
        }
        executor.execute(() -> {
            try {
                getDatabase();
                if (onReady != null) {
                    onReady.run();
                }
            } catch (Exception ignored) {
            }
        });
    }

    @NonNull
    public synchronized SQLiteDatabase getDatabase() throws IOException {
        if (database != null && database.isOpen()) {
            return database;
        }
        File dbFile = appContext.getDatabasePath(LOCAL_DB_NAME);
        File parent = dbFile.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        if (!isFastPathReady() || !dbFile.exists() || dbFile.length() < 10_000_000L) {
            copyDatabaseFromAssets(dbFile);
            appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(PREF_DB_READY_KEY, true)
                    .apply();
        }
        database = SQLiteDatabase.openDatabase(
                dbFile.getAbsolutePath(),
                null,
                SQLiteDatabase.OPEN_READWRITE
        );
        return database;
    }

    private void copyDatabaseFromAssets(File targetFile) throws IOException {
        File tempFile = new File(targetFile.getParentFile(), LOCAL_DB_NAME + ".tmp");
        try (InputStream is = appContext.getAssets().open(ASSET_DB_NAME);
             OutputStream os = new FileOutputStream(tempFile)) {
            byte[] buf = new byte[32768];
            int n;
            while ((n = is.read(buf)) != -1) {
                os.write(buf, 0, n);
            }
            os.flush();
        }
        if (targetFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            targetFile.delete();
        }
        if (!tempFile.renameTo(targetFile)) {
            throw new IOException("Failed to rename pre-populated astrometrics database");
        }
    }

    @Nullable
    public StarAstrometrics getStarByHip(int hipId) {
        if (hipId <= 0) {
            return null;
        }
        try {
            SQLiteDatabase db = getDatabase();
            try (Cursor c = db.rawQuery(
                    "SELECT hip_id, proper_name, bayer_flam, constellation, ra_hours, dec_deg, "
                            + "magnitude, abs_mag, spectral_class, color_index_bv, effective_temp_k, "
                            + "distance_ly, luminosity_solar, radial_vel_kms, description "
                            + "FROM stars_astrometrics WHERE hip_id = ? LIMIT 1",
                    new String[]{String.valueOf(hipId)})) {
                if (c.moveToFirst()) {
                    return new StarAstrometrics(
                            c.getInt(0), c.getString(1), c.getString(2), c.getString(3),
                            c.getDouble(4), c.getDouble(5), c.getDouble(6), c.getDouble(7),
                            c.getString(8), c.getDouble(9), c.getInt(10),
                            c.getDouble(11), c.getDouble(12), c.getDouble(13), c.getString(14)
                    );
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @Nullable
    public String getConstellationMythology(@NonNull String iau) {
        try {
            SQLiteDatabase db = getDatabase();
            try (Cursor c = db.rawQuery(
                    "SELECT mythology FROM constellations_meta WHERE iau = ? LIMIT 1",
                    new String[]{iau})) {
                if (c.moveToFirst()) {
                    return c.getString(0);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @Nullable
    public String getDsoDescription(@NonNull String id) {
        try {
            SQLiteDatabase db = getDatabase();
            try (Cursor c = db.rawQuery(
                    "SELECT description FROM dsos_meta WHERE id = ? LIMIT 1",
                    new String[]{id})) {
                if (c.moveToFirst()) {
                    return c.getString(0);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @Nullable
    public RemoteCacheEntry getRemoteCache(@NonNull String cacheKey) {
        try {
            SQLiteDatabase db = getDatabase();
            try (Cursor c = db.rawQuery(
                    "SELECT cache_key, source, object_type, spectral_type, parallax, "
                            + "radial_velocity, extended_summary, image_path, updated_at_ms "
                            + "FROM remote_cache WHERE cache_key = ? LIMIT 1",
                    new String[]{cacheKey})) {
                if (c.moveToFirst()) {
                    return new RemoteCacheEntry(
                            c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                            c.getString(4), c.getString(5), c.getString(6), c.getString(7), c.getLong(8)
                    );
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public void upsertRemoteCache(@NonNull RemoteCacheEntry entry) {
        try {
            SQLiteDatabase db = getDatabase();
            ContentValues cv = new ContentValues();
            cv.put("cache_key", entry.cacheKey);
            cv.put("source", entry.source);
            cv.put("object_type", entry.objectType);
            cv.put("spectral_type", entry.spectralType);
            cv.put("parallax", entry.parallax);
            cv.put("radial_velocity", entry.radialVelocity);
            cv.put("extended_summary", entry.extendedSummary);
            cv.put("image_path", entry.imagePath);
            cv.put("updated_at_ms", entry.updatedAtMs);
            db.insertWithOnConflict("remote_cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {
        }
    }
}
