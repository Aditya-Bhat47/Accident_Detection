package com.example.accidentdetection.utils;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import androidx.appcompat.app.AlertDialog;

import com.example.accidentdetection.ui.ProfileActivity;

/**
 * The one place that decides "is the profile filled in?" and tells the user what is missing.
 * Used by the Home switch, driving mode and the restart after a reboot. The manual SOS button
 * never asks: in an emergency nobody should be stopped by a form.
 */
public final class ProfileGate {

    private ProfileGate() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("app_prefs", Context.MODE_PRIVATE);
    }

    /** "" when the profile is complete, otherwise for example "your name and blood group". */
    public static String missing(Context context) {
        SharedPreferences p = prefs(context);
        return ProfileRules.missing(p.getString("med_name", ""), p.getString("med_blood", ""));
    }

    public static boolean isComplete(Context context) {
        return missing(context).isEmpty();
    }

    /** Explains what is missing and offers to open the Profile screen. */
    public static void showDialog(Activity activity, String missing) {
        new AlertDialog.Builder(activity)
                .setTitle("Complete your profile first")
                .setMessage("To turn monitoring on, add " + missing + ".\n\n"
                        + "If there is an accident, your contacts and the emergency services see "
                        + "this information.\n\nThe SOS button works without it.")
                .setPositiveButton("Open profile", (d, w) -> {
                    Intent open = new Intent(activity, ProfileActivity.class);
                    open.putExtra(ProfileActivity.EXTRA_FROM_GATE, true);
                    activity.startActivity(open);
                })
                .setNegativeButton("Not now", null)
                .show();
    }
}
