package com.pingboard.monitor.service;

import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class RestClientHttpPingClient implements HttpPingClient {
    private final MeterRegistry metrics;
    private final TargetCatalog targets;
    private final Duration timeout;
    private final HttpClient client;

    public RestClientHttpPingClient(MeterRegistry metrics, TargetCatalog targets,
            @Value("${pingboard.checker.connect-timeout:PT3S}") Duration connectTimeout,
            @Value("${pingboard.checker.read-timeout:PT5S}") Duration readTimeout) {
        this.metrics = metrics;
        this.targets = targets;
        timeout = readTimeout;
        client = HttpClient.newBuilder().connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public PingResult ping(String url) {
        targets.require(url);
        long start = System.nanoTime();
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(timeout).GET().build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            int code;
            try (var body = response.body()) {
                code = response.statusCode();
            }
            if (code >= 200 && code < 300) {
                metrics.counter("pingboard.monitor.checks", "result", "success").increment();
                return PingResult.success(code, elapsed(start));
            }
            return failed(start, code, "HTTP " + code);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("점검이 중단됐습니다.");
        } catch (java.net.http.HttpTimeoutException ex) {
            return failed(start, null, "응답 시간 초과");
        } catch (IOException ex) {
            return failed(start, null, "서비스에 연결할 수 없습니다.");
        }
    }

    private PingResult failed(long start, Integer status, String reason) {
        metrics.counter("pingboard.monitor.checks", "result", "failure").increment();
        return PingResult.failure(status, elapsed(start), reason);
    }

    private long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
