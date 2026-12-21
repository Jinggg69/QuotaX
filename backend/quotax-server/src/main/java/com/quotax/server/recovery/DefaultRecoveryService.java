package com.quotax.server.recovery;

import java.time.Clock;
import java.util.List;

import com.quotax.pojo.entity.GatewayCallEntity;
import com.quotax.server.gateway.CallService;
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
    private final boolean enabled;
    private final Clock clock;

    // 注入网关、统一时钟与定时恢复开关。
    public DefaultRecoveryService(CallService callService, Clock clock,
                                  @Value("${quotax.recovery.enabled:true}") boolean enabled) {
        this.callService = callService;
        this.clock = clock;
        this.enabled = enabled;
    }

    // 按固定间隔自动触发到期请求的后台核验恢复。
    @Scheduled(fixedDelayString = "${quotax.recovery.fixed-delay-ms:30000}")
    void scheduledRecover() {
        if (enabled) {
            recoverDueRequests();
        }
    }

    // 扫描到期或滞留的调用，交给网关按原供应商判断是否可回查。
    @Override
    public void recoverDueRequests() {
        List<GatewayCallEntity> dueCalls = callService.findDueForRecovery(clock.instant(), RECOVERY_BATCH_SIZE);
        for (GatewayCallEntity call : dueCalls) {
            try {
                callService.recover(call);
            } catch (RuntimeException e) {
                log.warn("Recovery failed for requestId={} providerRequestId={} error={}",
                        call.requestId(), call.providerRequestId(), e.getClass().getSimpleName());
            }
        }
    }
}
