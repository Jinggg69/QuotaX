package com.quotax.server.billing;

import java.time.Clock;

import com.quotax.common.QuotaConstants;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class BillingConfig {
    // 提供按上海入账时区计时的时钟，便于测试替换为固定时钟。
    @Bean
    Clock billingClock() {
        return Clock.system(QuotaConstants.BOOKING_ZONE);
    }
}
