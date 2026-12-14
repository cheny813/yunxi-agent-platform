package io.yunxi.app.config;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 模型 Provider 白名单只读端点：供管理端展示当前可用的 providerId（启动期 SPI 固定），
 * 写入面（目录条目）只可引用这些 id，无法从 HTTP 扩充工厂或加载类名。
 */
@RestController
@RequestMapping("/v1/admin/model-catalog/providers")
public class ModelProviderWhitelistController {

    /** 启动期固定的白名单。 */
    private final ModelProviderWhitelist whitelist;

    /** 注入白名单构造只读控制器。 */
    public ModelProviderWhitelistController(ModelProviderWhitelist whitelist) {
        this.whitelist = Objects.requireNonNull(whitelist, "whitelist");
    }

    /** 返回全部可用 providerId 与 SPI 来源分布。 */
    @GetMapping
    public Map<String, Object> get() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("allowedProviderIds", whitelist.allowedProviderIds());
        result.put("spiProviderIds", whitelist.spiProviderIds());
        return result;
    }
}
