package io.yunxi.app.admin;

import io.yunxi.observability.ScheduledRunQuery;
import io.yunxi.observability.ScheduledRunRecord;
import io.yunxi.observability.ScheduledRunStore;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制平面：调度执行记录查询（只读）。
 *
 * <p>红线：tenantId 必填，不提供跨租户无过滤全量入口。查询条件经 {@link ScheduledRunQuery} 统一校验，
 * 非法参数（空租户、分页越界）返回 400。</p>
 */
@RestController
@RequestMapping("/v1/admin/scheduled-runs")
public class ScheduledRunQueryController {

    private final ScheduledRunStore runStore;

    public ScheduledRunQueryController(ScheduledRunStore runStore) {
        this.runStore = runStore;
    }

    /** 按租户分页查询调度执行记录（时间倒序），可选 agentId / status 过滤；附成功 / 失败计数。 */
    @GetMapping
    public ResponseEntity<?> query(
            @RequestParam(name = "tenantId") String tenantId,
            @RequestParam(name = "agentId", required = false) String agentId,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "offset", defaultValue = "0") int offset,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        try {
            ScheduledRunQuery query = new ScheduledRunQuery(tenantId, agentId, status, offset, limit);
            List<ScheduledRunRecord> rows = runStore.query(query);
            long ok = rows.stream().filter(r -> "OK".equals(r.status())).count();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("total", rows.size());
            body.put("ok", ok);
            body.put("failed", rows.size() - ok);
            body.put("runs", rows);
            return ResponseEntity.ok(body);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
