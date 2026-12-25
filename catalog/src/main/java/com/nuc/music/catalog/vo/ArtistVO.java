package com.nuc.music.catalog.vo;

import lombok.Data;

/**
 * 歌手列表项。
 */
@Data
public class ArtistVO {

    /** 歌手 ID。 */
    private Long id;

    /** 名称。 */
    private String name;

    /** 头像 URL/key。 */
    private String avatarUrl;

    /** 地区。 */
    private String region;
}
