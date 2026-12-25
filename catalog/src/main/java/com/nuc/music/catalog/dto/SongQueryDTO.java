package com.nuc.music.catalog.dto;

import lombok.Data;

/**
 * 歌曲列表查询条件。
 */
@Data
public class SongQueryDTO {

    /** 歌名关键字，模糊匹配。 */
    private String keyword;

    /** 标签 ID 过滤。 */
    private Long tagId;

    /** 歌手 ID 过滤。 */
    private Long artistId;

    /** 发行年份过滤。 */
    private Integer year;

    /** 页码，从 1 开始。 */
    private long page = 1L;

    /** 每页条数。 */
    private long size = 20L;
}
