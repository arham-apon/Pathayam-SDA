package com.pathayam.driver.repo;

import com.pathayam.driver.domain.Vehicle;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VehicleRepository extends JpaRepository<Vehicle, UUID> {

    List<Vehicle> findByDriverIdOrderByCreatedAtAsc(UUID driverId);

    long countByDriverId(UUID driverId);

    Optional<Vehicle> findByIdAndDriverId(UUID id, UUID driverId);

    Optional<Vehicle> findByDriverIdAndPrimaryTrue(UUID driverId);
}
