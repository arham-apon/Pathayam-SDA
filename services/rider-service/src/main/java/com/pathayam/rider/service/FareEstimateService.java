package com.pathayam.rider.service;

import com.pathayam.rider.dto.FareEstimateRequest;
import com.pathayam.rider.dto.FareEstimateResponse;
import com.pathayam.rider.util.EnumParsers;
import com.pathayam.rider.util.FareEstimator;
import com.pathayam.rider.util.GeoUtils;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

/** Stateless - writes nothing. See FareEstimator for the frozen constants and rounding rule. */
@Service
public class FareEstimateService {

    public FareEstimateResponse estimate(FareEstimateRequest request) {
        EnumParsers.parseVehicleType(request.vehicleType());

        double distanceKm = GeoUtils.distanceKm(request.pickupLatitude(), request.pickupLongitude(),
                request.dropoffLatitude(), request.dropoffLongitude());
        BigDecimal roundedDistance = GeoUtils.roundKm(distanceKm);
        int durationMinutes = FareEstimator.estimatedDurationMinutes(distanceKm);
        BigDecimal fare = FareEstimator.estimateFare(roundedDistance, durationMinutes, FareEstimator.DEFAULT_SURGE);

        return new FareEstimateResponse(
                roundedDistance.doubleValue(),
                durationMinutes,
                fare,
                "BDT",
                FareEstimator.DEFAULT_SURGE.doubleValue(),
                "Final fare is calculated from the actual route at trip completion."
        );
    }
}
