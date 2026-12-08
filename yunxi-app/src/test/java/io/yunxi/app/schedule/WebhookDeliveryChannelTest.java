package io.yunxi.app.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.yunxi.definition.AgentSpec;
import io.yunxi.runtime.Settle;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

/**
 * Webhook 投递通道契约：调度段未配置 webhookUrl 时零发送；配置后把终态以 JSON POST 到目标，
 * 发送失败 fail-observable（不影响调度执行）。
 */
class WebhookDeliveryChannelTest {

    /** 记录型发送器：替代真实 HTTP 客户端。 */
    static final class RecordingPoster implements WebhookDeliveryChannel.Poster {
        final List<Map.Entry<String, Object>> sent = new CopyOnWriteArrayList<>();
        private final boolean fail;

        RecordingPoster(boolean fail) {
            this.fail = fail;
        }

        @Override
        public void post(String url, Object body) {
            if (fail) {
                throw new IllegalStateException("remote down");
            }
            sent.add(Map.entry(url, body));
        }
    }

    private static AgentSpec.ScheduleConfig schedule(String webhookUrl) {
        return new AgentSpec.ScheduleConfig(
                "CRON", "0 0 8 * * ?", null, null, null, "UTC", "daily", "ops", "t1", webhookUrl);
    }

    private static Settle settle() {
        return Settle.fromError("agent-1", "ops", "scheduled:agent-1", new RuntimeException("boom"));
    }

    @Test
    void blankWebhookUrlSkipsDeliveryWithoutPosting() {
        RecordingPoster poster = new RecordingPoster(false);
        WebhookDeliveryChannel channel = new WebhookDeliveryChannel(poster);

        channel.deliver(schedule(null), settle());
        channel.deliver(schedule("  "), settle());

        assertEquals(0, poster.sent.size(), "未配置 webhookUrl 时不得发起任何 HTTP 请求");
    }

    @Test
    void configuredUrlReceivesJsonPost() {
        RecordingPoster poster = new RecordingPoster(false);
        WebhookDeliveryChannel channel = new WebhookDeliveryChannel(poster);

        channel.deliver(schedule("https://hooks.example.com/x"), settle());

        assertEquals(1, poster.sent.size());
        assertEquals("https://hooks.example.com/x", poster.sent.get(0).getKey());
        Settle body = (Settle) poster.sent.get(0).getValue();
        assertEquals("agent-1", body.agentId());
        assertEquals("EXECUTION_ERROR", body.status().name());
    }

    @Test
    void postFailureIsObservable_notThrown() {
        WebhookDeliveryChannel channel = new WebhookDeliveryChannel(new RecordingPoster(true));

        assertDoesNotThrow(() -> channel.deliver(schedule("https://hooks.example.com/x"), settle()));
    }

    private static void assertDoesNotThrow(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            throw new AssertionError("投递失败必须被通道内部消化，不得抛给调度执行: " + e.getMessage(), e);
        }
    }

    @Test
    void nameIsWebhook() {
        assertEquals("webhook", new WebhookDeliveryChannel(new RecordingPoster(false)).name());
    }
}
