package com.example.accidentdetection.utils;

/** One place for the switches and addresses you change when moving from testing to a release. */
public final class AppConfig {

    private AppConfig() { }

    /**
     * false = Splash goes straight to Permissions/Home (no backend needed, for the demo).
     * true  = the user must log in first (the Spring Boot backend must be running).
     */
    public static final boolean REQUIRE_LOGIN = false;

    /**
     * Debug builds (run from Android Studio) use this. 10.0.2.2 is the emulator's name for your PC.
     * On a real phone use your PC's Wi-Fi address, for example http://192.168.1.5:8080/
     */
    public static final String DEBUG_BASE_URL = "http://10.0.2.2:8080/";

    /** Release builds need HTTPS. Put the real address here when the server is online. */
    public static final String RELEASE_BASE_URL = "https://your-server.example/";

    /** Sent to OpenStreetMap services, which ask apps to identify themselves with a contact. */
    public static final String USER_AGENT =
            "AccidentDetectionApp/1.0 (contact: aditya12987645@gmail.com)";
}
