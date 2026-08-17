package com.pathayam.driver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

@ConfigurationProperties(prefix = "pathayam.driver")
public class DriverProperties {

    private BigDecimal earningsShare = new BigDecimal("0.80");
    private int maxVehicles = 3;
    private long locationPublishThrottleSeconds = 3;
    private long locationFreshnessSeconds = 60;

    public BigDecimal getEarningsShare() {
        return earningsShare;
    }

    public void setEarningsShare(BigDecimal earningsShare) {
        this.earningsShare = earningsShare;
    }

    public int getMaxVehicles() {
        return maxVehicles;
    }

    public void setMaxVehicles(int maxVehicles) {
        this.maxVehicles = maxVehicles;
    }

    public long getLocationPublishThrottleSeconds() {
        return locationPublishThrottleSeconds;
    }

    public void setLocationPublishThrottleSeconds(long locationPublishThrottleSeconds) {
        this.locationPublishThrottleSeconds = locationPublishThrottleSeconds;
    }

    public long getLocationFreshnessSeconds() {
        return locationFreshnessSeconds;
    }

    public void setLocationFreshnessSeconds(long locationFreshnessSeconds) {
        this.locationFreshnessSeconds = locationFreshnessSeconds;
    }
}
