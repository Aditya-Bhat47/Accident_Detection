package com.example.accidentdetection.utils;

import com.example.accidentdetection.detection.SeverityAssessor;
import com.example.accidentdetection.detection.SeverityAssessor.Severity;

/** Builds the SMS texts. Plain Java so the wording can be tested on a PC. */
public final class AlertMessages {

    private AlertMessages() { }

    public static final class Victim {
        public String name = "";
        public String bloodGroup = "";
        public String allergies = "";
        public String conditions = "";
        public String doctorPhone = "";
        public String customMessage = "";
        public String primaryContactPhone = "";
    }

    private static final String DISCLAIMER = "Auto-detected by phone sensors; severity is an estimate.";

    /** For family and friends: everything they need to act. */
    public static String forContacts(Victim v, Severity sev, boolean autoDetected, String link,
                                     String nearestHospital, String nearestPolice, String time) {
        StringBuilder sb = new StringBuilder("EMERGENCY! ");
        sb.append(v.customMessage.isEmpty() ? "I may have been in an accident. Please help!" : v.customMessage);

        if (sev.level != SeverityAssessor.Level.UNKNOWN) {       // a manual SOS has no estimate
            sb.append("\nSeverity (estimated): ").append(sev.shortText())
                    .append(" - ").append(sev.factors);
        }
        if (!v.name.isEmpty()) sb.append("\nName: ").append(v.name);
        sb.append(link.isEmpty() ? "\nLocation: unavailable" : "\nLocation: " + link);
        sb.append("\nTime: ").append(time);

        for (String line : medicalLines(v, true)) sb.append("\n").append(line);

        if (!nearestHospital.isEmpty()) sb.append("\n").append(nearestHospital);
        if (!nearestPolice.isEmpty()) sb.append("\n").append(nearestPolice);
        if (autoDetected) sb.append("\n").append(DISCLAIMER);
        return sb.toString();
    }

    /** For a police station: where, when, who to call. No medical details. */
    public static String forPolice(Victim v, Severity sev, boolean noResponse, String link, String time) {
        StringBuilder sb = new StringBuilder("ACCIDENT ALERT (automatic, unverified)\n");
        sb.append("Severity (est.): ").append(sev.shortText()).append("\n");
        sb.append("Possible vehicle accident at ").append(time).append("\n");
        sb.append(link.isEmpty() ? "Location: unavailable" : "Location: " + link).append("\n");
        if (!v.name.isEmpty()) sb.append("Person: ").append(v.name).append("\n");
        if (!v.primaryContactPhone.isEmpty()) sb.append("Contact: ").append(v.primaryContactPhone).append("\n");
        if (noResponse) sb.append("Person did not respond to the alert.\n");
        sb.append("Sent by Accident Alert app.");
        return sb.toString();
    }

    /** For a hospital: severity and medical details so they can prepare. */
    public static String forHospital(Victim v, Severity sev, boolean noResponse, String link, String time) {
        StringBuilder sb = new StringBuilder("ACCIDENT ALERT (automatic, unverified)\n");
        sb.append("Possible road accident casualty, severity (est.): ").append(sev.shortText()).append("\n");
        if (!v.name.isEmpty()) sb.append("Name: ").append(v.name).append("\n");
        sb.append("Time: ").append(time).append("\n");
        sb.append(link.isEmpty() ? "Location: unavailable\n" : "Location: " + link + "\n");
        if (noResponse) sb.append("Person may be unresponsive.\n");
        for (String line : medicalLines(v, false)) sb.append(line).append("\n");
        if (!v.primaryContactPhone.isEmpty()) sb.append("Contact: ").append(v.primaryContactPhone).append("\n");
        sb.append("Sent by Accident Alert app.");
        return sb.toString();
    }

    private static java.util.List<String> medicalLines(Victim v, boolean includeDoctor) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        if (ProfileRules.isKnownBloodGroup(v.bloodGroup)) lines.add("Blood group: " + v.bloodGroup);
        if (!v.allergies.isEmpty()) lines.add("Allergies: " + v.allergies);
        if (!v.conditions.isEmpty()) lines.add("Medical: " + v.conditions);
        if (includeDoctor && !v.doctorPhone.isEmpty()) lines.add("Doctor: " + v.doctorPhone);
        return lines;
    }
}
