package com.nuc.music.common.context;

import org.slf4j.MDC;

import java.util.UUID;

/**
 * 请求链路上下文。
 *
 * <p>基于 SLF4J MDC 保存 traceId，供日志模板输出；
 * 由接入层过滤器写入，请求结束时必须清理，防止线程池串号。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
public final class TraceContext {

    /** 链路标识在 MDC 中的键名。 */
    public static final String TRACE_ID = "traceId";

    private TraceContext() {
    }

    /**
     * 写入链路标识。
     *
     * @param traceId 链路标识
     */
    public static void set(String traceId) {
        MDC.put(TRACE_ID, traceId);
    }

    /**
     * 获取当前链路标识。
     *
     * @return 链路标识，不存在时返回 null
     */
    public static String get() {
        return MDC.get(TRACE_ID);
    }

    /**
     * 清理链路标识。
     */
    public static void clear() {
        MDC.remove(TRACE_ID);
    }

    /**
     * 生成 32 位无横线链路标识。
     *
     * @return 链路标识
     */
    public static String generate() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
