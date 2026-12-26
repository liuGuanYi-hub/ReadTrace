package com.readtrace.server.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.readtrace.server.config.AuthProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class HttpRelayOtpMailSenderTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    private String startEchoServer(AtomicReference<String> bodyRef, AtomicReference<String> authRef) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/emails", ex -> {
            authRef.set(ex.getRequestHeaders().getFirst("Authorization"));
            bodyRef.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] resp = "{\"id\":\"mail-1\"}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, resp.length);
            ex.getResponseBody().write(resp);
            ex.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/emails";
    }

    private AuthProperties dummyAuthProps() {
        return new AuthProperties(300, 60, 10, 5, 604800, 2592000, "http-relay", java.util.List.of(), "", 5, 300);
    }

    @Test
    void resendFormatUsesArrayToAndOmitsExpiresInSeconds() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> auth = new AtomicReference<>();
        String url = startEchoServer(body, auth);
        ObjectMapper om = new ObjectMapper();

        HttpRelayOtpMailSender sender = new HttpRelayOtpMailSender(
                om, dummyAuthProps(), url, "YOUR_KEY", "ReadTrace <noreply@example.com>", "resend"
        );
        sender.sendOtp("reader@example.com", "123456", 300);

        JsonNode json = om.readTree(body.get());
        assertThat(auth.get()).isEqualTo("Bearer YOUR_KEY");
        assertThat(json.get("from").asText()).isEqualTo("ReadTrace <noreply@example.com>");
        assertThat(json.get("to").isArray()).isTrue();
        assertThat(json.get("to").get(0).asText()).isEqualTo("reader@example.com");
        assertThat(json.has("expiresInSeconds")).isFalse();
        assertThat(json.get("text").asText()).contains("123456");
    }

    @Test
    void autoDetectsResendByUrlAndKeepsGenericFormatOtherwise() {
        ObjectMapper om = new ObjectMapper();
        HttpRelayOtpMailSender resend = new HttpRelayOtpMailSender(
                om, dummyAuthProps(), "https://api.resend.com/emails", "", "noreply@example.com", "auto"
        );
        assertThat(resend.isResendFormat()).isTrue();
        assertThat(resend.buildPayload("u@example.com", "654321", 300)).doesNotContainKey("expiresInSeconds");

        HttpRelayOtpMailSender generic = new HttpRelayOtpMailSender(
                om, dummyAuthProps(), "https://relay.example.com/send", "", "noreply@example.com", "auto"
        );
        assertThat(generic.isResendFormat()).isFalse();
        assertThat(generic.buildPayload("u@example.com", "654321", 300))
                .containsEntry("to", "u@example.com")
                .containsEntry("expiresInSeconds", 300L);
    }
}
