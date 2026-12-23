package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.BrevoProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class BrevoClientTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().findAndAddModules().build();

    @Test
    void sendsTransactionalEmailWithCcAndBase64AttachmentsToBrevoV3Endpoint() throws Exception {
        BrevoProperties props = new BrevoProperties(
                "xkeysib-secret\r\n ",
                "tejeswarbharath@gmail.com",
                "ProtectYou Claims Workbench",
                "https://api.brevo.com/",
                3_000L,
                5_000L
        );
        assertThat(props.apiKey()).isEqualTo("xkeysib-secret");
        assertThat(props.apiBaseUrl()).isEqualTo("https://api.brevo.com");

        RestClient.Builder builder = RestClient.builder().baseUrl(props.apiBaseUrl());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        BrevoClient client = new BrevoClient(props, builder.build());

        byte[] pdfBytes = "%PDF-1.7-CLAIM".getBytes(StandardCharsets.UTF_8);

        server.expect(requestTo("https://api.brevo.com/v3/smtp/email"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> {
                    assertThat(req.getHeaders().getFirst("api-key")).isEqualTo("xkeysib-secret");
                    JsonNode json = jsonMapper.readTree(req.getBody().toString());
                    assertThat(json.path("sender").path("email").asText()).isEqualTo("tejeswarbharath@gmail.com");
                    assertThat(json.path("sender").path("name").asText()).isEqualTo("ProtectYou Claims Workbench");
                    assertThat(json.path("to").get(0).path("email").asText()).isEqualTo("customer@example.com");
                    assertThat(json.path("cc").get(0).path("email").asText()).isEqualTo("adjuster@protectyou.example");
                    assertThat(json.path("replyTo").path("email").asText()).isEqualTo("reply@protectyou.example");
                    assertThat(json.path("subject").asText()).isEqualTo("Claim Repair Assigned");
                    assertThat(json.path("textContent").asText()).contains("Repair partner details");
                    assertThat(json.path("attachment").get(0).path("name").asText()).isEqualTo("estimate.pdf");
                    assertThat(Base64.getDecoder().decode(json.path("attachment").get(0).path("content").asText()))
                            .isEqualTo(pdfBytes);
                })
                .andRespond(withSuccess("{\"messageId\":\"<abc@brevo.com>\"}", MediaType.APPLICATION_JSON));

        client.sendEmail(new BrevoClient.BrevoEmailRequest(
                "",
                "customer@example.com",
                List.of("adjuster@protectyou.example"),
                "reply@protectyou.example",
                "Claim Repair Assigned",
                "Repair partner details enclosed.",
                List.of(new BrevoClient.BrevoAttachment("estimate.pdf", pdfBytes))
        ));

        server.verify();
    }

    @Test
    void failsFastWhenApiKeyOrVerifiedSenderMissing() {
        BrevoClient missingKey = new BrevoClient(
                new BrevoProperties("", "sender@example.com", "", null, 0L, 0L),
                RestClient.builder().build()
        );
        assertThatThrownBy(() -> missingKey.sendEmail(new BrevoClient.BrevoEmailRequest(
                "", "to@example.com", List.of(), null, "Sub", "Body", List.of()
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("BREVO_API_KEY");

        BrevoClient missingSender = new BrevoClient(
                new BrevoProperties("xkeysib-123", "", "", null, 0L, 0L),
                RestClient.builder().build()
        );
        assertThatThrownBy(() -> missingSender.sendEmail(new BrevoClient.BrevoEmailRequest(
                "", "to@example.com", List.of(), null, "Sub", "Body", List.of()
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("verified Brevo sender email");
    }
}
