package com.nuc.music.common.response;

import lombok.Getter;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 全局统一分页响应结构。
 *
 * @param <T> 列表元素类型
 * @author aigw
 * @since 1.0.0
 */
@Getter
@ToString
public class PageResponse<T> implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 当前页码，从 1 开始。 */
    private final long pageNo;

    /** 每页条数。 */
    private final long pageSize;

    /** 总条数。 */
    private final long total;

    /** 总页数。 */
    private final long pages;

    /** 当前页数据。 */
    private final List<T> list;

    private PageResponse(long pageNo, long pageSize, long total, List<T> list) {
        this.pageNo = pageNo;
        this.pageSize = pageSize;
        this.total = total;
        this.list = list == null ? Collections.emptyList() : list;
        this.pages = pageSize <= 0 ? 0 : (total + pageSize - 1) / pageSize;
    }

    /**
     * 构造分页响应。
     *
     * @param pageNo   当前页码
     * @param pageSize 每页条数
     * @param total    总条数
     * @param list     当前页数据
     * @param <T>      列表元素类型
     * @return 分页响应
     */
    public static <T> PageResponse<T> of(long pageNo, long pageSize, long total, List<T> list) {
        return new PageResponse<>(pageNo, pageSize, total, list);
    }

    /**
     * 构造空分页响应。
     *
     * @param pageNo   当前页码
     * @param pageSize 每页条数
     * @param <T>      列表元素类型
     * @return 空分页响应
     */
    public static <T> PageResponse<T> empty(long pageNo, long pageSize) {
        return new PageResponse<>(pageNo, pageSize, 0L, Collections.emptyList());
    }
}
