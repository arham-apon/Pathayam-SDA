package com.pathayam.driver.web;

import com.pathayam.driver.dto.DocumentRequest;
import com.pathayam.driver.dto.DocumentResponse;
import com.pathayam.driver.security.AuthContext;
import com.pathayam.driver.service.DocumentService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/drivers/me/documents")
public class DocumentController {

    private final DocumentService documentService;
    private final AuthContext authContext;

    public DocumentController(DocumentService documentService, AuthContext authContext) {
        this.documentService = documentService;
        this.authContext = authContext;
    }

    @PostMapping
    public ResponseEntity<DocumentResponse> upsert(@Valid @RequestBody DocumentRequest request) {
        authContext.requireRole("DRIVER");
        DocumentResponse response = documentService.upsert(authContext.currentUserId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public List<DocumentResponse> list() {
        authContext.requireRole("DRIVER");
        return documentService.list(authContext.currentUserId());
    }
}
