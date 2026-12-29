package com.quotax.server.message;

import java.security.Principal;
import java.util.UUID;

import com.quotax.common.ApiPaths;
import com.quotax.common.MessageConstants;
import com.quotax.common.MessageConstants.Status;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.RetryMessageDTO;
import com.quotax.pojo.vo.MessagePageVO;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiPaths.ADMIN_V1 + MessageConstants.PATH)
@SecurityRequirement(name = SecurityConstants.OPERATOR_SESSION_SCHEME)
class MessageController {
    private final MessageAdminService messages;

    // 注入消息查询和失败重试服务。
    MessageController(MessageAdminService messages) {
        this.messages = messages;
    }

    // 按消息状态和应用范围查询投递记录。
    @GetMapping
    MessagePageVO list(@RequestParam(required = false) Status status, @RequestParam(required = false) String appId,
                       @RequestParam(defaultValue = "1") int page) {
        return messages.list(status, appId, page);
    }

    // 使用当前运营身份重新排队一条失败消息。
    @PostMapping(MessageConstants.RETRY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void retry(Principal operator, @PathVariable UUID id, @Valid @RequestBody RetryMessageDTO request) {
        messages.retry(id.toString(), request, operator.getName());
    }
}
