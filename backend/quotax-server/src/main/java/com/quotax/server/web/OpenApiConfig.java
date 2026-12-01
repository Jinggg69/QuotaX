package com.quotax.server.web;

import com.quotax.common.SecurityConstants;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class OpenApiConfig {
    // 配置 API 文档及应用 Key、运营会话两种鉴权方式。
    @Bean
    OpenAPI quotaxApi() {
        return new OpenAPI().info(new Info().title("QuotaX API").version("v1"))
                .components(new Components().addSecuritySchemes(SecurityConstants.API_KEY_SCHEME,
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer"))
                        .addSecuritySchemes(SecurityConstants.OPERATOR_SESSION_SCHEME, new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.COOKIE).name("JSESSIONID")));
    }
}
