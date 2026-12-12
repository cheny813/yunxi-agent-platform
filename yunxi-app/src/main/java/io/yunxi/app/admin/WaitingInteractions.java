package io.yunxi.app.admin;

import io.agentscope.durable.DurableTypes.EventPage;
import io.agentscope.durable.DurableTypes.Interaction;
import io.agentscope.durable.DurableTypes.PublicEvent;
import io.agentscope.durable.DurableTypes.SessionKey;
import io.agentscope.durable.DurableTypes.ThreadKey;
import io.agentscope.durable.DurableTypes.TurnStatus;
import io.agentscope.durable.DurableTypes.TurnView;
import io.agentscope.durable.SessionBackend;
import java.util.ArrayList;
import java.util.List;

/**
 * WAITING Turn 的待审交互投影：会话 → 线程 → Turn 逐级枚举（框架无跨会话状态索引，
 * 只提供这些游标分页枚举原语），过滤出 status=WAITING 且存在 pending 人工交互的 Turn。
 * 待审状态唯一真相源是 SessionBackend，本类只做实时投影，不持有任何状态副本。
 *
 * <p>等待起点（SLA 时钟）取框架事件日志：Turn 每次进入 WAITING 时框架都发布带 occurredAt 的
 * {@code turn.waiting} 事件，最新一条即本轮等待起点；事件不可得（如被保留期清理）时返回 null，
 * 消费方不得对无时钟的候选做超时动作。</p>
 */
final class WaitingInteractions {

    /** 线程 / Turn / 事件分页的每批读取行数。 */
    static final int PAGE_LIMIT = 100;

    /** 事件日志回扫的页数上界：等待起点只在近期事件里，超界视为不可得。 */
    private static final int MAX_EVENT_PAGES = 10;

    private WaitingInteractions() {
    }

    /** 单个待审候选：定位键 + 等待起点 + pending 人工交互清单。 */
    record Candidate(
            ThreadKey thread, String turnId, String waitingKey, Long waitingSince,
            List<Interaction> pending) {
    }

    /** 枚举一个会话下所有线程的 WAITING Turn，投影出仍有 pending 人工交互的候选。 */
    static List<Candidate> collect(SessionBackend backend, SessionKey session) {
        List<Candidate> items = new ArrayList<>();
        String threadCursor = null;
        do {
            var threads = backend.threads(session, threadCursor, PAGE_LIMIT);
            threadCursor = threads.cursor();
            for (var threadView : threads.items()) {
                collectThread(backend, threadView.definition().key(), items);
            }
        } while (threadCursor != null);
        return items;
    }

    /** 逐线程枚举 Turn，过滤 WAITING 且存在 pending 人工（非 automatic）交互的候选。 */
    private static void collectThread(
            SessionBackend backend, ThreadKey thread, List<Candidate> items) {
        String turnCursor = null;
        do {
            var turns = backend.turns(thread, turnCursor, PAGE_LIMIT);
            turnCursor = turns.cursor();
            for (TurnView turn : turns.items()) {
                if (turn.status() != TurnStatus.WAITING) {
                    continue;
                }
                List<Interaction> pending = backend.interactions(thread, turn.turnId()).stream()
                        .filter(item -> "pending".equals(item.status()) && !item.automatic())
                        .toList();
                if (pending.isEmpty()) {
                    continue;
                }
                items.add(new Candidate(thread, turn.turnId(),
                        turn.waiting() == null ? "" : turn.waiting().key(),
                        waitingSince(backend, thread, turn.turnId()), pending));
            }
        } while (turnCursor != null);
    }

    /**
     * 该 Turn 本轮等待起点：事件流 newest-first 回扫，第一条 {@code turn.waiting} 事件的
     * occurredAt；页数超上界或读不到即 null（不猜测）。
     */
    static Long waitingSince(SessionBackend backend, ThreadKey thread, String turnId) {
        String cursor = null;
        for (int page = 0; page < MAX_EVENT_PAGES; page++) {
            EventPage events = backend.eventsBefore(thread, cursor, PAGE_LIMIT);
            if (events == null || events.events() == null) {
                return null;
            }
            for (PublicEvent event : events.events()) {
                if ("turn.waiting".equals(event.type()) && turnId.equals(event.turnId())) {
                    return event.occurredAt();
                }
            }
            if (events.cursor() == null) {
                return null;
            }
            cursor = events.cursor();
        }
        return null;
    }
}
