package com.pathayam.driver.service;

import com.pathayam.driver.domain.Driver;
import com.pathayam.driver.dto.VerifyRequest;
import com.pathayam.driver.repo.DriverRepository;
import com.pathayam.driver.util.EnumParsers;
import com.pathayam.driver.web.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class DriverVerificationService {

    private final DriverRepository driverRepository;

    public DriverVerificationService(DriverRepository driverRepository) {
        this.driverRepository = driverRepository;
    }

    @Transactional
    public void verify(UUID driverId, VerifyRequest request) {
        var status = EnumParsers.parseVerificationStatus(request.status());
        Driver driver = driverRepository.findById(driverId)
                .orElseThrow(() -> new NotFoundException("Driver profile not found"));
        driver.verify(status);
        driverRepository.save(driver);
    }
}
