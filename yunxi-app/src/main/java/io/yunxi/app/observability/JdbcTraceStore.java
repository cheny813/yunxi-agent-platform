package io.yunxi.app.observability;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.yunxi.observability.TraceQuery;
import io.yunxi.observability.TraceRecord;
import io.yunxi.observability.TraceStore;
import io.yunxi.observability.TraceSummary;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 轨迹的 PostgreSQL 落库实现（生产唯一 {@link TraceStore} 实现）。
 *
 * <p>数据库是集群共享真相源：任意实例写入后，其它实例与管理端查询读到同一行；
 * 同 traceId 幂等覆盖（主键 upsert）。表由部署期 SQL 脚本创建，本类只读写不建表；
 * 复用平台 {@code configCenterDataSource}（与 ConfigCenter / 审计 / 调度记录同库同拓扑），
 * MyBatis 核心 API 无 starter。</p>
 *
 * <p>写入走有界异步队列：{@link #record(TraceRecord)} 只在调用线程做 spans 序列化，
 * 随后入队即返回，由单条守护线程逐条 upsert——轨迹是观测旁路，不占业务调用链的数据库耗时。
 * 读到刚写入的轨迹是最终一致的：写线程排干队列前，read / query 可能暂时读不到。
 * 队列满或落库失败均 fail-observable（WARN 丢弃），不阻断业务、不无界占内存。
 * 读操作降级为 null / 空列表，不让单条坏数据阻断整个查询。</p>
 *
 * <p>关闭语义：{@link #close()} 先投递关闭哨兵再等待写线程排干队列（守护线程随 JVM 退出的
 * 在途轨迹会丢失，属可接受的旁路损失）。Spring 装配中本实现被租户维度装饰器包装，
 * 停机排水经装饰器的 close 委托触达。</p>
 */
public final class JdbcTraceStore implements TraceStore, AutoCloseable {

    /** 轨迹落库失败告警日志入口。 */
    private static final Logger log = LoggerFactory.getLogger(JdbcTraceStore.class);
    /** 表名安全白名单正则：只允许字母/数字/下划线且首字符非数字，防 SQL 注入。 */
    private static final Pattern SAFE_TABLE = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");
    /** spans JSON 反序列化目标类型。 */
    private static final TypeReference<List<Map<String, Object>>> SPANS_TYPE = new TypeReference<>() {
    };
    /** 写队列容量：超限丢弃并 WARN，防慢库拖垮业务线程或队列无界占内存。 */
    static final int QUEUE_CAPACITY = 1024;
    /** 保留期清理单批行数：分批删除避免大表全量 DELETE 的长事务与长锁。 */
    static final int PURGE_BATCH_SIZE = 500;
    /** 关闭哨兵：仅按引用比对识别，真实行永远是不同实例，不会误伤。 */
    private static final TraceStoreRow CLOSE_SIGNAL = new TraceStoreRow("", "", "", "", "", "", 0);

    /** MyBatis 会话工厂：复用平台 DataSource。 */
    private final SqlSessionFactory sqlSessionFactory;
    /** JSON 序列化器：spans 列表与 JSON 字符串互转。 */
    private final ObjectMapper mapper;
    /** 目标轨迹表名（构造时已白名单校验）。 */
    private final String table;
    /** 有界落库写队列：元素为已序列化的行。 */
    private final LinkedBlockingQueue<TraceStoreRow> queue = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
    /** 单条落库守护写线程。 */
    private final Thread writer;
    /** 关闭标记：关闭后拒绝再入队；保证 close 幂等。 */
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /** 基于数据源与已校验表名构造轨迹落库实现，并启动守护写线程。 */
    public JdbcTraceStore(DataSource dataSource, String table) {
        Objects.requireNonNull(dataSource, "dataSource");
        if (table == null || !SAFE_TABLE.matcher(table).matches()) {
            throw new IllegalArgumentException("非法轨迹表名（只允许字母/数字/下划线，首字符非数字）: " + table);
        }
        this.table = table;
        Environment environment = new Environment(
                "yunxi-trace-store", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.addMapper(TraceStoreMapper.class);
        this.sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
        this.mapper = new ObjectMapper();
        this.writer = new Thread(this::drainLoop, "yunxi-trace-writer");
        this.writer.setDaemon(true);
        this.writer.start();
    }

    /** 序列化 spans 后入队即返回；序列化失败或队列满仅 WARN 丢弃，不中断业务。实际落库由写线程完成。 */
    @Override
    public void record(TraceRecord record) {
        if (closed.get()) {
            log.warn("[Trace] 存储已关闭，轨迹丢弃: traceId={}", record.traceId());
            return;
        }
        try {
            String spansJson = mapper.writeValueAsString(record.spans() == null ? List.of() : record.spans());
            if (!queue.offer(TraceStoreRow.from(record, spansJson))) {
                log.warn("[Trace] 落库写队列已满（容量{}），轨迹丢弃: traceId={}", QUEUE_CAPACITY, record.traceId());
            }
        } catch (JsonProcessingException e) {
            log.warn("[Trace] spans 序列化失败，轨迹丢弃: traceId={}: {}", record.traceId(), e.getMessage());
        }
    }

    /** 写线程主循环：逐条取队首行落库；取到关闭哨兵即退出（此前入队的行已全部处理完）。 */
    private void drainLoop() {
        try {
            while (true) {
                TraceStoreRow row = queue.take();
                if (row == CLOSE_SIGNAL) {
                    return;
                }
                upsertRow(row);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 单行 upsert；失败仅 WARN 跳过该行，不让单行故障终止写线程。 */
    private void upsertRow(TraceStoreRow row) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            session.getMapper(TraceStoreMapper.class).upsert(table, row);
        } catch (RuntimeException e) {
            log.warn("[Trace] 轨迹落库失败，fail-observable 跳过: traceId={}: {}", row.traceId(), e.getMessage());
        }
    }

    /** 投递关闭哨兵并等待写线程排干队列（守护线程，超时上限 10 秒）；幂等。 */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            queue.put(CLOSE_SIGNAL);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        try {
            writer.join(TimeUnit.SECONDS.toMillis(10));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 按 traceId 读取轨迹行并反序列化 spans；不存在返回 null，坏数据降级 null 不阻断。 */
    @Override
    public TraceRecord read(String traceId) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            TraceStoreRow row = session.getMapper(TraceStoreMapper.class).findById(table, traceId);
            return row == null ? null : row.toRecord(parseSpans(row.spansJson()));
        } catch (JsonProcessingException e) {
            log.warn("[Trace] spans 反序列化失败，降级为空轨迹: traceId={}: {}", traceId, e.getMessage());
            return null;
        } catch (RuntimeException e) {
            log.warn("[Trace] 轨迹读取失败，fail-open 返回 null: traceId={}: {}", traceId, e.getMessage());
            return null;
        }
    }

    /** 按租户 + 可选条件分页查询概要投影（创建时间倒序），失败 fail-observable 返回空；单行坏数据跳过该行不阻断整页。 */
    @Override
    public List<TraceSummary> query(TraceQuery query) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            List<TraceSummaryRow> rows = session.getMapper(TraceStoreMapper.class).query(table, query);
            List<TraceSummary> summaries = new ArrayList<>(rows.size());
            for (TraceSummaryRow row : rows) {
                try {
                    summaries.add(row.toSummary());
                } catch (RuntimeException e) {
                    // 单行坏数据（created_at 非法时刻）只 WARN 跳过该行，不让它把整页查询清空。
                    log.warn("[Trace] 行转换失败，跳过坏行: traceId={}: {}", row.traceId(), e.getMessage());
                }
            }
            return summaries;
        } catch (RuntimeException e) {
            log.warn("[Trace] 轨迹查询失败，fail-open 返回空: tenant={}: {}", query.tenantId(), e.getMessage());
            return List.of();
        }
    }

    /** spans JSON 反序列化；失败 WARN 并降级为空列表，不让单条坏数据阻断整个查询。 */
    private List<Map<String, Object>> parseSpans(String json) throws JsonProcessingException {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return mapper.readValue(json, SPANS_TYPE);
    }

    /** 保留期清理：分批删除早于截止时刻的轨迹行（运维全表操作），返回删除总行数；失败仅 WARN。
     *  与异步写队列的时序：尚未排干的在途行可能在本轮清理后落库，留待下一轮清理周期删除。 */
    @Override
    public int purgeOlderThan(java.time.Instant cutoff) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            TraceStoreMapper mapper = session.getMapper(TraceStoreMapper.class);
            String cutoffText = io.yunxi.observability.IsoTimestamps.fixedWidth(cutoff);
            int removed = 0;
            int batch;
            do {
                batch = mapper.purgeBefore(table, cutoffText, PURGE_BATCH_SIZE);
                removed += batch;
            } while (batch == PURGE_BATCH_SIZE);
            return removed;
        } catch (RuntimeException e) {
            log.warn("[Trace] 保留期清理失败（不影响业务链路）: cutoff={}: {}", cutoff, e.getMessage());
            return 0;
        }
    }
}
