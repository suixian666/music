package com.nuc.music.catalog.vo;

import lombok.Data;

import java.util.List;

/**
 * 歌手详情。
 */
@Data
public class ArtistDetailVO {

    /** 歌手 ID。 */
    private Long id;

    /** 名称。 */
    private String name;

    /** 头像 URL/key。 */
    private String avatarUrl;

    /** 简介。 */
    private String bio;

    /** 地区。 */
    private String region;

    /** 该歌手的歌曲。 */
    private List<SongSummaryVO> songs;
}
