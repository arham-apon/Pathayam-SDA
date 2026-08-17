package com.pathayam.driver.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "vehicles")
public class Vehicle {

    @Id
    private UUID id;

    @Column(name = "driver_id", nullable = false)
    private UUID driverId;

    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_type", nullable = false, length = 20)
    private VehicleType vehicleType;

    @Column(nullable = false, length = 40)
    private String make;

    @Column(nullable = false, length = 40)
    private String model;

    @Column(nullable = false)
    private short year;

    @Column(name = "plate_number", nullable = false, length = 20)
    private String plateNumber;

    @Column(length = 24)
    private String colour;

    @Column(nullable = false)
    private short seats = 4;

    @Column(name = "is_primary", nullable = false)
    private boolean primary;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Vehicle() {
    }

    public Vehicle(UUID id, UUID driverId, VehicleType vehicleType, String make, String model, short year,
                   String plateNumber, String colour, short seats, boolean primary) {
        this.id = id;
        this.driverId = driverId;
        this.vehicleType = vehicleType;
        this.make = make;
        this.model = model;
        this.year = year;
        this.plateNumber = plateNumber;
        this.colour = colour;
        this.seats = seats;
        this.primary = primary;
        this.createdAt = Instant.now();
    }

    public void makePrimary() {
        this.primary = true;
    }

    public void clearPrimary() {
        this.primary = false;
    }

    public UUID getId() {
        return id;
    }

    public UUID getDriverId() {
        return driverId;
    }

    public VehicleType getVehicleType() {
        return vehicleType;
    }

    public String getMake() {
        return make;
    }

    public String getModel() {
        return model;
    }

    public short getYear() {
        return year;
    }

    public String getPlateNumber() {
        return plateNumber;
    }

    public String getColour() {
        return colour;
    }

    public short getSeats() {
        return seats;
    }

    public boolean isPrimary() {
        return primary;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
