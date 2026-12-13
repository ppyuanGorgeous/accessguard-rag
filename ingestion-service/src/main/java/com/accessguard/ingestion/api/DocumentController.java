package com.accessguard.ingestion.api;

import com.accessguard.ingestion.api.dto.DocumentResponse;
import com.accessguard.ingestion.domain.Document;
import com.accessguard.ingestion.service.DocumentService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/tenants/{tenantId}/documents")
class DocumentController {

    private final DocumentService documentService;

    DocumentController(DocumentService documentService) {
        this.documentService = documentService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<DocumentResponse> upload(@PathVariable UUID tenantId,
                                            @RequestParam("file") MultipartFile file,
                                            @RequestParam("ownerPrincipalId") UUID ownerPrincipalId,
                                            @RequestParam(value = "title", required = false) String title) {
        Document document = documentService.upload(tenantId, ownerPrincipalId, title, file);
        URI location = URI.create("/api/tenants/%s/documents/%s".formatted(tenantId, document.getId()));
        return ResponseEntity.created(location).body(DocumentResponse.from(document));
    }

    @GetMapping("/{documentId}")
    DocumentResponse get(@PathVariable UUID tenantId, @PathVariable UUID documentId) {
        return DocumentResponse.from(documentService.get(tenantId, documentId));
    }

    @GetMapping
    List<DocumentResponse> list(@PathVariable UUID tenantId) {
        return documentService.list(tenantId).stream().map(DocumentResponse::from).toList();
    }
}
