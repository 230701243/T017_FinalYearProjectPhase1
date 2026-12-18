package com.financeapp.controller;

import com.financeapp.service.DocumentImportService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/import")
public class DocumentImportController {

    private final DocumentImportService documentImportService;

    public DocumentImportController(DocumentImportService documentImportService) {
        this.documentImportService = documentImportService;
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> previewImport(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "currency", required = false) String currency,
            Authentication authentication
    ) {
        return ResponseEntity.ok(documentImportService.previewDocument(file, authentication.getName(), currency));
    }

    @PostMapping("/confirm")
    @SuppressWarnings("unchecked")
    public ResponseEntity<Map<String, Object>> confirmImport(
            @RequestBody Map<String, Object> body,
            Authentication authentication
    ) {
        List<Map<String, Object>> items = body.get("items") instanceof List<?> l
                ? (List<Map<String, Object>>) l
                : List.of();
        String currency = body.get("currency") != null ? String.valueOf(body.get("currency")) : null;
        return ResponseEntity.ok(documentImportService.confirmImport(authentication.getName(), items, currency));
    }
}
