package com.nuc.music.catalog.dto;

import lombok.Data;

/**
 * 歌手列表查询条件。
 */
@Data
public class ArtistQueryDTO {

    /** 歌手名关键字，模糊匹配。 */
    private String keyword;

    /** 页码，从 1 开始。 */
    private long page = 1L;

    /** 每页条数。 */
    private long size = 20L;
}
