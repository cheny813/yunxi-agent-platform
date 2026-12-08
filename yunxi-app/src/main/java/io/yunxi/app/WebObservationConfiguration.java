package io.yunxi.app;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver;
import java.util.List;

/**
 * 请求体反序列化失败的可观测补强。Spring 默认对 {@link HttpMessageNotReadableException}（含
 * 「Invalid UTF-8 start byte」这类编码错误）只记一条不带请求上下文的 WARN，无法定位是哪个客户端、
 * 哪个端点发来的坏包。本解析器在解析链最前补记方法 / 路径 / 来源地址 / Content-Type / 失败原因，
 * 随后返回 null（不解析）交回 {@link DefaultHandlerExceptionResolver}，响应状态与响应体语义保持不变。
 */
@Configuration
public class WebObservationConfiguration implements WebMvcConfigurer {

    /** 把坏包观测解析器插到解析链最前；它只记日志并返回 null，不改变任何异常的默认处理结果。 */
    @Override
    public void extendHandlerExceptionResolvers(List<HandlerExceptionResolver> resolvers) {
        resolvers.add(0, new MalformedBodyObservationResolver());
    }

    /** 坏包观测解析器：仅记录诊断日志，不消费异常（返回 null 交由后续解析器按默认语义处置）。 */
    static final class MalformedBodyObservationResolver implements HandlerExceptionResolver {

        /** 日志器：记录坏包请求的来源与失败原因。 */
        private static final Logger log = LoggerFactory.getLogger(MalformedBodyObservationResolver.class);

        /** 仅对请求体反序列化失败补记上下文日志；其余异常一律不处理。 */
        @Override
        public org.springframework.web.servlet.ModelAndView resolveException(
                HttpServletRequest request, HttpServletResponse response,
                Object handler, Exception ex) {
            if (ex instanceof HttpMessageNotReadableException) {
                Throwable cause = ex.getCause();
                log.warn("Malformed request body rejected: method={} path={} remote={} contentType={} "
                                + "detail={} cause={}",
                        request.getMethod(), request.getRequestURI(), request.getRemoteAddr(),
                        request.getContentType(), ex.getMessage(),
                        cause == null ? "n/a" : cause.getClass().getSimpleName() + ": " + cause.getMessage());
            }
            return null;
        }
    }
}
