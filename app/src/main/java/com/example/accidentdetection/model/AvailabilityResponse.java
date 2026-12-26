package com.example.accidentdetection.model;

import com.google.gson.annotations.SerializedName;

/** The server's answer to "is this name / email / phone already used?". A missing field means false. */
public class AvailabilityResponse {
    @SerializedName("nameTaken")
    public boolean nameTaken;
    @SerializedName("emailTaken")
    public boolean emailTaken;
    @SerializedName("phoneTaken")
    public boolean phoneTaken;
}
