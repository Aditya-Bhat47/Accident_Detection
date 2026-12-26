package com.example.accidentdetection.utils;

/**
 * Checks that a phone number LOOKS real (Indian mobile format).
 * It cannot prove the number belongs to anyone: only an SMS to it can do that.
 */
public final class PhoneValidator {

    private PhoneValidator() { }

    /** @return an error message for the user, or null when the number looks valid. */
    public static String validate(String phone) {
        if (phone == null || !phone.matches("\\d{10}")) {
            return "Enter a 10-digit mobile number";
        }
        if (phone.charAt(0) < '6') {
            return "Mobile numbers start with 6, 7, 8 or 9";
        }
        if (looksFake(phone)) {
            return "This does not look like a real number";
        }
        return null;
    }

    public static boolean isValid(String phone) {
        return validate(phone) == null;
    }

    private static boolean looksFake(String p) {
        // 1. one digit fills almost the whole number: 0000000000, 9999999999, 9999999990
        int[] count = new int[10];
        for (int i = 0; i < p.length(); i++) count[p.charAt(i) - '0']++;
        for (int c : count) if (c >= 8) return true;

        // 2. a long run of 1,2,3... or 9,8,7... (8+ digits): 1234567890, 9876543210, 9123456789
        if (longestRun(p, +1) >= 8 || longestRun(p, -1) >= 8) return true;

        // 3. the whole number is one short block repeated: 9898989898, 9876598765, 9090909090
        for (int block : new int[]{2, 5}) {
            String b = p.substring(0, block);
            StringBuilder sb = new StringBuilder();
            while (sb.length() < p.length()) sb.append(b);
            if (sb.toString().equals(p)) return true;
        }
        return false;
    }

    /** Longest run where each digit is the previous one +1 (or -1). */
    private static int longestRun(String p, int step) {
        int best = 1, run = 1;
        for (int i = 1; i < p.length(); i++) {
            int prev = p.charAt(i - 1) - '0';
            int cur = p.charAt(i) - '0';
            if (cur == prev + step) {
                run++;
                best = Math.max(best, run);
            } else {
                run = 1;
            }
        }
        return best;
    }
}
