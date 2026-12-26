package com.example.accidentdetection.network;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import okhttp3.ResponseBody;
import retrofit2.Response;

/**
 * Reads the server's error body: {"field":"email","message":"This email is already registered"}.
 * field is "name", "email", "phone" or "password"; both parts may be missing.
 */
public final class ApiErrors {

    private ApiErrors() { }

    public static final class Problem {
        public final String field;
        public final String message;

        Problem(String field, String message) {
            this.field = field;
            this.message = message;
        }
    }

    public static Problem read(Response<?> response) {
        String field = "";
        String message = "";
        try {
            ResponseBody body = response.errorBody();
            if (body != null) {
                JsonElement root = JsonParser.parseString(body.string());
                if (root.isJsonObject()) {
                    JsonObject o = root.getAsJsonObject();
                    if (o.has("field") && !o.get("field").isJsonNull()) field = o.get("field").getAsString();
                    if (o.has("message") && !o.get("message").isJsonNull()) message = o.get("message").getAsString();
                }
            }
        } catch (Exception ignored) {
            // an unreadable body just means "no detail"
        }
        return new Problem(field, message);
    }
}
