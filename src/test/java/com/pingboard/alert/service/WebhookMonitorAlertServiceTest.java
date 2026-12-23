package com.pingboard.alert.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pingboard.alert.config.AlertProperties;
import com.pingboard.alert.config.AlertProvider;
import com.pingboard.monitor.domain.Monitor;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpServerErrorException;

class WebhookMonitorAlertServiceTest {
    @Test
    void failureAndRecoveryUseTheConfiguredPayloadAndRejectDeliveryErrors() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var requests = new LinkedBlockingQueue<JsonNode>();
        var mapper = new ObjectMapper();
        server.createContext("/hook", exchange -> {
            try (exchange) {
                requests.add(mapper.readTree(exchange.getRequestBody()));
                exchange.sendResponseHeaders(requests.size() == 3 ? 503 : 204, -1);
            }
        });
        server.start();
        try {
            var settings = new AlertProperties();
            settings.setWebhookUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/hook");
            var alerts = new WebhookMonitorAlertService(settings);
            var monitor = new Monitor("<order>", "https://example.com", 60, "test", Set.of());
            alerts.notifyFailure(monitor);
            settings.setProvider(AlertProvider.SLACK);
            alerts.notifyRecovery(monitor);
            assertThatThrownBy(() -> alerts.notifyFailure(monitor))
                    .isInstanceOf(HttpServerErrorException.class);
            assertThat(requests).hasSize(3);
            var first = requests.remove();
            assertThat(first.path("content").asText()).contains("<order> is DOWN");
            assertThat(first.at("/allowed_mentions/parse").toString()).isEqualTo("[]");
            assertThat(requests.remove().path("text").asText()).contains("&lt;order&gt; is UP again");
        } finally {
            server.stop(0);
        }
    }
}
