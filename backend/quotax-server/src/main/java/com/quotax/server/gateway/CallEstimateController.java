package com.quotax.server.gateway;

import com.quotax.common.ApiPaths;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.vo.CallEstimateVO;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@SecurityRequirement(name = SecurityConstants.OPERATOR_SESSION_SCHEME)
class CallEstimateController {
    private final CallService calls;

    // 复用正式调用的校验和计价服务。
    CallEstimateController(CallService calls) {
        this.calls = calls;
    }

    // 仅向运营会话提供只读试算，禁止缓存共享余额。
    @PostMapping(ApiPaths.ADMIN_CALL_ESTIMATE)
    ResponseEntity<CallEstimateVO> estimate(@PathVariable String routeCode, @RequestBody ParametersDTO parameters) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(calls.estimate(routeCode, parameters));
    }
}
