package com.nuc.music.config;

import com.nuc.music.common.constant.CommonConstants;
import com.nuc.music.common.context.TraceContext;
import com.nuc.music.common.util.StringUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 链路追踪过滤器。
 *
 * <p>优先读取请求头 {@code X-Trace-Id}，不存在则生成 32 位标识；
 * 写入 MDC 供日志输出，并回写到响应头，请求结束后必须清理。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String traceId = request.getHeader(CommonConstants.TRACE_ID_HEADER);
        if (StringUtils.isBlank(traceId)) {
            traceId = TraceContext.generate();
        }
        TraceContext.set(traceId);
        response.setHeader(CommonConstants.TRACE_ID_HEADER, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            TraceContext.clear();
        }
    }
}
