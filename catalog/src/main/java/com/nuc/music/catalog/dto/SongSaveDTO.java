package com.nuc.music.catalog.dto;

import lombok.Data;

import java.util.List;

/**
 * 歌曲新增/编辑入参。
 */
@Data
public class SongSaveDTO {

    /** 歌名。 */
    private String title;

    /** 所属专辑 ID。 */
    private Long albumId;

    /** 封面对象 key。 */
    private String coverObjectKey;

    /** 音频对象 key。 */
    private String audioObjectKey;

    /** 音源状态：默认 NORMAL。 */
    private String audioStatus = "NORMAL";

    /** 时长（秒）。 */
    private Integer durationSec;

    /** 每分钟拍数。 */
    private Integer bpm;

    /** 发行年份。 */
    private Integer releaseYear;

    /** 授权类型。 */
    private String licenseType;

    /** 授权来源链接。 */
    private String licenseSourceUrl;

    /** 授权说明。 */
    private String licenseNote;

    /** 关联歌手；为 null 表示不修改。 */
    private List<SongArtistDTO> artistIds;

    /** 标签 ID 列表；为 null 表示不修改。 */
    private List<Long> tagIds;

    /** 歌词行；为 null 表示不修改。 */
    private List<LyricLineDTO> lyrics;
}
