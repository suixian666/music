package com.nuc.music.catalog.vo;

import lombok.Data;

import java.util.List;

/**
 * 歌曲详情。
 */
@Data
public class SongDetailVO {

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

    /** 音频对象 key。 */
    private String audioObjectKey;

    /** 音源状态：NORMAL / UNAVAILABLE。 */
    private String audioStatus;

    /** 时长（秒）。 */
    private Integer durationSec;

    /** 每分钟拍数。 */
    private Integer bpm;

    /** 发行年份。 */
    private Integer releaseYear;

    /** 上下架状态：1 上架 / 0 下架。 */
    private Integer status;

    /** 歌手列表。 */
    private List<ArtistBriefVO> artists;

    /** 标签列表。 */
    private List<TagBriefVO> tags;

    /** 歌词行，按行号排序。 */
    private List<LyricLineVO> lyrics;

    /** 授权信息。 */
    private LicenseVO license;
}
