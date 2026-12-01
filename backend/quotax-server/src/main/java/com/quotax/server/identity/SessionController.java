package com.quotax.server.identity;

import java.security.Principal;
import com.quotax.common.ApiPaths;
import com.quotax.pojo.vo.CsrfVO;
import com.quotax.pojo.vo.OperatorVO;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(ApiPaths.ADMIN_SESSION)
class SessionController {
    // 从当前会话返回已登录运营人员的用户名。
    @GetMapping
    OperatorVO current(Principal principal) {
        return new OperatorVO(principal.getName());
    }

    // 返回写请求所需的 CSRF 请求头名称和值，并禁止缓存。
    @GetMapping("/csrf")
    ResponseEntity<CsrfVO> csrf(CsrfToken token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new CsrfVO(token.getHeaderName(), token.getToken()));
    }
}
