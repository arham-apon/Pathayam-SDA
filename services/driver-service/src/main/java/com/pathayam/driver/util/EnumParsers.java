package com.pathayam.driver.util;

import com.pathayam.driver.domain.Availability;
import com.pathayam.driver.domain.DocType;
import com.pathayam.driver.domain.VehicleType;
import com.pathayam.driver.domain.VerificationStatus;
import com.pathayam.driver.web.ValidationException;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

public final class EnumParsers {

    private EnumParsers() {
    }

    public static VehicleType parseVehicleType(String raw) {
        try {
            return VehicleType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ValidationException("vehicleType must be one of: " + allowedValues(VehicleType.class));
        }
    }

    public static DocType parseDocType(String raw) {
        try {
            return DocType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ValidationException("docType must be one of: " + allowedValues(DocType.class));
        }
    }

    public static VerificationStatus parseVerificationStatus(String raw) {
        try {
            return VerificationStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ValidationException("status must be one of: " + allowedValues(VerificationStatus.class));
        }
    }

    public static Availability parseAvailability(String raw) {
        try {
            return Availability.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ValidationException("availability must be one of: " + allowedValues(Availability.class));
        }
    }

    private static <E extends Enum<E>> String allowedValues(Class<E> enumType) {
        return Arrays.stream(enumType.getEnumConstants()).map(Enum::name).collect(Collectors.joining(", "));
    }
}
