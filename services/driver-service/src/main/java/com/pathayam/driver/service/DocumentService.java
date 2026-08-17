package com.pathayam.driver.service;

import com.pathayam.driver.domain.DocType;
import com.pathayam.driver.domain.DriverDocument;
import com.pathayam.driver.dto.DocumentRequest;
import com.pathayam.driver.dto.DocumentResponse;
import com.pathayam.driver.repo.DriverDocumentRepository;
import com.pathayam.driver.util.EnumParsers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class DocumentService {

    private final DriverDocumentRepository driverDocumentRepository;

    public DocumentService(DriverDocumentRepository driverDocumentRepository) {
        this.driverDocumentRepository = driverDocumentRepository;
    }

    @Transactional
    public DocumentResponse upsert(UUID driverId, DocumentRequest request) {
        DocType docType = EnumParsers.parseDocType(request.docType());
        DriverDocument document = driverDocumentRepository.findByDriverIdAndDocType(driverId, docType)
                .map(existing -> {
                    existing.update(request.reference(), request.expiresOn());
                    return existing;
                })
                .orElseGet(() -> new DriverDocument(UUID.randomUUID(), driverId, docType, request.reference(),
                        request.expiresOn()));
        driverDocumentRepository.save(document);
        return toResponse(document);
    }

    @Transactional(readOnly = true)
    public List<DocumentResponse> list(UUID driverId) {
        return driverDocumentRepository.findByDriverIdOrderByUploadedAtDesc(driverId).stream()
                .map(DocumentService::toResponse)
                .toList();
    }

    private static DocumentResponse toResponse(DriverDocument d) {
        return new DocumentResponse(d.getId(), d.getDocType().name(), d.getReference(), d.getStatus().name(),
                d.getExpiresOn(), d.getUploadedAt(), d.getReviewedAt());
    }
}
