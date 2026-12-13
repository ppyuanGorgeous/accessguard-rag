package com.accessguard.ingestion.service;

import com.accessguard.ingestion.domain.Document;
import com.accessguard.ingestion.events.DocumentEventPublisher;
import com.accessguard.ingestion.repository.DocumentRepository;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Deliberately no class-level @Transactional: upload() must not run inside a
 * transaction (see its javadoc), and a read-only default would silently
 * swallow the insert inside it. Reads are single queries needing no
 * transaction; save() commits in its own.
 */
@Service
public class DocumentService {

    /**
     * Content type is derived from the validated extension, never from the
     * client-supplied multipart header, which is trivially spoofable.
     */
    private static final Map<String, String> CONTENT_TYPES_BY_EXTENSION = Map.of(
            "pdf", "application/pdf",
            "txt", "text/plain",
            "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");

    private final DocumentRepository documentRepository;
    private final S3StorageService storageService;
    private final DocumentEventPublisher eventPublisher;

    public DocumentService(DocumentRepository documentRepository,
                           S3StorageService storageService,
                           DocumentEventPublisher eventPublisher) {
        this.documentRepository = documentRepository;
        this.storageService = storageService;
        this.eventPublisher = eventPublisher;
    }

    /**
     * Deliberately not one transaction — S3, Postgres and Kafka cannot commit
     * atomically. Order chosen so each failure mode is safe: S3 failure
     * persists nothing; a DB failure leaves an orphaned S3 object (harmless,
     * logged by the storage layer); a publish failure leaves the document
     * stuck in UPLOADED, which the Week 5 reconciliation job will re-drive.
     */
    public Document upload(UUID tenantId, UUID ownerPrincipalId, String title, MultipartFile file) {
        String filename = sanitizedFilename(file);
        String extension = validatedExtension(filename);
        String contentType = CONTENT_TYPES_BY_EXTENSION.get(extension);

        UUID documentId = UUID.randomUUID();
        String s3Key = "%s/%s/%s".formatted(tenantId, documentId, filename);
        storageService.store(s3Key, contentType, file);

        String resolvedTitle = (title == null || title.isBlank()) ? filename : title.trim();
        Document document = documentRepository.save(
                new Document(documentId, tenantId, ownerPrincipalId, s3Key, resolvedTitle));

        eventPublisher.publishUploaded(document, contentType);
        return document;
    }

    public Document get(UUID tenantId, UUID documentId) {
        return documentRepository.findByIdAndTenantId(documentId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Document %s not found in tenant %s".formatted(documentId, tenantId)));
    }

    public List<Document> list(UUID tenantId) {
        return documentRepository.findByTenantId(tenantId);
    }

    private String sanitizedFilename(MultipartFile file) {
        if (file.isEmpty()) {
            throw new InvalidUploadException("Uploaded file is empty");
        }
        String original = file.getOriginalFilename();
        if (original == null || original.isBlank()) {
            throw new InvalidUploadException("Uploaded file has no filename");
        }
        // Strip any client-supplied path, then reduce to a safe character set
        // since the name becomes part of an S3 key.
        String basename = original.substring(Math.max(original.lastIndexOf('/'), original.lastIndexOf('\\')) + 1);
        return basename.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private String validatedExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        String extension = dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!CONTENT_TYPES_BY_EXTENSION.containsKey(extension)) {
            throw new InvalidUploadException(
                    "Unsupported file type '%s' - supported: %s".formatted(
                            extension.isEmpty() ? "(none)" : extension,
                            String.join(", ", CONTENT_TYPES_BY_EXTENSION.keySet().stream().sorted().toList())));
        }
        return extension;
    }
}
