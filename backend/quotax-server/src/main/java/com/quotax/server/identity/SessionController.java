package com.quotax.server.identity;

import java.security.Principal;
import com.quotax.common.ApiPaths;
import com.quotax.pojo.vo.CsrfVO;
import com.quotax.pojo.vo.OperatorVO;
import com.quotax.server.provider.ProviderGateway;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(ApiPaths.ADMIN_SESSION)
class SessionController {
    private final ProviderGateway provider;

    // 读取当前启用的模型信息，避免管理台把付费调用展示为模拟演示。
    SessionController(ProviderGateway provider) {
        this.provider = provider;
    }

    // 返回运营人员和当前上游的公开配置，不包含任何密钥。
    @GetMapping
    OperatorVO current(Principal principal) {
        return new OperatorVO(principal.getName(), provider.providerType(), provider.modelName());
    }

    // 返回写请求所需的 CSRF 请求头名称和值，并禁止缓存。
    @GetMapping("/csrf")
    ResponseEntity<CsrfVO> csrf(CsrfToken token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new CsrfVO(token.getHeaderName(), token.getToken()));
    }
}
