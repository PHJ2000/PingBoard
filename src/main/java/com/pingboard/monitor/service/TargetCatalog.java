package com.pingboard.monitor.service;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Health URLs belong to the deployment. The web client selects an exact entry. */
@Component
public class TargetCatalog {
    private final List<String> entries;

    public TargetCatalog(@Value("${pingboard.checker.targets:}") String targets) {
        entries = Arrays.stream(targets.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .distinct()
                .toList();
        for (String entry : entries) {
            if (!valid(entry)) {
                throw new IllegalStateException("PINGBOARD_TARGETS requires HTTP(S) health URLs without credentials, queries or fragments.");
            }
        }
    }

    private boolean valid(String entry) {
        try {
            URI uri = URI.create(entry);
            return entry.length() <= 500 && uri.getScheme() != null
                    && Set.of("https", "http").contains(uri.getScheme()) && uri.getHost() != null
                    && uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && uri.getPort() != 0 && uri.getPort() <= 65535;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public void require(String url) {
        if (!entries.contains(url)) {
            throw new IllegalArgumentException("운영 설정에 등록된 점검 주소를 선택해 주세요.");
        }
    }

    public List<String> entries() {
        return entries;
    }
}
