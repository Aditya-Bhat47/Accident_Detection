package com.example.accidentdetection.network;

import android.content.Context;
import android.content.pm.ApplicationInfo;

import com.example.accidentdetection.utils.AppConfig;
import com.example.accidentdetection.utils.SessionManager;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.logging.HttpLoggingInterceptor;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

public class ApiClient {
    /**
     * Debug builds (from Android Studio) use AppConfig.DEBUG_BASE_URL, which may be plain http.
     * Release builds use AppConfig.RELEASE_BASE_URL, which must be https.
     */
    public static String baseUrl(Context context) {
        boolean debugBuild = (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        return debugBuild ? AppConfig.DEBUG_BASE_URL : AppConfig.RELEASE_BASE_URL;
    }

    private static ApiService service;

    public static synchronized ApiService get(Context context) {
        if (service == null) {
            final SessionManager session = new SessionManager(context.getApplicationContext());

            HttpLoggingInterceptor logging = new HttpLoggingInterceptor();
            logging.setLevel(HttpLoggingInterceptor.Level.BASIC);

            OkHttpClient client = new OkHttpClient.Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
                    .addInterceptor(chain -> {
                        Request.Builder builder = chain.request().newBuilder();
                        String token = session.getToken();
                        if (token != null) {
                            builder.header("Authorization", "Bearer " + token);
                        }
                        return chain.proceed(builder.build());
                    })
                    .addInterceptor(logging)
                    .build();

            service = new Retrofit.Builder()
                    .baseUrl(baseUrl(context))
                    .client(client)
                    .addConverterFactory(GsonConverterFactory.create())
                    .build()
                    .create(ApiService.class);
        }
        return service;
    }
}
