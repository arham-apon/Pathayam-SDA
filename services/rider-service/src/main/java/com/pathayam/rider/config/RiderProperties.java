package com.pathayam.rider.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "pathayam.rider")
public class RiderProperties {

    private int maxSavedLocations = 20;

    public int getMaxSavedLocations() {
        return maxSavedLocations;
    }

    public void setMaxSavedLocations(int maxSavedLocations) {
        this.maxSavedLocations = maxSavedLocations;
    }
}
