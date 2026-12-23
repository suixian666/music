package com.nuc.music.common.constant;

/**
 * 网关与内部接口统一请求头。
 */
public final class InternalHeaders {

    public static final String USER_ID = "X-User-Id";
    public static final String ROLE = "X-Role";
    public static final String INTERNAL_TOKEN = "X-Internal-Token";
    public static final String TRACE_ID = "X-Trace-Id";

    private InternalHeaders() {
    }
}
