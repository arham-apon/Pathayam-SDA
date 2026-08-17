package com.pathayam.driver.repo;

import com.pathayam.driver.domain.DocType;
import com.pathayam.driver.domain.DriverDocument;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DriverDocumentRepository extends JpaRepository<DriverDocument, UUID> {

    List<DriverDocument> findByDriverIdOrderByUploadedAtDesc(UUID driverId);

    Optional<DriverDocument> findByDriverIdAndDocType(UUID driverId, DocType docType);
}
