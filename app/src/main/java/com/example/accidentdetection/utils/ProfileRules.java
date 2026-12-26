package com.example.accidentdetection.utils;

import java.util.ArrayList;
import java.util.List;

/**
 * What the Profile must contain before monitoring may be switched on: a real name and a blood
 * group ("Don't know" is an honest answer). Allergies, conditions and the doctor are optional.
 * Plain Java so the rule can be tested on a PC.
 */
public final class ProfileRules {

    private ProfileRules() { }

    public static final String BLOOD_UNSELECTED = "Select";
    public static final String BLOOD_UNKNOWN = "Don't know";

    /** @return an error message, or null when the name is fine */
    public static String nameProblem(String name) {
        return InputValidator.validateName(name);
    }

    /** @return an error message, or null when a blood group (or "Don't know") was chosen */
    public static String bloodProblem(String blood) {
        if (blood == null || blood.isEmpty() || BLOOD_UNSELECTED.equals(blood)) {
            return "Choose your blood group, or \"Don't know\"";
        }
        return null;
    }

    /** "" when complete, otherwise for example "your name and blood group". */
    public static String missing(String name, String blood) {
        List<String> parts = new ArrayList<>();
        if (nameProblem(name) != null) parts.add("name");
        if (bloodProblem(blood) != null) parts.add("blood group");
        if (parts.isEmpty()) return "";
        return "your " + String.join(" and ", parts);
    }

    public static boolean isComplete(String name, String blood) {
        return missing(name, blood).isEmpty();
    }

    /** A real group is worth putting in an SMS; "Select" and "Don't know" are not. */
    public static boolean isKnownBloodGroup(String blood) {
        return blood != null && !blood.isEmpty()
                && !BLOOD_UNSELECTED.equals(blood) && !BLOOD_UNKNOWN.equals(blood);
    }
}
