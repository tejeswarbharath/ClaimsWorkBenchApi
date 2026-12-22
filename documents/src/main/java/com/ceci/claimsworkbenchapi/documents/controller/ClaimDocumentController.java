package com.ceci.claimsworkbenchapi.documents.controller;

import com.ceci.claimsworkbenchapi.common.dto.ApiError;
import com.ceci.claimsworkbenchapi.documents.dto.ClaimDocumentDownload;
import com.ceci.claimsworkbenchapi.documents.dto.ClaimDocumentDto;
import com.ceci.claimsworkbenchapi.documents.service.ClaimDocumentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/claims/{claimId}/documents")
@RequiredArgsConstructor
@Tag(name = "Claim Documents", description = "Owner-scoped claim document upload, listing, and download")
public class ClaimDocumentController {

    private final ClaimDocumentService claimDocumentService;

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(
            summary = "Upload a claim supporting document",
            description = "Stores the document via the active Local or GCS storage adapter and persists metadata."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Document uploaded"),
            @ApiResponse(
                    responseCode = "400",
                    description = "Empty, oversized, or unsupported document",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Claim not found or owned by another user",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            )
    })
    public ResponseEntity<ClaimDocumentDto> uploadDocument(
            @PathVariable UUID claimId,
            @RequestPart("file") MultipartFile file
    ) {
        ClaimDocumentDto uploaded = claimDocumentService.uploadDocument(claimId, file);
        URI downloadUri = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{documentId}/download")
                .buildAndExpand(uploaded.id())
                .toUri();
        return ResponseEntity.created(downloadUri).body(uploaded);
    }

    @GetMapping
    @Operation(summary = "List documents attached to a claim")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Documents retrieved"),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Claim not found or owned by another user",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            )
    })
    public List<ClaimDocumentDto> listDocuments(@PathVariable UUID claimId) {
        return claimDocumentService.listDocuments(claimId);
    }

    @GetMapping("/{documentId}/download")
    @Operation(summary = "Download or preview a claim document")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Document binary stream"),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Claim or document not found",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            )
    })
    public ResponseEntity<byte[]> downloadDocument(
            @PathVariable UUID claimId,
            @PathVariable UUID documentId,
            @RequestParam(defaultValue = "false") boolean inline
    ) {
        ClaimDocumentDownload download = claimDocumentService.downloadDocument(claimId, documentId);
        ContentDisposition disposition = ContentDisposition.builder(inline ? "inline" : "attachment")
                .filename(download.metadata().fileName(), StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(download.metadata().contentType()))
                .contentLength(download.content().length)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(download.content());
    }
}
