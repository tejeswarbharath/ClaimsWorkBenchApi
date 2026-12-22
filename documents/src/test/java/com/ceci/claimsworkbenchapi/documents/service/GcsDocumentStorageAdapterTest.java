package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GcsDocumentStorageAdapterTest {

    @Test
    void shouldUploadAndDownloadThroughGcsJsonApiWithBearerToken() {
        DocumentStorageProperties props = new DocumentStorageProperties(
                DocumentStorageProperties.StorageMode.GCS,
                "./data/claim-documents",
                "protectyou-claims-documents",
                "claims",
                10_485_760L,
                "https://storage.googleapis.com",
                "gcp-oauth-token",
                3_000L,
                15_000L
        );
        RestClient.Builder builder = RestClient.builder().baseUrl(props.gcsApiBaseUrl());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GcsDocumentStorageAdapter adapter = new GcsDocumentStorageAdapter(props, builder.build());

        UUID claimId = UUID.randomUUID();
        UUID objectId = UUID.randomUUID();
        String expectedKey = "claims/" + claimId + "/" + objectId + "-invoice.pdf";
        byte[] content = "invoice-bytes".getBytes(StandardCharsets.UTF_8);

        server.expect(requestTo(
                        "https://storage.googleapis.com/upload/storage/v1/b/protectyou-claims-documents/o?uploadType=media&name="
                                + expectedKey))
                .andExpect(req -> {
                    assertThat(req.getMethod()).isEqualTo(HttpMethod.POST);
                    assertThat(req.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                            .isEqualTo("Bearer gcp-oauth-token");
                })
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        server.expect(requestTo(
                        "https://storage.googleapis.com/storage/v1/b/protectyou-claims-documents/o/"
                                + expectedKey.replace("/", "%2F") + "?alt=media"))
                .andExpect(req -> {
                    assertThat(req.getMethod()).isEqualTo(HttpMethod.GET);
                    assertThat(req.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                            .isEqualTo("Bearer gcp-oauth-token");
                })
                .andRespond(withSuccess(content, MediaType.APPLICATION_PDF));

        server.expect(requestTo(
                        "https://storage.googleapis.com/storage/v1/b/protectyou-claims-documents/o/"
                                + expectedKey.replace("/", "%2F")))
                .andExpect(req -> assertThat(req.getMethod()).isEqualTo(HttpMethod.DELETE))
                .andRespond(withSuccess());
        server.expect(requestTo(
                        "https://storage.googleapis.com/storage/v1/b/protectyou-claims-documents/o/"
                                + expectedKey.replace("/", "%2F")))
                .andExpect(req -> assertThat(req.getMethod()).isEqualTo(HttpMethod.DELETE))
                .andRespond(withResourceNotFound());

        StoredDocumentObject stored = adapter.store(
                claimId,
                objectId,
                "invoice.pdf",
                "application/pdf",
                content
        );
        assertThat(stored.storageUri()).isEqualTo("gs://protectyou-claims-documents/" + expectedKey);

        byte[] downloaded = adapter.load(stored.storageUri());
        assertThat(downloaded).isEqualTo(content);

        adapter.delete(stored.storageUri());
        adapter.delete(stored.storageUri());
        server.verify();
    }

    @Test
    void shouldFailFastWhenGcsAccessTokenIsMissing() {
        DocumentStorageProperties props = new DocumentStorageProperties(
                DocumentStorageProperties.StorageMode.GCS,
                "./data/claim-documents",
                "protectyou-claims-documents",
                "claims",
                10_485_760L,
                "https://storage.googleapis.com",
                "",
                3_000L,
                15_000L
        );
        GcsDocumentStorageAdapter adapter = new GcsDocumentStorageAdapter(props);

        assertThatThrownBy(() -> adapter.store(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "invoice.pdf",
                "application/pdf",
                new byte[]{1, 2, 3}
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gcs-access-token");
    }

    @Test
    void shouldAbortSlowGcsResponsesAtConfiguredReadTimeout() throws Exception {
        HttpServer slowServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slowServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        slowServer.createContext("/", exchange -> {
            try {
                Thread.sleep(600);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            byte[] payload = "late".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        slowServer.start();

        try {
            int port = slowServer.getAddress().getPort();
            DocumentStorageProperties props = new DocumentStorageProperties(
                    DocumentStorageProperties.StorageMode.GCS,
                    "./data/claim-documents",
                    "protectyou-claims-documents",
                    "claims",
                    10_485_760L,
                    "http://127.0.0.1:" + port,
                    "gcp-oauth-token",
                    500L,
                    150L
            );
            GcsDocumentStorageAdapter adapter = new GcsDocumentStorageAdapter(props);

            assertThatThrownBy(() -> adapter.load("gs://protectyou-claims-documents/claims/1/report.pdf"))
                    .isInstanceOf(RestClientException.class);
        } finally {
            slowServer.stop(0);
        }
    }
}
