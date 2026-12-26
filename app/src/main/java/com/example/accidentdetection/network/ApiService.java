package com.example.accidentdetection.network;

import com.example.accidentdetection.model.AuthResponse;
import com.example.accidentdetection.model.AvailabilityResponse;
import com.example.accidentdetection.model.LoginRequest;
import com.example.accidentdetection.model.RegisterRequest;

import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.GET;
import retrofit2.http.POST;
import retrofit2.http.Query;

public interface ApiService {

    @POST("api/auth/register")
    Call<Void> register(@Body RegisterRequest request);

    @POST("api/auth/login")
    Call<AuthResponse> login(@Body LoginRequest request);

    /** Send only the field you want checked; a null query value is left out of the request. */
    @GET("api/auth/availability")
    Call<AvailabilityResponse> availability(@Query("name") String name,
                                            @Query("email") String email,
                                            @Query("phone") String phone);
}
