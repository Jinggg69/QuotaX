package com.quotax.server.gateway;

import com.quotax.common.ApiPaths;
import com.quotax.common.GatewayConstants;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.CallingApplicationDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.vo.CallVO;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiPaths.APPLICATION_V1 + "/calls")
@SecurityRequirement(name = SecurityConstants.API_KEY_SCHEME)
class CallController {
    private final CallService service;

    // 注入处理应用调用及查询的服务。
    CallController(CallService service) {
        this.service = service;
    }

    // 以已认证应用的身份提交调用，并按处理状态返回 HTTP 响应。
    @PostMapping("/{routeCode}")
    ResponseEntity<CallVO> call(@AuthenticationPrincipal CallingApplicationDTO app,
            @PathVariable String routeCode,
            @RequestHeader(GatewayConstants.IDEMPOTENCY_KEY_HEADER)
            @NotBlank @Size(max = GatewayConstants.IDEMPOTENCY_KEY_MAX_LENGTH) String key,
            @RequestBody ParametersDTO parameters) {
        var call = service.submit(app, routeCode, key, parameters);
        if (call.status() == CallVO.Status.RELEASED) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(call);
        }
        if (call.status() == CallVO.Status.SETTLED) {
            return ResponseEntity.ok(call);
        }
        return ResponseEntity.accepted().body(call);
    }

    // 返回当前应用对指定请求编号可见的调用记录。
    @GetMapping("/{requestId}")
    CallVO find(@AuthenticationPrincipal CallingApplicationDTO app, @PathVariable String requestId) {
        return service.find(app, requestId);
    }
}
