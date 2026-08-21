package com.warehouse.grain.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "app.cors")
@Getter
@Setter
public class CorsProperties {

    /** Origin patterns permitted to call the API. Defaults suit a local Vite dev server. */
    private List<String> allowedOrigins = List.of("http://localhost:5173", "http://127.0.0.1:5173");
}
