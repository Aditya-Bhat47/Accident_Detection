package com.example.accidentdetection.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Remembers the nearest hospital and police station.
 *
 * It is refreshed quietly while monitoring runs, so when an accident happens the answer is
 * already on the phone. Looking it up AT the accident would delay the SOS and often fail
 * without signal.
 */
public final class NearbyServicesCache {

    private NearbyServicesCache() { }

    private static final String USER_AGENT = AppConfig.USER_AGENT;

    private static final String[] OVERPASS_URLS = {
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
    };

    private static final String PREFS = "nearby_services";
    private static final String KEY = "snapshot";

    private static final int RADIUS_M = 6000;
    private static final long CHECK_EVERY_MS = 60_000L;          // how often we look at the cache
    private static final long RETRY_AFTER_FAIL_MS = 5 * 60_000L;
    private static final long REFRESH_AFTER_MS = 30 * 60_000L;
    private static final float REFRESH_MOVED_M = 2500f;
    private static final long USE_UP_TO_MS = 6 * 60 * 60_000L;   // an old answer beats none
    private static final float USE_WITHIN_M = 4000f;             // from the place it was fetched

    public static final class Place {
        public final String name;
        public final double lat, lon;
        public final String phone;          // "" when OpenStreetMap has none

        Place(String name, double lat, double lon, String phone) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
            this.phone = phone;
        }
    }

    public static final class Snapshot {
        public final long fetchedAt;
        public final double lat, lon;
        public final Place hospital, police;     // either may be null

        Snapshot(long fetchedAt, double lat, double lon, Place hospital, Place police) {
            this.fetchedAt = fetchedAt;
            this.lat = lat;
            this.lon = lon;
            this.hospital = hospital;
            this.police = police;
        }
    }

    /** Ready-made lines for the SMS ("" when nothing is known). */
    public static final class Lines {
        public final String hospital, police;

        Lines(String hospital, String police) {
            this.hospital = hospital;
            this.police = police;
        }
    }

    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean busy = new AtomicBoolean(false);
    private static volatile long nextCheckAt = 0L;

    private static final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .addInterceptor(chain -> chain.proceed(chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT).build()))
            .build();

    // ------------------------------------------------------------------
    // Refreshing (called by MonitoringService on every location update)
    // ------------------------------------------------------------------

    public static void refreshIfNeeded(Context context, Location loc) {
        if (loc == null) return;
        long now = SystemClock.elapsedRealtime();
        if (now < nextCheckAt) return;                      // cheap exit: no disk, no network
        nextCheckAt = now + CHECK_EVERY_MS;
        if (!busy.compareAndSet(false, true)) return;

        final Context app = context.getApplicationContext();
        final double lat = loc.getLatitude();
        final double lon = loc.getLongitude();

        worker.execute(() -> {
            try {
                Snapshot old = loadRaw(app);
                if (old != null && !needsRefresh(old, lat, lon)) return;

                Snapshot fresh = fetch(lat, lon);
                if (fresh != null) {
                    save(app, fresh);
                } else {
                    nextCheckAt = SystemClock.elapsedRealtime() + RETRY_AFTER_FAIL_MS;
                }
            } finally {
                busy.set(false);
            }
        });
    }

    private static boolean needsRefresh(Snapshot s, double lat, double lon) {
        if (System.currentTimeMillis() - s.fetchedAt > REFRESH_AFTER_MS) return true;
        return distance(lat, lon, s.lat, s.lon) > REFRESH_MOVED_M;
    }

    // ------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------

    /** Lines for the SMS, with distances measured from where the accident happened. */
    public static Lines describe(Context context, Location current) {
        Lines none = new Lines("", "");
        if (current == null) return none;

        Snapshot s = loadRaw(context.getApplicationContext());
        if (s == null) return none;
        if (System.currentTimeMillis() - s.fetchedAt > USE_UP_TO_MS) return none;
        if (distance(current.getLatitude(), current.getLongitude(), s.lat, s.lon) > USE_WITHIN_M) {
            return none;                                    // moved too far: the answer may be wrong
        }
        return new Lines(
                line("Nearest hospital", s.hospital, current),
                line("Nearest police", s.police, current));
    }

    /** For the call buttons on the alert screen. */
    public static Snapshot latest(Context context) {
        Snapshot s = loadRaw(context.getApplicationContext());
        if (s == null || System.currentTimeMillis() - s.fetchedAt > USE_UP_TO_MS) return null;
        return s;
    }

    private static String line(String label, Place p, Location current) {
        if (p == null) return "";
        float d = distance(current.getLatitude(), current.getLongitude(), p.lat, p.lon);
        StringBuilder sb = new StringBuilder(label).append(": ").append(p.name).append(", ")
                .append(d < 1000 ? String.format(Locale.US, "%d m", (int) d)
                        : String.format(Locale.US, "%.1f km", d / 1000f));
        if (!p.phone.isEmpty()) sb.append(", tel ").append(p.phone);
        return sb.toString();
    }

    /** Distance from the spot where the list was fetched, which is close to where you are. */
    public static float distanceFromFix(Snapshot s, Place p) {
        return distance(s.lat, s.lon, p.lat, p.lon);
    }

    private static float distance(double lat1, double lon1, double lat2, double lon2) {
        float[] r = new float[1];
        Location.distanceBetween(lat1, lon1, lat2, lon2, r);
        return r[0];
    }

    // ------------------------------------------------------------------
    // Network and storage
    // ------------------------------------------------------------------

    private static Snapshot fetch(double lat, double lon) {
        String query = String.format(Locale.US,
                "[out:json][timeout:20];("
                        + "nwr[\"amenity\"=\"hospital\"](around:%d,%.6f,%.6f);"
                        + "nwr[\"amenity\"=\"police\"](around:%d,%.6f,%.6f););out center 80;",
                RADIUS_M, lat, lon, RADIUS_M, lat, lon);

        for (String url : OVERPASS_URLS) {
            Request request = new Request.Builder().url(url)
                    .post(new FormBody.Builder().add("data", query).build()).build();
            try (Response r = client.newCall(request).execute()) {
                if (!r.isSuccessful() || r.body() == null) continue;
                return parse(r.body().string(), lat, lon);
            } catch (IOException | JSONException e) {
                // try the next server
            }
        }
        return null;
    }

    private static Snapshot parse(String json, double lat, double lon) throws JSONException {
        JSONArray elements = new JSONObject(json).getJSONArray("elements");

        Place hospital = null, police = null;
        float bestHospital = Float.MAX_VALUE, bestPolice = Float.MAX_VALUE;

        for (int i = 0; i < elements.length(); i++) {
            JSONObject o = elements.getJSONObject(i);
            double plat, plon;
            if (o.has("lat")) {
                plat = o.getDouble("lat");
                plon = o.getDouble("lon");
            } else if (o.has("center")) {
                JSONObject c = o.getJSONObject("center");
                plat = c.getDouble("lat");
                plon = c.getDouble("lon");
            } else {
                continue;
            }

            JSONObject tags = o.optJSONObject("tags");
            if (tags == null) continue;
            boolean isPolice = "police".equals(tags.optString("amenity"));

            String phone = tags.optString("phone", tags.optString("contact:phone", ""));
            phone = phone.split(";")[0].trim();
            String name = tags.optString("name", isPolice ? "Police station" : "Hospital");

            float d = distance(lat, lon, plat, plon);
            Place place = new Place(name, plat, plon, phone);
            if (isPolice) {
                if (d < bestPolice) { bestPolice = d; police = place; }
            } else {
                if (d < bestHospital) { bestHospital = d; hospital = place; }
            }
        }
        return new Snapshot(System.currentTimeMillis(), lat, lon, hospital, police);
    }

    private static void save(Context app, Snapshot s) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", s.fetchedAt);
            o.put("lat", s.lat);
            o.put("lon", s.lon);
            if (s.hospital != null) o.put("h", toJson(s.hospital));
            if (s.police != null) o.put("p", toJson(s.police));
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY, o.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    private static Snapshot loadRaw(Context app) {
        SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String json = prefs.getString(KEY, null);
        if (json == null) return null;
        try {
            JSONObject o = new JSONObject(json);
            return new Snapshot(o.getLong("t"), o.getDouble("lat"), o.getDouble("lon"),
                    fromJson(o.optJSONObject("h")), fromJson(o.optJSONObject("p")));
        } catch (JSONException e) {
            return null;
        }
    }

    private static JSONObject toJson(Place p) throws JSONException {
        return new JSONObject().put("n", p.name).put("la", p.lat).put("lo", p.lon).put("ph", p.phone);
    }

    private static Place fromJson(JSONObject o) {
        if (o == null) return null;
        return new Place(o.optString("n"), o.optDouble("la"), o.optDouble("lo"), o.optString("ph"));
    }
}
