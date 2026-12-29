package com.quotax.server.message;

import java.security.Principal;
import java.util.UUID;

import com.quotax.common.ApiPaths;
import com.quotax.common.MessageConstants;
import com.quotax.common.MessageConstants.Status;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.RetryMessageDTO;
import com.quotax.pojo.vo.MessageMonitorVO;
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

    // 查询当前积压、失败原因和所选时段的每日投递结果。
    @GetMapping(MessageConstants.MONITOR)
    MessageMonitorVO monitor(@RequestParam(required = false) String appId,
                             @RequestParam(defaultValue = "" + MessageConstants.WEEK_DAYS) int days) {
        return messages.monitor(appId, days);
    }

    // 为工作台提供全部应用及共享预算的投递失败数。
    @GetMapping(MessageConstants.FAILED_COUNT)
    long failedCount() {
        return messages.failedCount();
    }

    // 按消息状态、应用范围和是否超时查询投递记录。
    @GetMapping
    MessagePageVO list(@RequestParam(required = false) Status status, @RequestParam(required = false) String appId,
                       @RequestParam(defaultValue = "1") int page,
                       @RequestParam(defaultValue = "false") boolean overdueOnly) {
        return messages.list(status, appId, page, overdueOnly);
    }

    // 使用当前运营身份重新排队一条失败消息。
    @PostMapping(MessageConstants.RETRY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void retry(Principal operator, @PathVariable UUID id, @Valid @RequestBody RetryMessageDTO request) {
        messages.retry(id.toString(), request, operator.getName());
    }
}
