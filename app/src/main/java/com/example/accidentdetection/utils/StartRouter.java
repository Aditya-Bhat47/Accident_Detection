package com.example.accidentdetection.utils;

import android.content.Context;
import android.content.SharedPreferences;

import com.example.accidentdetection.ui.ConsentActivity;
import com.example.accidentdetection.ui.LoginPage;
import com.example.accidentdetection.ui.MainActivity;
import com.example.accidentdetection.ui.PermissionActivity;

/** Decides which screen comes after the splash: consent, login, permissions, then Home. */
public final class StartRouter {

    private StartRouter() { }

    public static final String KEY_CONSENT = "consent_v1";

    public static Class<?> next(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE);

        if (!prefs.getBoolean(KEY_CONSENT, false)) return ConsentActivity.class;
        if (AppConfig.REQUIRE_LOGIN && !new SessionManager(context).isLoggedIn()) return LoginPage.class;
        if (prefs.getBoolean("first_launch", true)) return PermissionActivity.class;
        return MainActivity.class;
    }
}
