package com.nuc.music.catalog.vo;

import lombok.Data;

import java.util.List;

/**
 * 专辑详情。
 */
@Data
public class AlbumDetailVO {

    /** 专辑 ID。 */
    private Long id;

    /** 专辑名。 */
    private String title;

    /** 主歌手 ID。 */
    private Long artistId;

    /** 主歌手名。 */
    private String artistName;

    /** 封面对象 key。 */
    private String coverObjectKey;

    /** 发行年份。 */
    private Integer releaseYear;

    /** 专辑曲目。 */
    private List<SongSummaryVO> songs;
}
