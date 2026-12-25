package com.nuc.music.catalog.vo;

import lombok.Data;

import java.util.List;

/**
 * 歌曲列表项。
 */
@Data
public class SongSummaryVO {

    /** 歌曲 ID。 */
    private Long id;

    /** 歌名。 */
    private String title;

    /** 所属专辑 ID。 */
    private Long albumId;

    /** 所属专辑名。 */
    private String albumTitle;

    /** 封面对象 key。 */
    private String coverObjectKey;

    /** 音源状态：NORMAL / UNAVAILABLE。 */
    private String audioStatus;

    /** 时长（秒）。 */
    private Integer durationSec;

    /** 每分钟拍数。 */
    private Integer bpm;

    /** 发行年份。 */
    private Integer releaseYear;

    /** 歌手列表。 */
    private List<ArtistBriefVO> artists;

    /** 标签列表。 */
    private List<TagBriefVO> tags;
}
