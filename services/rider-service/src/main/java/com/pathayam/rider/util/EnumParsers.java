package com.pathayam.rider.util;

import com.pathayam.rider.domain.CancelReason;
import com.pathayam.rider.domain.VehicleType;
import com.pathayam.rider.web.ValidationException;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/** Parses wire-format strings into domain enums with a 400 message listing the allowed values (edge case B7). */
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

    public static CancelReason parseCancelReason(String raw) {
        try {
            return CancelReason.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ValidationException("reason must be one of: " + allowedValues(CancelReason.class));
        }
    }

    private static <E extends Enum<E>> String allowedValues(Class<E> enumType) {
        return Arrays.stream(enumType.getEnumConstants()).map(Enum::name).collect(Collectors.joining(", "));
    }
}
