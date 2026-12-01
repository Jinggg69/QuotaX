package com.quotax.server.gateway;

import com.quotax.pojo.dto.CallingApplicationDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.vo.CallVO;
import com.quotax.server.web.ApiException;
import org.springframework.stereotype.Service;

@Service
public class CallService {
    // 校验调用请求，预占额度并在事务提交后调用上游。
    public CallVO submit(CallingApplicationDTO app, String route, String requestKey, ParametersDTO parameters) {
        // TODO: Validate route and parameters, reserve points, and invoke the provider after commit.
        throw ApiException.pending();
    }

    // 按请求编号查询当前应用可访问的调用记录。
    public CallVO find(CallingApplicationDTO app, String requestId) {
        // TODO: Scope lookup by app.id() and return 404 for inaccessible requests.
        throw ApiException.pending();
    }
}
