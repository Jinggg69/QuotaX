package com.quotax.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class QuotaXApplication {
    // 启动 QuotaX 的 Spring Boot 应用。
    public static void main(String[] args) {
        SpringApplication.run(QuotaXApplication.class, args);
    }
}
