package com.quotax.server.identity;

import java.util.List;

import com.quotax.common.ApiPaths;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.NewAppDTO;
import com.quotax.pojo.vo.AppVO;
import com.quotax.pojo.vo.IssuedKeyVO;
import com.quotax.pojo.vo.KeyVO;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiPaths.ADMIN_V1 + "/apps")
@SecurityRequirement(name = SecurityConstants.OPERATOR_SESSION_SCHEME)
class AppAdminController {
    private final IdentityService service;

    // 注入管理应用和 API Key 的服务。
    AppAdminController(IdentityService service) {
        this.service = service;
    }

    // 返回管理台的应用列表。
    @GetMapping
    List<AppVO> apps() {
        return service.apps();
    }

    // 校验应用名称并创建调用应用。
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    AppVO create(@Valid @RequestBody NewAppDTO input) {
        return service.createApp(input.name());
    }

    // 返回指定应用的 Key 列表。
    @GetMapping("/{appId}/keys")
    List<KeyVO> keys(@PathVariable String appId) {
        return service.keys(appId);
    }

    // 签发新 Key 并返回一次明文，响应禁止缓存。
    @PostMapping("/{appId}/keys")
    ResponseEntity<IssuedKeyVO> issue(@PathVariable String appId) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(service.issueKey(appId));
    }

    // 吊销指定应用下的 Key，成功后返回空响应。
    @DeleteMapping("/{appId}/keys/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@PathVariable String appId, @PathVariable String id) {
        service.revokeKey(appId, id);
    }
}
