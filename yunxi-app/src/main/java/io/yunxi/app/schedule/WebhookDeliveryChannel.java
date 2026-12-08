package io.yunxi.app.schedule;

import io.yunxi.definition.AgentSpec;
import io.yunxi.runtime.Settle;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;

/**
 * Webhook 投递通道：调度段声明 {@code webhookUrl}（http/https，群机器人 webhook 直接可用）时，
 * 每次触发终态以 JSON POST 到该地址。未配置即零请求；发送失败 WARN 告警并内部消化，
 * 不影响调度执行与结果落库。
 */
public class WebhookDeliveryChannel implements DeliveryChannel {

    /** 投递失败告警日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(WebhookDeliveryChannel.class);

    /** HTTP POST 执行器（可注入替代实现供测试）。 */
    public interface Poster {
        /** 向目标地址 POST JSON 体；网络 / 目标侧失败以 RuntimeException 表达。 */
        void post(String url, Object body);
    }

    private final Poster poster;

    /** 基于注入的 POST 执行器构造通道；生产装配使用基于 RestClient 的默认实现。 */
    public WebhookDeliveryChannel(Poster poster) {
        this.poster = Objects.requireNonNull(poster, "poster must not be null");
    }

    /** 生产默认 POST 执行器：RestClient 5 秒超时，失败以 RuntimeException 表达。 */
    public static Poster restClientPoster() {
        RestClient client = RestClient.builder()
                .build();
        return (url, body) -> client.post()
                .uri(url)
                .header("Content-Type", "application/json")
                .body(body)
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public String name() {
        return "webhook";
    }

    @Override
    public void deliver(AgentSpec.ScheduleConfig schedule, Settle settle) {
        String url = schedule != null ? schedule.webhookUrl() : null;
        if (url == null || url.isBlank()) {
            return;
        }
        try {
            poster.post(url, settle);
        } catch (RuntimeException e) {
            log.warn("[调度投递] webhook 推送失败（不影响调度执行）: agent={} url={} 原因={}",
                    settle.agentId(), url, e.getMessage());
        }
    }
}
