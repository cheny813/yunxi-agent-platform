package io.yunxi.example.nutritionist.bff;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/**
 * 终端用户标识的唯一解析入口。
 *
 * <p>只读取网关注入的可信请求头，忽略浏览器在请求体或查询参数中自报的 userId。
 * 信任前提是部署形态约束：前置网关必须剥离外部客户端自带的同名请求头（默认
 * {@code X-End-User}），BFF 只面向内网，不做请求来源校验——直连 BFF 的调用方可
 * 伪造该头冒充任意终端用户，把 BFF 暴露给不可信来源属于部署错误。</p>
 */
@Component
public final class EndUserResolver {

    private static final String DEFAULT_USER_ID = "demo-user";

    private final BffProperties properties;

    public EndUserResolver(BffProperties properties) {
        this.properties = properties;
    }

    /** 从可信请求头解析终端用户标识，缺失或空白时回退到示例用户。 */
    public String resolve(HttpServletRequest request) {
        String userId = request.getHeader(properties.getAllowedUserHeader());
        return userId == null || userId.isBlank() ? DEFAULT_USER_ID : userId;
    }
}
