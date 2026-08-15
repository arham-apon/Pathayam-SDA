package com.pathayam.rider.util;

import com.pathayam.rider.domain.VehicleType;
import com.pathayam.rider.web.ValidationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EnumParsersTest {

    @Test
    void validVehicleTypeParses() {
        assertThat(EnumParsers.parseVehicleType("car")).isEqualTo(VehicleType.CAR);
        assertThat(EnumParsers.parseVehicleType("PREMIUM")).isEqualTo(VehicleType.PREMIUM);
    }

    @Test
    void unknownVehicleTypeRejectedWithAllowedValuesInMessage() {
        // edge case B7: vehicleType = "HELICOPTER" -> 400 with the allowed values in the message
        assertThatThrownBy(() -> EnumParsers.parseVehicleType("HELICOPTER"))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("BIKE")
                .hasMessageContaining("CNG")
                .hasMessageContaining("CAR")
                .hasMessageContaining("PREMIUM");
    }

    @Test
    void nullVehicleTypeIsRejectedNotNpe() {
        assertThatThrownBy(() -> EnumParsers.parseVehicleType(null))
                .isInstanceOf(ValidationException.class);
    }
}
