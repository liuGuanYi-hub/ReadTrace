package com.readtrace.server.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "readtrace.ai")
public record AiProxyProperties(
        boolean enabled,
        String apiBaseUrl,
        String apiKey,
        String defaultModel,
        int hourlyLimit
) {
    public AiProxyProperties {
        if (apiBaseUrl == null || apiBaseUrl.isBlank()) {
            apiBaseUrl = "https://api.b.ai/v1";
        } else {
            apiBaseUrl = apiBaseUrl.trim().replaceAll("/+$", "");
        }
        if (defaultModel == null || defaultModel.isBlank()) {
            defaultModel = "glm-5.3-flash";
        } else {
            defaultModel = defaultModel.trim();
        }
        if (hourlyLimit <= 0) {
            hourlyLimit = 30;
        }
    }

    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }
}
