package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;

@Slf4j
@Component
@ConditionalOnProperty(name = "app.documents.storage.mode", havingValue = "gcs")
public class GcsDocumentStorageAdapter implements DocumentStoragePort {

    private final DocumentStorageProperties properties;
    private final RestClient restClient;

    @Autowired
    public GcsDocumentStorageAdapter(DocumentStorageProperties properties) {
        this(properties, createRestClient(properties));
    }

    GcsDocumentStorageAdapter(DocumentStorageProperties properties, RestClient restClient) {
        this.properties = properties;
        this.restClient = restClient;
    }

    static RestClient createRestClient(DocumentStorageProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.gcsConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(properties.gcsReadTimeoutMs()));
        return RestClient.builder()
                .baseUrl(properties.gcsApiBaseUrl())
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public StoredDocumentObject store(
            UUID claimId,
            UUID objectId,
            String sanitizedFileName,
            String contentType,
            byte[] content
    ) {
        String token = requireAccessToken();
        String objectKey = StoragePathSupport.buildObjectKey(
                properties.gcsPrefix(),
                claimId,
                objectId,
                sanitizedFileName
        );

        restClient.post()
                .uri(uriBuilder -> uriBuilder
                        .path("/upload/storage/v1/b/{bucket}/o")
                        .queryParam("uploadType", "media")
                        .queryParam("name", objectKey)
                        .build(properties.gcsBucket()))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.parseMediaType(contentType))
                .body(content)
                .retrieve()
                .toBodilessEntity();

        StoredDocumentObject stored = StoragePathSupport.toStoredObject(properties.gcsBucket(), objectKey);
        log.debug("Uploaded claim document to GCS {}", stored.storageUri());
        return stored;
    }

    @Override
    public byte[] load(String storageUri) {
        String token = requireAccessToken();
        StoragePathSupport.GcsLocation location = StoragePathSupport.parseStorageUri(storageUri);

        byte[] bytes = restClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/storage/v1/b/{bucket}/o/{object}")
                        .queryParam("alt", "media")
                        .build(location.bucket(), location.objectKey()))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError, (request, response) -> {
                    if (response.getStatusCode().value() == 404) {
                        throw new ResourceNotFoundException("Stored document binary not found in GCS");
                    }
                })
                .body(byte[].class);

        if (bytes == null) {
            throw new ResourceNotFoundException("Stored document binary not found in GCS");
        }
        return bytes;
    }

    @Override
    public void delete(String storageUri) {
        String token = requireAccessToken();
        StoragePathSupport.GcsLocation location = StoragePathSupport.parseStorageUri(storageUri);

        restClient.delete()
                .uri(uriBuilder -> uriBuilder
                        .path("/storage/v1/b/{bucket}/o/{object}")
                        .build(location.bucket(), location.objectKey()))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .onStatus(code -> code.value() == 404, (request, response) -> {
                    // Already deleted or never persisted remotely; safe for idempotent compensation.
                })
                .toBodilessEntity();
    }

    private String requireAccessToken() {
        if (properties.gcsAccessToken() == null || properties.gcsAccessToken().isBlank()) {
            throw new IllegalStateException(
                    "app.documents.storage.gcs-access-token is required when storage mode is gcs"
            );
        }
        return properties.gcsAccessToken();
    }
}
