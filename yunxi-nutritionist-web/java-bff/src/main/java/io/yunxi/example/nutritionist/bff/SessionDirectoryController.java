package io.yunxi.example.nutritionist.bff;

import io.yunxi.example.nutritionist.bff.SessionDirectory.SessionEntry;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 会话目录的读写入口，数据范围限定为当前应用与终端用户。
 */
@RestController
public class SessionDirectoryController {

    private final SessionDirectory sessionDirectory;
    private final BffProperties properties;
    private final EndUserResolver endUserResolver;

    public SessionDirectoryController(SessionDirectory sessionDirectory, BffProperties properties,
                                      EndUserResolver endUserResolver) {
        this.sessionDirectory = sessionDirectory;
        this.properties = properties;
        this.endUserResolver = endUserResolver;
    }

    /**
     * 列出当前应用下可信终端用户的会话；查询参数 userId 不参与身份判定。
     *
     * @param request 浏览器请求
     * @return 会话目录列表
     */
    @GetMapping("/bff/sessions")
    public List<SessionEntry> list(HttpServletRequest request) {
        return sessionDirectory.list(properties.getAppId(), endUserResolver.resolve(request));
    }

    /**
     * 新建或更新一条会话目录记录；请求体 userId 不参与身份判定。
     *
     * <p>存在性由 upsert 原子返回值判定，写入后不再二次 list（二次 list 与并发
     * delete 竞态会在 orElseThrow 处产生 500）。</p>
     *
     * @param httpRequest 浏览器请求
     * @param request     会话编号与标题
     * @return 新建时返回 201，更新时返回 200
     */
    @PostMapping("/bff/sessions")
    public ResponseEntity<SessionEntry> upsert(HttpServletRequest httpRequest,
                                               @RequestBody SessionCreateRequest request) {
        String userId = endUserResolver.resolve(httpRequest);
        SessionDirectory.UpsertResult result =
                sessionDirectory.upsert(properties.getAppId(), userId, request.sessionId(), request.title());
        if (result.entry() == null) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.entry());
    }

    /**
     * 删除可信终端用户下的一条会话目录记录；查询参数 userId 不参与身份判定。
     *
     * @param id          会话编号
     * @param httpRequest 浏览器请求
     * @return 删除成功返回 204，未找到返回 404
     */
    @DeleteMapping("/bff/sessions/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id, HttpServletRequest httpRequest) {
        return sessionDirectory.delete(properties.getAppId(), endUserResolver.resolve(httpRequest), id)
                ? ResponseEntity.noContent().build()
                : ResponseEntity.notFound().build();
    }

    /**
     * 会话目录写入请求。
     *
     * @param sessionId 平台会话编号
     * @param title     会话标题
     */
    public record SessionCreateRequest(String sessionId, String title) {
    }
}
