package com.quotax.server.recovery;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.quotax.pojo.dto.ProviderResultDTO;
import com.quotax.pojo.entity.GatewayCallEntity;
import com.quotax.server.gateway.CallService;
import com.quotax.server.provider.ProviderGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class DefaultRecoveryService implements RecoveryService {
    private static final Logger log = LoggerFactory.getLogger(DefaultRecoveryService.class);
    private static final int RECOVERY_BATCH_SIZE = 50;

    private final CallService callService;
    private final ProviderGateway providerGateway;
    private final boolean enabled;

    // 注入调用网关服务、上游回执查询适配器与定时恢复开关。
    public DefaultRecoveryService(CallService callService, ProviderGateway providerGateway,
                                  @Value("${quotax.recovery.enabled:true}") boolean enabled) {
        this.callService = callService;
        this.providerGateway = providerGateway;
        this.enabled = enabled;
    }

    // 按固定间隔自动触发到期请求的后台核验恢复。
    @Scheduled(fixedDelayString = "${quotax.recovery.fixed-delay-ms:30000}")
    void scheduledRecover() {
        if (enabled) {
            recoverDueRequests();
        }
    }

    // 扫描到期的待核验或滞留调用，向模拟/上游查询回执并推进终态恢复。
    @Override
    public void recoverDueRequests() {
        List<GatewayCallEntity> dueCalls = callService.findDueForRecovery(Instant.now(), RECOVERY_BATCH_SIZE);
        for (GatewayCallEntity call : dueCalls) {
            try {
                Optional<ProviderResultDTO> result = providerGateway.findResult(call.providerRequestId());
                callService.handleRecoveryLookup(call.requestId(), result);
            } catch (RuntimeException e) {
                log.warn("Recovery failed for requestId={} providerRequestId={} error={}",
                        call.requestId(), call.providerRequestId(), e.getClass().getSimpleName());
            }
        }
    }
}
