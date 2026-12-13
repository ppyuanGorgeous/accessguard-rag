package com.accessguard.chunking.pipeline;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
public class TextExtractor {

    static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    public String extract(byte[] content, String contentType) {
        return switch (contentType) {
            case "text/plain" -> new String(content, StandardCharsets.UTF_8);
            case "application/pdf" -> pdfText(content);
            // TODO(week 7+): real DOCX extraction via Apache POI. Uploads are
            // accepted so the failure path is exercised end to end; the
            // document lands in FAILED with this reason.
            case DOCX_CONTENT_TYPE -> throw new TextExtractionException(
                    "DOCX text extraction is not implemented yet");
            default -> throw new TextExtractionException("No text extractor for content type " + contentType);
        };
    }

    private String pdfText(byte[] content) {
        try (PDDocument document = Loader.loadPDF(content)) {
            return new PDFTextStripper().getText(document);
        } catch (IOException e) {
            throw new TextExtractionException("Failed to extract text from PDF: " + e.getMessage(), e);
        }
    }
}
