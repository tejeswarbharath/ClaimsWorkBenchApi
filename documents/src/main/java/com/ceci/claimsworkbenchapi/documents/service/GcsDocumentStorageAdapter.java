package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import com.ceci.claimsworkbenchapi.documents.config.GcsCredentialsProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Function;

@Slf4j
@Component
@ConditionalOnProperty(name = "app.documents.storage.mode", havingValue = "gcs")
public class GcsDocumentStorageAdapter implements DocumentStoragePort {

    private final DocumentStorageProperties properties;
    private final RestClient restClient;
    private final GcsAccessTokenProvider accessTokenProvider;

    @Autowired
    public GcsDocumentStorageAdapter(
            DocumentStorageProperties properties,
            ObjectProvider<GcsCredentialsProperties> credentialsPropertiesProvider
    ) {
        this(
                properties,
                createRestClient(properties),
                new GcsAccessTokenProvider(
                        properties,
                        credentialsPropertiesProvider.getIfAvailable(GcsCredentialsProperties::empty)
                )
        );
    }

    public GcsDocumentStorageAdapter(DocumentStorageProperties properties) {
        this(
                properties,
                createRestClient(properties),
                new GcsAccessTokenProvider(properties, GcsCredentialsProperties.empty())
        );
    }

    GcsDocumentStorageAdapter(DocumentStorageProperties properties, RestClient restClient) {
        this(
                properties,
                restClient,
                new GcsAccessTokenProvider(properties, GcsCredentialsProperties.empty())
        );
    }

    GcsDocumentStorageAdapter(
            DocumentStorageProperties properties,
            RestClient restClient,
            GcsAccessTokenProvider accessTokenProvider
    ) {
        this.properties = properties;
        this.restClient = restClient;
        this.accessTokenProvider = accessTokenProvider;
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
        String objectKey = StoragePathSupport.buildObjectKey(
                properties.gcsPrefix(),
                claimId,
                objectId,
                sanitizedFileName
        );

        executeWithTokenRetry(token -> {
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
            return null;
        });

        StoredDocumentObject stored = StoragePathSupport.toStoredObject(properties.gcsBucket(), objectKey);
        log.debug("Uploaded claim document to GCS {}", stored.storageUri());
        return stored;
    }

    @Override
    public byte[] load(String storageUri) {
        StoragePathSupport.GcsLocation location = StoragePathSupport.parseStorageUri(storageUri);

        byte[] bytes = executeWithTokenRetry(token -> restClient.get()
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
                .body(byte[].class));

        if (bytes == null) {
            throw new ResourceNotFoundException("Stored document binary not found in GCS");
        }
        return bytes;
    }

    @Override
    public void delete(String storageUri) {
        StoragePathSupport.GcsLocation location = StoragePathSupport.parseStorageUri(storageUri);

        executeWithTokenRetry(token -> {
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
            return null;
        });
    }

    private <T> T executeWithTokenRetry(Function<String, T> gcsAction) {
        String token = accessTokenProvider.getAccessToken(false);
        try {
            return gcsAction.apply(token);
        } catch (HttpClientErrorException.Unauthorized ex) {
            if (!accessTokenProvider.supportsRefresh()) {
                throw ex;
            }
            log.warn("GCS returned 401 for cached OAuth2 access token; refreshing from Service Account credentials");
            String refreshedToken = accessTokenProvider.getAccessToken(true);
            return gcsAction.apply(refreshedToken);
        }
    }
}
