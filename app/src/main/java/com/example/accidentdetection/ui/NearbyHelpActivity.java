
package com.example.accidentdetection.ui;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.location.Location;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.accidentdetection.R;
import com.example.accidentdetection.utils.AppConfig;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.CancellationTokenSource;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.ChipGroup;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.CopyrightOverlay;
import org.osmdroid.views.overlay.Marker;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class NearbyHelpActivity extends AppCompatActivity {

    private static final String TAG = "NearbyHelpActivity";

    /*
     * IMPORTANT:
     * Replace this with a real contact email.
     * Use the same identifiable User-Agent for OSMDroid and Overpass requests.
     */
    private static final String USER_AGENT = AppConfig.USER_AGENT;

    private static final String[] OVERPASS_URLS = {
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
    };

    private static final int RADIUS_METERS = 5000;

    private static final int COLOR_HOSPITAL =
            Color.parseColor("#D32F2F");

    private static final int COLOR_POLICE =
            Color.parseColor("#1976D2");

    private static final int COLOR_ME =
            Color.parseColor("#2E7D32");

    private static class Place {
        String name;
        String type;
        String phone;

        double lat;
        double lon;

        float distance;
    }

    private MapView map;

    private FusedLocationProviderClient fused;

    private GeoPoint me;

    private Marker meMarker;

    private final List<Place> places = new ArrayList<>();

    private final List<Marker> placeMarkers = new ArrayList<>();

    private View cardPlace;

    private TextView tvStatus;
    private TextView tvPlaceName;
    private TextView tvPlaceInfo;

    private MaterialButton btnCall;
    private MaterialButton btnNavigate;

    private String filter = "all";

    private boolean locationRequestInProgress = false;

    private final OkHttpClient client = new OkHttpClient.Builder()
            .addInterceptor(chain -> {
                Request request = chain.request()
                        .newBuilder()
                        .header("User-Agent", USER_AGENT)
                        .build();

                return chain.proceed(request);
            })
            .build();

    /*
     * Requests both precise and approximate location permissions.
     */
    private ActivityResultLauncher<String[]> locationPermissionLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        /*
         * Configure OSMDroid before creating the MapView.
         */
        Configuration.getInstance().setUserAgentValue(USER_AGENT);

        EdgeToEdge.enable(this);

        setContentView(R.layout.activity_nearby);

        ViewCompat.setOnApplyWindowInsetsListener(
                findViewById(R.id.main),
                (view, insets) -> {

                    Insets systemBars = insets.getInsets(
                            WindowInsetsCompat.Type.systemBars()
                    );

                    view.setPadding(
                            systemBars.left,
                            systemBars.top,
                            systemBars.right,
                            systemBars.bottom
                    );

                    return insets;
                }
        );

        /*
         * Initialize location permission launcher.
         */
        locationPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                permissions -> {

                    if (isLocationPermissionGranted()) {
                        locate();
                    } else {
                        tvStatus.setText(
                                "Location permission is required to find your location."
                        );

                        Toast.makeText(
                                this,
                                "Please allow location permission.",
                                Toast.LENGTH_LONG
                        ).show();
                    }
                }
        );

        /*
         * Initialize GPS client.
         */
        fused = LocationServices.getFusedLocationProviderClient(this);

        /*
         * Initialize map.
         */
        map = findViewById(R.id.map);

        map.setTileSource(TileSourceFactory.MAPNIK);
        map.setMultiTouchControls(true);

        map.getController().setZoom(14.0);

        // Display OpenStreetMap attribution.
        map.getOverlays().add(new CopyrightOverlay(this));

        /*
         * Initialize views.
         */
        tvStatus = findViewById(R.id.tvStatus);

        cardPlace = findViewById(R.id.cardPlace);

        tvPlaceName = findViewById(R.id.tvPlaceName);

        tvPlaceInfo = findViewById(R.id.tvPlaceInfo);

        btnCall = findViewById(R.id.btnCall);

        btnNavigate = findViewById(R.id.btnNavigate);

        /*
         * Initially hide the selected place card.
         */
        cardPlace.setVisibility(View.GONE);

        /*
         * Hospital / Police filters.
         */
        ChipGroup chips = findViewById(R.id.chipGroup);

        chips.setOnCheckedStateChangeListener((group, ids) -> {

            if (ids.isEmpty()) {
                return;
            }

            int selectedId = ids.get(0);

            if (selectedId == R.id.chipHospital) {
                filter = "hospital";
            } else if (selectedId == R.id.chipPolice) {
                filter = "police";
            } else {
                filter = "all";
            }

            showMarkers();
        });

        /*
         * Emergency call button.
         */
        findViewById(R.id.btnCall112).setOnClickListener(
                view -> dial("112")
        );

        /*
         * Locate current position button.
         */
        findViewById(R.id.fabLocate).setOnClickListener(
                view -> locate()
        );

        /*
         * Get the user's location when the screen opens.
         */
        locate();
    }

    // =========================================================
    // LOCATION PERMISSIONS
    // =========================================================

    private boolean isLocationPermissionGranted() {

        boolean fineGranted =
                ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED;

        boolean coarseGranted =
                ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED;

        return fineGranted || coarseGranted;
    }

    private boolean isPreciseLocationGranted() {

        return ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestLocationPermission() {

        locationPermissionLauncher.launch(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        });
    }

    // =========================================================
    // GET CURRENT LOCATION
    // =========================================================

    @SuppressLint("MissingPermission")
    private void locate() {

        if (!isLocationPermissionGranted()) {
            tvStatus.setText("Requesting location permission...");
            requestLocationPermission();
            return;
        }

        if (locationRequestInProgress) {
            return;
        }

        locationRequestInProgress = true;

        tvStatus.setText("Finding your location...");

        /*
         * Use high accuracy if precise permission is granted.
         * Otherwise use balanced power accuracy for approximate location.
         */
        int priority = isPreciseLocationGranted()
                ? Priority.PRIORITY_HIGH_ACCURACY
                : Priority.PRIORITY_BALANCED_POWER_ACCURACY;

        CancellationTokenSource cancellationToken =
                new CancellationTokenSource();

        fused.getCurrentLocation(
                        priority,
                        cancellationToken.getToken()
                )
                .addOnSuccessListener(location -> {

                    locationRequestInProgress = false;

                    if (location != null) {
                        onLocation(location);
                    } else {
                        getLastKnownLocation();
                    }
                })
                .addOnFailureListener(error -> {

                    locationRequestInProgress = false;

                    Log.e(TAG, "Current location error", error);

                    getLastKnownLocation();
                });
    }

    @SuppressLint("MissingPermission")
    private void getLastKnownLocation() {

        if (!isLocationPermissionGranted()) {
            tvStatus.setText("Location permission is required.");
            return;
        }

        fused.getLastLocation()
                .addOnSuccessListener(location -> {

                    if (location != null) {
                        onLocation(location);
                    } else {
                        tvStatus.setText(
                                "Unable to get location. Turn on Location/GPS and try again."
                        );
                    }
                })
                .addOnFailureListener(error -> {

                    Log.e(TAG, "Last location error", error);

                    tvStatus.setText(
                            "Could not retrieve location. Please try again."
                    );
                });
    }

    // =========================================================
    // DISPLAY USER LOCATION ON MAP
    // =========================================================

    private void onLocation(Location location) {

        double latitude = location.getLatitude();
        double longitude = location.getLongitude();

        me = new GeoPoint(latitude, longitude);

        Log.d(
                TAG,
                "Current location: " + latitude + ", " + longitude
        );

        /*
         * Create the user's marker only once.
         */
        if (meMarker == null) {

            meMarker = new Marker(map);

            meMarker.setAnchor(
                    Marker.ANCHOR_CENTER,
                    Marker.ANCHOR_BOTTOM
            );

            meMarker.setTitle("You are here");

            meMarker.setIcon(tintedPin(COLOR_ME));

            map.getOverlays().add(meMarker);
        }

        /*
         * Update marker position.
         */
        meMarker.setPosition(me);

        /*
         * Move map to the current GPS coordinates.
         */
        map.getController().animateTo(me);

        map.invalidate();

        tvStatus.setText(
                String.format(
                        Locale.US,
                        "Your location: %.5f, %.5f. Searching nearby places...",
                        latitude,
                        longitude
                )
        );

        /*
         * Search hospitals and police stations around the user.
         */
        fetchPlaces();
    }

    // =========================================================
    // SEARCH NEARBY HOSPITALS AND POLICE STATIONS
    // =========================================================

    private void fetchPlaces() {
        fetchPlaces(0);
    }

    private void fetchPlaces(int server) {

        if (me == null) {
            tvStatus.setText("Location is not available.");
            return;
        }

        if (server >= OVERPASS_URLS.length) {
            tvStatus.setText(
                    "Nearby search servers are unavailable. Try again later."
            );
            return;
        }

        tvStatus.setText(
                "Searching hospitals and police stations nearby..."
        );

        /*
         * Overpass query:
         * Search nodes, ways and relations with hospital or police amenity tags.
         */
        String query = String.format(
                Locale.US,
                "[out:json][timeout:25];"
                        + "nwr[\"amenity\"~\"^(hospital|police)$\"]"
                        + "(around:%d,%.6f,%.6f);"
                        + "out center 60;",
                RADIUS_METERS,
                me.getLatitude(),
                me.getLongitude()
        );

        Request request = new Request.Builder()
                .url(OVERPASS_URLS[server])
                .post(
                        new FormBody.Builder()
                                .add("data", query)
                                .build()
                )
                .build();

        client.newCall(request).enqueue(new Callback() {

            @Override
            public void onFailure(Call call, IOException error) {

                Log.e(TAG, "Overpass request failed", error);

                if (server + 1 < OVERPASS_URLS.length) {

                    runOnUiThread(() -> fetchPlaces(server + 1));

                } else {

                    runOnUiThread(() -> tvStatus.setText(
                            "Could not connect to the nearby search service. Check your internet connection."
                    ));
                }
            }

            @Override
            public void onResponse(Call call, Response response) {

                try (Response resultResponse = response) {

                    if (!resultResponse.isSuccessful()
                            || resultResponse.body() == null) {

                        int code = resultResponse.code();

                        Log.e(
                                TAG,
                                "Overpass HTTP error: " + code
                        );

                        if (server + 1 < OVERPASS_URLS.length) {

                            runOnUiThread(
                                    () -> fetchPlaces(server + 1)
                            );

                        } else {

                            runOnUiThread(() -> tvStatus.setText(
                                    "Nearby search service error (HTTP "
                                            + code + "). Please try again later."
                            ));
                        }

                        return;
                    }

                    String json = resultResponse.body().string();

                    List<Place> result = parse(json);

                    runOnUiThread(() -> {

                        places.clear();

                        places.addAll(result);

                        showMarkers();
                    });

                } catch (Exception error) {

                    Log.e(TAG, "Error processing Overpass response", error);

                    runOnUiThread(() -> tvStatus.setText(
                            "Could not process nearby search results."
                    ));
                }
            }
        });
    }

    // =========================================================
    // PARSE OVERPASS JSON
    // =========================================================

    private List<Place> parse(String json) {

        List<Place> list = new ArrayList<>();

        JsonObject root = JsonParser.parseString(json)
                .getAsJsonObject();

        if (!root.has("elements")) {
            return list;
        }

        JsonArray elements = root.getAsJsonArray("elements");

        for (JsonElement element : elements) {

            JsonObject object = element.getAsJsonObject();

            double latitude;
            double longitude;

            /*
             * Nodes contain lat/lon directly.
             * Ways and relations may contain a center object.
             */
            if (object.has("lat") && object.has("lon")) {

                latitude = object.get("lat").getAsDouble();

                longitude = object.get("lon").getAsDouble();

            } else if (object.has("center")) {

                JsonObject center = object.getAsJsonObject("center");

                latitude = center.get("lat").getAsDouble();

                longitude = center.get("lon").getAsDouble();

            } else {
                continue;
            }

            JsonObject tags = object.has("tags")
                    ? object.getAsJsonObject("tags")
                    : new JsonObject();

            String amenity = tags.has("amenity")
                    ? tags.get("amenity").getAsString()
                    : "";

            if (!amenity.equals("hospital")
                    && !amenity.equals("police")) {
                continue;
            }

            Place place = new Place();

            place.type = amenity.equals("police")
                    ? "Police station"
                    : "Hospital";

            place.name = tags.has("name")
                    ? tags.get("name").getAsString()
                    : "Unnamed " + place.type.toLowerCase(Locale.ROOT);

            String phone = null;

            if (tags.has("phone")) {

                phone = tags.get("phone").getAsString();

            } else if (tags.has("contact:phone")) {

                phone = tags.get("contact:phone").getAsString();
            }

            place.phone = phone == null
                    ? null
                    : phone.split(";")[0].trim();

            place.lat = latitude;

            place.lon = longitude;

            float[] distanceResult = new float[1];

            Location.distanceBetween(
                    me.getLatitude(),
                    me.getLongitude(),
                    latitude,
                    longitude,
                    distanceResult
            );

            place.distance = distanceResult[0];

            list.add(place);
        }

        /*
         * Sort places by distance, nearest first.
         */
        Collections.sort(
                list,
                (first, second) ->
                        Float.compare(first.distance, second.distance)
        );

        return list;
    }

    // =========================================================
    // DISPLAY HOSPITAL AND POLICE MARKERS
    // =========================================================

    private void showMarkers() {

        /*
         * Remove previous place markers.
         * Keep the user's own marker.
         */
        for (Marker marker : placeMarkers) {
            map.getOverlays().remove(marker);
        }

        placeMarkers.clear();

        Place nearest = null;

        int count = 0;

        for (Place place : places) {

            boolean isPolice =
                    place.type.equals("Police station");

            /*
             * Apply selected filter.
             */
            if (filter.equals("hospital") && isPolice) {
                continue;
            }

            if (filter.equals("police") && !isPolice) {
                continue;
            }

            Marker marker = new Marker(map);

            marker.setPosition(
                    new GeoPoint(place.lat, place.lon)
            );

            marker.setAnchor(
                    Marker.ANCHOR_CENTER,
                    Marker.ANCHOR_BOTTOM
            );

            marker.setTitle(place.name);

            marker.setIcon(
                    tintedPin(
                            isPolice
                                    ? COLOR_POLICE
                                    : COLOR_HOSPITAL
                    )
            );

            marker.setOnMarkerClickListener(
                    (clickedMarker, mapView) -> {

                        selectPlace(place);

                        return true;
                    }
            );

            map.getOverlays().add(marker);

            placeMarkers.add(marker);

            if (nearest == null) {
                nearest = place;
            }

            count++;
        }

        map.invalidate();

        if (count == 0) {

            cardPlace.setVisibility(View.GONE);

            tvStatus.setText(
                    "No places found within "
                            + (RADIUS_METERS / 1000)
                            + " km. Use CALL 112 for emergencies."
            );

        } else {

            tvStatus.setText(
                    count
                            + " places found within "
                            + (RADIUS_METERS / 1000)
                            + " km. Tap a marker for details."
            );

            if (nearest != null) {
                selectPlace(nearest);
            }
        }
    }

    // =========================================================
    // SELECTED HOSPITAL OR POLICE STATION
    // =========================================================

    private void selectPlace(Place place) {

        cardPlace.setVisibility(View.VISIBLE);

        tvPlaceName.setText(place.name);

        tvPlaceInfo.setText(
                place.type + " • " + formatDistance(place.distance)
        );

        if (place.phone != null && !place.phone.isEmpty()) {

            btnCall.setVisibility(View.VISIBLE);

            btnCall.setOnClickListener(
                    view -> dial(place.phone)
            );

        } else {

            btnCall.setVisibility(View.GONE);
        }

        btnNavigate.setOnClickListener(
                view -> navigate(place)
        );
    }

    private String formatDistance(float meters) {

        if (meters < 1000) {

            return String.format(
                    Locale.US,
                    "%d m away",
                    (int) meters
            );
        }

        return String.format(
                Locale.US,
                "%.1f km away",
                meters / 1000f
        );
    }

    // =========================================================
    // CALL AND NAVIGATION
    // =========================================================

    private void dial(String number) {

        try {

            Intent intent = new Intent(
                    Intent.ACTION_DIAL,
                    Uri.parse("tel:" + Uri.encode(number))
            );

            startActivity(intent);

        } catch (ActivityNotFoundException error) {

            Toast.makeText(
                    this,
                    "No dialer app available.",
                    Toast.LENGTH_SHORT
            ).show();
        }
    }

    private void navigate(Place place) {

        Uri uri = Uri.parse(
                String.format(
                        Locale.US,
                        "geo:%f,%f?q=%f,%f(%s)",
                        place.lat,
                        place.lon,
                        place.lat,
                        place.lon,
                        Uri.encode(place.name)
                )
        );

        try {

            Intent intent = new Intent(
                    Intent.ACTION_VIEW,
                    uri
            );

            startActivity(intent);

        } catch (ActivityNotFoundException error) {

            Toast.makeText(
                    this,
                    "No maps app installed.",
                    Toast.LENGTH_SHORT
            ).show();
        }
    }

    // =========================================================
    // MARKER ICON
    // =========================================================

    private Drawable tintedPin(int color) {

        Drawable drawable = ContextCompat.getDrawable(
                this,
                R.drawable.ic_pin
        );

        if (drawable == null) {
            return null;
        }

        Drawable wrapped = DrawableCompat.wrap(
                drawable.mutate()
        );

        DrawableCompat.setTint(wrapped, color);

        return wrapped;
    }

    // =========================================================
    // OSMDROID LIFECYCLE
    // =========================================================

    @Override
    protected void onResume() {
        super.onResume();

        if (map != null) {
            map.onResume();
        }
    }

    @Override
    protected void onPause() {

        if (map != null) {
            map.onPause();
        }

        super.onPause();
    }

    @Override
    protected void onDestroy() {

        if (map != null) {
            map.onDetach();
        }

        super.onDestroy();
    }
}
