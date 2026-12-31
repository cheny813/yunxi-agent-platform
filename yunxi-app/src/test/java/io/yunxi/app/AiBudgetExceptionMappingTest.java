package io.yunxi.app;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.yunxi.app.billing.AiBudgetExceededException;
import io.yunxi.app.tenant.TenantQuotaExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 预算超限异常经全局 ControllerAdvice 在真实 MockMvc 解析链中映射为 429 与固定错误码。 */
class AiBudgetExceptionMappingTest {

    @RestController
    static class ThrowingEndpoint {
        @GetMapping("/v1/admin/test-raise-ai-budget")
        String raise() {
            throw new AiBudgetExceededException("k:PLATFORM:platform", "COST", 100, "budget exceeded");
        }
    }

    @Test
    void budgetExceededMapsToHttp429WithStableCodeViaAdvice() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new ThrowingEndpoint())
                .setControllerAdvice(new TenantQuotaExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();

        mockMvc.perform(get("/v1/admin/test-raise-ai-budget"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("ai_budget_exceeded"))
                .andExpect(jsonPath("$.budgetKey").value("k:PLATFORM:platform"));
    }
}
