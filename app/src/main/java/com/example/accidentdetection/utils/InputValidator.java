package com.example.accidentdetection.utils;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The rules for the data the app collects (name, email, phone, password).
 * Plain Java so they can be tested on a PC and copied word for word to the Spring Boot server.
 *
 * Every validate method returns an error message for the user, or null when the value is fine.
 *
 * What these rules CAN'T do: prove that a name is real, that an email exists or that a phone
 * belongs to the person. They catch typing mistakes and obvious fake data. Real proof needs
 * an e-mail link or an SMS code. Uniqueness needs the server (it is the only one who knows
 * the other accounts).
 */
public final class InputValidator {

    private InputValidator() { }

    public static final int NAME_MIN = 3;
    public static final int NAME_MAX = 50;
    public static final int EMAIL_MAX = 100;
    public static final int PASSWORD_MIN = 8;
    public static final int PASSWORD_MAX = 64;

    // ==================================================================
    // Name
    // ==================================================================

    /** Letters of any script (English, Telugu, Hindi...), spaces, . ' and -. Starts with a letter. */
    private static final Pattern NAME_CHARS =
            Pattern.compile("^[\\p{L}\\p{M}][\\p{L}\\p{M} .'\u2019-]*$");
    private static final Pattern SAME_LETTER_4 =
            Pattern.compile("(\\p{L})\\1{3,}", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Words people type when they do not want to give a real name. */
    private static final Set<String> FAKE_WORDS = new HashSet<>(Arrays.asList(
            "test", "testing", "tester", "asdf", "asdfg", "asdfgh", "qwerty", "qwe", "abc", "abcd",
            "xyz", "user", "username", "admin", "name", "fullname", "firstname", "lastname",
            "demo", "sample", "fake", "unknown", "none", "null", "nil", "na", "someone", "nobody",
            "anonymous", "guest", "person", "hello", "lorem", "ipsum", "dummy", "temp", "random"));

    private static final String[] KEYBOARD_MASH = {
            "qwert", "asdfg", "zxcvb", "qazws", "wsxed", "poiuy", "lkjhg", "mnbvc", "hjkl", "asdf", "zxcv"};

    /** Trims and collapses repeated spaces. Use this value when you save or send the name. */
    public static String cleanName(String raw) {
        return raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
    }

    public static String validateName(String raw) {
        String name = cleanName(raw);
        if (name.isEmpty()) return "Enter your full name";
        if (name.length() < NAME_MIN) return "Name is too short";
        if (name.length() > NAME_MAX) return "Name is too long (" + NAME_MAX + " characters at most)";

        for (int i = 0; i < name.length(); i++) {
            if (Character.isDigit(name.charAt(i))) return "A name cannot contain numbers";
        }
        if (!NAME_CHARS.matcher(name).matches()) {
            return "Use letters only (spaces, . ' and - are allowed)";
        }

        int letters = 0;
        for (int i = 0; i < name.length(); i++) if (Character.isLetter(name.charAt(i))) letters++;
        if (letters < NAME_MIN) return "Name is too short";

        String[] words = name.split(" ");
        boolean realWord = false;
        for (String w : words) if (letterCount(w) >= 2) realWord = true;
        if (!realWord) return "Enter your name, not just initials";

        if (SAME_LETTER_4.matcher(name).find()) return "This does not look like a real name";

        String lower = name.toLowerCase(Locale.ROOT);
        Set<Character> distinct = new HashSet<>();
        for (int i = 0; i < lower.length(); i++) {
            if (Character.isLetter(lower.charAt(i))) distinct.add(lower.charAt(i));
        }
        if (distinct.size() < 2) return "This does not look like a real name";

        for (String w : words) {
            String word = w.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}]", "");
            if (FAKE_WORDS.contains(word)) return "Please enter your real name";
            if (isLatin(word)) {
                for (String mash : KEYBOARD_MASH) {
                    if (word.contains(mash)) return "This does not look like a real name";
                }
                if (word.length() >= 5 && !word.matches(".*[aeiouy].*")) return "This does not look like a real name";
                if (word.matches(".*[^aeiouy]{6,}.*")) return "This does not look like a real name";
            }
        }
        String joined = lower.replaceAll("[^\\p{L}]", "");
        if (joined.equals("johndoe") || joined.equals("janedoe")) return "Please enter your real name";
        return null;
    }

    private static int letterCount(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) n++;
        return n;
    }

    private static boolean isLatin(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.UnicodeScript.of(s.charAt(i)) != Character.UnicodeScript.LATIN) return false;
        }
        return !s.isEmpty();
    }

    // ==================================================================
    // Email
    // ==================================================================

    private static final Pattern EMAIL_LOCAL = Pattern.compile("^[a-z0-9._%+-]+$");
    private static final Pattern EMAIL_LABEL = Pattern.compile("^[a-z0-9]([a-z0-9-]*[a-z0-9])?$");
    private static final Pattern EMAIL_TLD = Pattern.compile("^[a-z]{2,24}$");

    private static final Map<String, String> DOMAIN_TYPOS = new HashMap<>();
    static {
        String[][] typos = {
                {"gmial.com", "gmail.com"}, {"gmai.com", "gmail.com"}, {"gamil.com", "gmail.com"},
                {"gmail.con", "gmail.com"}, {"gmail.co", "gmail.com"}, {"gmail.cm", "gmail.com"},
                {"gnail.com", "gmail.com"}, {"gmail.om", "gmail.com"}, {"gmaill.com", "gmail.com"},
                {"hotmial.com", "hotmail.com"}, {"hotmail.con", "hotmail.com"}, {"hotmal.com", "hotmail.com"},
                {"yaho.com", "yahoo.com"}, {"yahho.com", "yahoo.com"}, {"yahoo.con", "yahoo.com"},
                {"yahoo.co", "yahoo.com"}, {"outlok.com", "outlook.com"}, {"outlook.con", "outlook.com"},
                {"iclod.com", "icloud.com"}, {"icloud.con", "icloud.com"}};
        for (String[] t : typos) DOMAIN_TYPOS.put(t[0], t[1]);
    }

    private static final Set<String> DISPOSABLE = new HashSet<>(Arrays.asList(
            "mailinator.com", "guerrillamail.com", "10minutemail.com", "tempmail.com", "temp-mail.org",
            "yopmail.com", "trashmail.com", "throwawaymail.com", "getnada.com", "sharklasers.com",
            "dispostable.com", "maildrop.cc", "fakeinbox.com", "mailnesia.com"));

    private static final Set<String> PLACEHOLDER_DOMAINS = new HashSet<>(Arrays.asList(
            "example.com", "example.org", "example.net", "test.com", "domain.com", "mydomain.com",
            "yourdomain.com", "sample.com", "fake.com", "none.com", "nomail.com", "noemail.com"));

    /** Trims and lower-cases. Use this value when you save, send or compare the email. */
    public static String cleanEmail(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    /** Format only. Used by login, where old accounts must still be able to sign in. */
    public static String validateEmailFormat(String raw) {
        String email = cleanEmail(raw);
        if (email.isEmpty()) return "Enter your email";
        if (email.matches(".*\\s.*")) return "An email cannot contain spaces";
        if (email.length() > EMAIL_MAX) return "Email is too long";

        int at = email.indexOf('@');
        if (at < 0) return "An email needs an @ sign, like name@gmail.com";
        if (at != email.lastIndexOf('@')) return "An email can have only one @ sign";

        String local = email.substring(0, at);
        String domain = email.substring(at + 1);
        if (local.isEmpty()) return "Enter the part before the @";
        if (local.length() > 64 || !EMAIL_LOCAL.matcher(local).matches()) {
            return "The part before the @ has a character that is not allowed";
        }
        if (local.startsWith(".") || local.endsWith(".") || local.contains("..")) {
            return "The part before the @ cannot start or end with a dot, or have two dots in a row";
        }
        if (domain.isEmpty() || !domain.contains(".")) return "Enter the full domain, like gmail.com";

        String[] labels = domain.split("\\.", -1);
        for (String label : labels) {
            if (label.isEmpty() || label.length() > 63 || !EMAIL_LABEL.matcher(label).matches()) {
                return "The part after the @ is not a valid domain";
            }
        }
        if (!EMAIL_TLD.matcher(labels[labels.length - 1]).matches()) {
            return "The ending of the domain (like .com or .in) is not valid";
        }
        return null;
    }

    /** Format plus typo, temporary-mail and placeholder checks. Used when creating an account. */
    public static String validateEmail(String raw) {
        String error = validateEmailFormat(raw);
        if (error != null) return error;

        String email = cleanEmail(raw);
        String local = email.substring(0, email.indexOf('@'));
        String domain = email.substring(email.indexOf('@') + 1);

        String fixed = DOMAIN_TYPOS.get(domain);
        if (fixed != null) return "Did you mean " + local + "@" + fixed + "?";
        if (DISPOSABLE.contains(domain)) return "Use your real email, not a temporary one";
        if (PLACEHOLDER_DOMAINS.contains(domain)) return "Please enter your real email";
        return null;
    }

    // ==================================================================
    // Phone
    // ==================================================================

    public static String validatePhone(String raw) {
        String phone = raw == null ? "" : raw.trim();
        if (phone.isEmpty()) return "Enter your mobile number";
        if (!phone.matches("\\d*")) return "A phone number can only have digits (0-9)";
        return PhoneValidator.validate(phone);
    }

    // ==================================================================
    // Password
    // ==================================================================

    private static final Set<String> COMMON_PASSWORDS = new HashSet<>(Arrays.asList(
            "password", "password1", "password12", "password123", "passw0rd", "p@ssw0rd", "p@ssword1",
            "12345678", "123456789", "1234567890", "qwerty123", "qwertyuiop", "qwerty12", "iloveyou",
            "admin123", "welcome1", "welcome123", "abc12345", "abcd1234", "letmein1", "1q2w3e4r",
            "11111111", "00000000", "india123", "india@123", "test1234", "user1234", "changeme1"));

    /**
     * @param name  the name being registered (a password must not contain it)
     * @param email the email being registered
     * @param phone the phone being registered
     */
    public static String validatePassword(String password, String name, String email, String phone) {
        if (password == null || password.isEmpty()) return "Enter a password";
        if (!password.equals(password.trim())) return "A password cannot start or end with a space";
        if (password.length() < PASSWORD_MIN) return "Use at least " + PASSWORD_MIN + " characters";
        if (password.length() > PASSWORD_MAX) return "Use at most " + PASSWORD_MAX + " characters";

        boolean letter = false, digit = false;
        for (int i = 0; i < password.length(); i++) {
            if (Character.isLetter(password.charAt(i))) letter = true;
            if (Character.isDigit(password.charAt(i))) digit = true;
        }
        if (!letter || !digit) return "Use both letters and numbers";

        String lower = password.toLowerCase(Locale.ROOT);
        if (COMMON_PASSWORDS.contains(lower)) return "This password is too common";
        if (lower.matches(".*(.)\\1{4,}.*")) return "Avoid repeating the same character";
        if (longestRun(lower, +1) >= 6 || longestRun(lower, -1) >= 6) return "Avoid sequences like 123456 or abcdef";

        String personal = containsPersonalData(lower, name, email, phone);
        if (personal != null) return "A password cannot contain your " + personal;
        return null;
    }

    private static String containsPersonalData(String lowerPassword, String name, String email, String phone) {
        if (phone != null && phone.length() >= 6 && lowerPassword.contains(phone)) return "phone number";
        if (email != null) {
            String cleaned = cleanEmail(email);
            int at = cleaned.indexOf('@');
            String local = at > 0 ? cleaned.substring(0, at) : cleaned;
            if (local.length() >= 4 && lowerPassword.contains(local)) return "email";
        }
        if (name != null) {
            for (String w : cleanName(name).toLowerCase(Locale.ROOT).split(" ")) {
                String word = w.replaceAll("[^\\p{L}]", "");
                if (word.length() >= 4 && lowerPassword.contains(word)) return "name";
            }
        }
        return null;
    }

    private static int longestRun(String s, int step) {
        int best = 1, run = 1;
        for (int i = 1; i < s.length(); i++) {
            if (s.charAt(i) == s.charAt(i - 1) + step) {
                run++;
                best = Math.max(best, run);
            } else {
                run = 1;
            }
        }
        return best;
    }

    /** 0 = weak ... 4 = strong. For the meter under the password box. */
    public static int passwordStrength(String password) {
        if (password == null || password.length() < PASSWORD_MIN) return 0;
        int score = 1;
        if (password.length() >= 12) score++;
        boolean upper = false, lower = false, symbol = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (Character.isUpperCase(c)) upper = true;
            else if (Character.isLowerCase(c)) lower = true;
            else if (!Character.isLetterOrDigit(c)) symbol = true;
        }
        if (upper && lower) score++;
        if (symbol) score++;
        return Math.min(score, 4);
    }

    public static String strengthLabel(int strength) {
        switch (strength) {
            case 4:  return "Strong";
            case 3:  return "Good";
            case 2:  return "Okay";
            default: return "Weak";
        }
    }
}
