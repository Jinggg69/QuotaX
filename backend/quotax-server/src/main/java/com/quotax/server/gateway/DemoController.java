package com.quotax.server.gateway;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.ApiPaths;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.CallingApplicationDTO;
import com.quotax.pojo.dto.DemoCallDTO;
import com.quotax.pojo.vo.CallVO;
import com.quotax.server.identity.IdentityService;
import com.quotax.server.web.ApiException;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiPaths.ADMIN_V1 + "/demo/calls")
@SecurityRequirement(name = SecurityConstants.OPERATOR_SESSION_SCHEME)
class DemoController {
    private final CallService callService;
    private final IdentityService identityService;
    private final boolean demoEnabled;

    // 注入网关调用服务、应用校验服务及演示模式开关。
    DemoController(CallService callService, IdentityService identityService,
                   @Value("${quotax.demo.enabled:false}") boolean demoEnabled) {
        this.callService = callService;
        this.identityService = identityService;
        this.demoEnabled = demoEnabled;
    }

    // 接收运营人员选定应用、路由和场景的演示调用，仅在演示模式下启用。
    @PostMapping
    CallVO submit(@Valid @RequestBody DemoCallDTO call) {
        if (!demoEnabled) {
            throw new ApiException(HttpStatus.FORBIDDEN, ApiErrorCodes.DEMO_MODE_DISABLED, "当前未开启演示模式");
        }
        identityService.requireApp(call.appId());
        return callService.submit(
                new CallingApplicationDTO(call.appId()),
                call.routeCode(),
                call.requestKey(),
                call.parameters(),
                call.scenario());
    }
}
